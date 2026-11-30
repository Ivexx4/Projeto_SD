import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.BarrelSnapshot;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.downloader.BloomFilter;
import pt.uc.sd.googol.downloader.Downloader;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.downloader.ReliableMulticast;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes com vários Downloaders em paralelo.
 * <p>
 * Cobrem três pontos da checklist: «Os downloaders executam em paralelo»,
 * «Pedidos de indexação são respondidos apenas por um downloader» e, de forma
 * implícita, a entrega única de cada página aos Barrels. O «site» é servido por um
 * {@link HttpServer} local com um executor multi-thread e uma barreira que só liberta
 * os primeiros pedidos quando há realmente vários Downloaders a trabalhar ao mesmo tempo.
 * </p>
 */
class ParallelDownloadersTest extends GatewayTestSupport {

    private static final int DOWNLOADERS = 4;
    private static final int INITIAL_PAGES = 4;
    private static final String COMMON = "comum";

    private final Map<String, AtomicInteger> requests = new ConcurrentHashMap<>();
    private final AtomicInteger activeHandlers = new AtomicInteger();
    private final AtomicInteger maxActiveHandlers = new AtomicInteger();
    private final CountDownLatch parallelGate = new CountDownLatch(INITIAL_PAGES);
    private final List<Downloader> downloaders = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();

    private HttpServer http;
    private String baseUrl;
    private BarrelServer barrel;
    private CountingReceiver receiver;
    private ReliableMulticast multicast;
    private Set<String> visited;

    @BeforeEach
    void startSiteClusterAndDownloaders() throws Exception {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(Executors.newFixedThreadPool(DOWNLOADERS + 2));
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();
            int active = activeHandlers.incrementAndGet();
            maxActiveHandlers.accumulateAndGet(active, Math::max);
            try {
                // Os primeiros pedidos esperam uns pelos outros: só passam quando há
                // efetivamente vários Downloaders a pedir páginas ao mesmo tempo.
                if (active <= INITIAL_PAGES) {
                    parallelGate.countDown();
                    try {
                        //noinspection ResultOfMethodCallIgnored
                        parallelGate.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                byte[] body = html(path).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } finally {
                activeHandlers.decrementAndGet();
            }
        });
        http.start();
        baseUrl = "http://127.0.0.1:" + http.getAddress().getPort();

        barrel = startBarrel("1", 0, "irrelevante");
        receiver = track(new CountingReceiver(barrel.getIndex()));
        registry.rebind(BarrelServer.NAME_PREFIX + "1_recv", receiver);
        startGateway();

        visited = ConcurrentHashMap.newKeySet();
                multicast = new ReliableMulticast("localhost", registryPort, List.of("1"), 100);
        BloomFilter bloomFilter = new BloomFilter(1_000_000, 5);
        for (int i = 1; i <= DOWNLOADERS; i++) {
                        Downloader downloader = new Downloader(i, "localhost", registryPort, visited, bloomFilter, multicast);
            Thread thread = new Thread(downloader, "downloader-paralelo-" + i);
            downloaders.add(downloader);
            threads.add(thread);
            thread.start();
        }
    }

    @AfterEach
    void stopDownloadersAndSite() throws Exception {
        for (Downloader downloader : downloaders) downloader.stop();
        for (Thread thread : threads) {
            thread.interrupt();
            thread.join(3_000);
        }
        if (multicast != null) multicast.close();
        if (http != null) {
            http.stop(0);
            http = null;
        }
    }

    @Test
    @DisplayName("Vários Downloaders trabalham em paralelo e cada URL é processado uma só vez")
    void downloadersProcessamEmParaleloSemDuplicar() throws Exception {
        List<String> seeds = new ArrayList<>();
        for (int i = 1; i <= INITIAL_PAGES; i++) seeds.add(baseUrl + "/u" + i);
        gateway.enqueueAll(seeds);

        assertTrue(await(() -> barrel.getIndex().size() == INITIAL_PAGES + 1 && queueVazia(), 20_000),
                "Todas as páginas (sementes + ligações descobertas) devem ser indexadas e a fila esvaziar");

        assertTrue(maxActiveHandlers.get() >= 2,
                "Pelo menos dois pedidos HTTP devem estar em curso ao mesmo tempo (downloaders paralelos)");

        for (Map.Entry<String, AtomicInteger> entry : requests.entrySet()) {
            assertEquals(1, entry.getValue().get(),
                    "O URL " + entry.getKey() + " deve ser descarregado exatamente uma vez");
        }
        assertEquals(INITIAL_PAGES + 1, requests.size(),
                "Devem ser visitados a raiz e as quatro páginas semente");

        for (Map.Entry<String, Integer> entry : receiver.deliveries.entrySet()) {
            assertEquals(1, entry.getValue().intValue(),
                    "A página " + entry.getKey() + " deve ser entregue uma única vez ao Barrel");
        }
        assertEquals(INITIAL_PAGES + 1, receiver.deliveries.size(),
                "Cada página visitada deve corresponder a uma entrega");
    }

    /** Indica se a fila da Gateway está vazia, sem propagar exceções remotas para o lambda. */
    private boolean queueVazia() {
        try {
            return gateway.size() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Página com o termo comum e, nas sementes, uma ligação para a raiz. */
    private static String html(String path) {
        String title = path.equals("/") ? "Raiz" : "Semente " + path.substring(2);
        StringBuilder sb = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
                .append(title).append("</title></head><body><p>").append(COMMON)
                .append(" conteudo</p>");
        if (!path.equals("/")) sb.append("<a href=\"/\">raiz</a>");
        return sb.append("</body></html>").toString();
    }

    /** Recetor que conta as entregas por URL, para provar que não há duplicação.
     * Implementa a interface Barrel unificada (substitui BarrelReceiver). */
    private static final class CountingReceiver extends UnicastRemoteObject implements Barrel {
        private final BarrelIndex index;
        private final Map<String, Integer> deliveries = new ConcurrentHashMap<>();

        CountingReceiver(BarrelIndex index) throws RemoteException {
            super();
            this.index = index;
        }

        @Override
        public synchronized void deliver(PageData page) {
            deliveries.merge(page.url(), 1, Integer::sum);
            index.addPage(page.url(), page.title(), page.citation(), page.words(), page.links());
        }

        @Override
        public List<PageData> snapshot() {
            return index.getAllPages();
        }

        // Métodos de pesquisa (delegam ao index)
        @Override
        public List<SearchResult> search(String[] terms) { return index.search(terms); }
        @Override
        public List<String> getIncomingLinks(String url) { return index.incomingLinks(url); }
        @Override
        public int getIndexSize() { return index.size(); }
        @Override
        public String getBarrelStats() { return "CountingReceiver, " + index.size() + " páginas."; }
        @Override
        public boolean ping() { return true; }
        @Override
        public BarrelSnapshot getSnapshot() { return BarrelSnapshot.fromIndex(index); }
        @Override
        public void applySnapshot(BarrelSnapshot snapshot) {
            index.importSnapshot(snapshot);
        }
    }
}


