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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.downloader.BloomFilter;
import pt.uc.sd.googol.downloader.Downloader;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.downloader.ReliableMulticast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste do bug fix: reindexação explícita (indexUrl) de um URL que o Downloader
 * já processou deve ser reprocessada, sem ciclos de reenfileiramento por timeout.
 *
 * <p>O bug original: ao sair de {@code take()}, o Downloader verificava localmente
 * {@code bloomFilter.mightContain(url) && visited.contains(url)} e fazia
 * {@code continue} sem chamar {@code ack(url)}. O URL ficava em in-flight na
 * Gateway, era reenfileirado após {@code queue.inflight.timeout.ms} e ignorado
 * outra vez, em ciclo infinito. Além disso, isto impedia que um pedido explícito
 * de reindexação ({@code GatewayService.indexUrl}) fosse processado por um
 * Downloader que já tinha visto o URL.</p>
 *
 * <p>O teste valida que após a correção:
 * <ol>
 *   <li>Um URL indexado e processado uma vez é removido da fila e in-flight.</li>
 *   <li>Uma chamada subsequente a {@code gateway.indexUrl(mesmoUrl)} re-enfileira
 *       o URL e permite que seja reprocessado.</li>
 *   <li>Após o segundo processamento, {@code urlQueue.size()} e as entradas
 *       in-flight voltam a 0 (sem reenfileiramento por timeout).</li>
 * </ol>
 * </p>
 */
class GatewayReindexTest extends GatewayTestSupport {

    private HttpServer http;
    private String baseUrl;
    private BarrelServer barrel;
    private CountingReceiver receiver;
    private ReliableMulticast multicast;
    private Set<String> visited;
    private Downloader downloader;
    private Thread downloaderThread;

    private final Map<String, AtomicInteger> processCount = new ConcurrentHashMap<>();

    @BeforeEach
    void startSiteAndDownloader() throws Exception {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4));
        baseUrl = "http://127.0.0.1:" + http.getAddress().getPort();

        barrel = startBarrel("1", 0, "irrelevante");
        receiver = track(new CountingReceiver(barrel.getIndex()));
        registry.rebind(BarrelServer.NAME_PREFIX + "1_recv", receiver);
        startGateway();

        visited = ConcurrentHashMap.newKeySet();
        multicast = new ReliableMulticast("localhost", registryPort, List.of("1"), 100);
        BloomFilter bloomFilter = new BloomFilter(1_000_000, 5);
        downloader = new Downloader(1, "localhost", registryPort, visited, bloomFilter, multicast);
        downloaderThread = new Thread(downloader, "downloader-reindex-test");
        downloaderThread.start();
    }

    @AfterEach
    void stopDownloaderAndSite() throws Exception {
        if (downloader != null) downloader.stop();
        if (downloaderThread != null) {
            downloaderThread.interrupt();
            downloaderThread.join(3_000);
        }
        if (multicast != null) multicast.close();
        if (http != null) {
            http.stop(0);
            http = null;
        }
    }

    @Test
    @DisplayName("Reindexação explícita de URL já processado reprocessa-o e fila/in-flight voltam a 0")
    void reindexacaoExplicitaReprocessaUrlSemCicloTimeout() throws Exception {
        final AtomicInteger httpRequests = new AtomicInteger(0);

        // Serve uma página simples
        http.createContext("/test-page", exchange -> {
            httpRequests.incrementAndGet();
            String body = "<!doctype html><html><head><meta charset=\"utf-8\"><title>Página de Teste</title></head><body><p>Conteúdo da página de teste</p></body></html>";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.getResponseHeaders().add("Connection", "close");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            exchange.close();
        });
        http.start();

        String url = baseUrl + "/test-page";

        // 1. Primeira indexação
        assertTrue(gateway.indexUrl(url), "Primeira indexação deve ser aceite");

        // Aguarda o URL ser processado (entregue ao Barrel, ack feito, fila vazia)
        assertTrue(await(() -> {
            try {
                return gateway.size() == 0 && receiver.getDeliveries(url) >= 1;
            } catch (Exception e) {
                return false;
            }
        }, 20_000), "URL deve ser processado, entregue ao Barrel e fila vazia");

        int firstDeliveries = receiver.getDeliveries(url);
        assertEquals(1, firstDeliveries, "O URL deve ter sido entregue exatamente uma vez na primeira indexação");

        // Fila e in-flight devem estar a 0
        assertEquals(0, gateway.size(), "Após primeiro processamento, fila deve estar vazia (size()=0)");

        // 2. Reindexação explícita do mesmo URL
        assertTrue(gateway.indexUrl(url), "Reindexação explícita deve re-enfileirar o URL");

        // Aguarda o segundo processamento
        assertTrue(await(() -> {
            try {
                return gateway.size() == 0 && receiver.getDeliveries(url) >= 2;
            } catch (Exception e) {
                return false;
            }
        }, 20_000), "URL deve ser reprocessado após reindexação e fila voltar a 0");

        int secondDeliveries = receiver.getDeliveries(url);
        assertEquals(2, secondDeliveries, "O URL deve ter sido entregue exatamente duas vezes no total (reprocessado)");

        // 3. Verifica que a fila está vazia e não houve reenfileiramento por timeout
        // (o teste falharia se o URL ficasse em in-flight e voltasse à fila)
        assertEquals(0, gateway.size(), "Após segundo processamento, fila deve estar vazia (size()=0), sem reenfileiramento por timeout");

        // 4. Verifica que houve exatamente 2 pedidos HTTP (um por processamento)
        assertEquals(2, httpRequests.get(),
                "Devem ter ocorrido exatamente 2 pedidos HTTP (um por processamento), mas houve: " + httpRequests.get());
    }

    /**
     * Recetor que conta quantas vezes cada URL foi entregue.
     */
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

        int getDeliveries(String url) {
            return deliveries.getOrDefault(url, 0);
        }

        @Override
        public List<PageData> snapshot() {
            return index.getAllPages();
        }

        @Override
        public List<pt.uc.sd.googol.barrel.SearchResult> search(String[] terms) {
            return index.search(terms);
        }

        @Override
        public List<String> getIncomingLinks(String url) {
            return index.incomingLinks(url);
        }

        @Override
        public int getIndexSize() {
            return index.size();
        }

        @Override
        public String getBarrelStats() {
            return "CountingReceiver, " + index.size() + " páginas.";
        }

        @Override
        public boolean ping() {
            return true;
        }

        @Override
        public pt.uc.sd.googol.barrel.BarrelSnapshot getSnapshot() {
            return pt.uc.sd.googol.barrel.BarrelSnapshot.fromIndex(index);
        }

        @Override
        public void applySnapshot(pt.uc.sd.googol.barrel.BarrelSnapshot snapshot) {
            index.importSnapshot(snapshot);
        }
    }
}