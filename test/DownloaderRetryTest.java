import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelIndex;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.BarrelSnapshot;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.downloader.BloomFilter;
import pt.uc.sd.googol.downloader.Downloader;
import pt.uc.sd.googol.downloader.ReliableMulticast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloaderRetryTest extends GatewayTestSupport {

    private HttpServer http;
    private String baseUrl;
    private BarrelServer barrel;
    private CountingReceiver receiver;
    private ReliableMulticast multicast;
    private Set<String> visited;
    private Downloader downloader;
    private Thread downloaderThread;

    private final Map<String, AtomicInteger> requests = new ConcurrentHashMap<>();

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
        downloaderThread = new Thread(downloader, "downloader-retry-test");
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
    @DisplayName("Servidor que falha 2x com 503 e depois retorna 200 → página indexada com retry")
    void servidorFalhaDuasVezesDepoisSucesso() throws Exception {
        final AtomicInteger attemptCount = new AtomicInteger(0);

        http.createContext("/", exchange -> {
            int attempt = attemptCount.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            requests.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();

            if (attempt <= 2) {
                // Primeiras 2 tentativas: erro 503 (transitório)
                String body = "Service Unavailable";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(503, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } else {
                // Terceira tentativa: sucesso 200
                String body = "<!doctype html><html><head><meta charset=\"utf-8\"><title>Página de Sucesso</title></head><body><p>Conteúdo da página</p></body></html>";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        http.start();

        String url = baseUrl + "/test-page-success";
        gateway.indexUrl(url);

        // Aguarda processamento com retries
        assertTrue(await(() -> barrel.getIndexSize() >= 1, 30_000),
                "A página deve ser indexada após retries");

        // Verifica que houve exatamente 3 pedidos (2 falhas + 1 sucesso)
        AtomicInteger count = requests.get("/test-page-success");
        assertTrue(count != null && count.get() == 3,
                "Devem ter ocorrido exatamente 3 pedidos HTTP (2 retries + 1 sucesso), mas houve: " + (count != null ? count.get() : 0));
    }

    @Test
    @DisplayName("Servidor que sempre retorna 404 → sem retries infinitos, página não indexada")
    void servidorSempreRetorna404() throws Exception {
        ByteArrayOutputStream errorOutput = new ByteArrayOutputStream();
        PrintStream originalError = System.err;
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();

            // Sempre retorna 404 (erro permanente - 4xx exceto 429)
            String body = "Not Found";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            exchange.getResponseHeaders().add("Connection", "close");
            exchange.sendResponseHeaders(404, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            exchange.close();
        });
        http.start();

        try (PrintStream capturedError = new PrintStream(errorOutput, true, StandardCharsets.UTF_8)) {
            System.setErr(capturedError);
            String url = baseUrl + "/not-found";
            gateway.indexUrl(url);

            // A fila pode ficar vazia assim que o Downloader retira o URL, antes do pedido HTTP.
            assertTrue(await(() -> {
                AtomicInteger count = requests.get("/not-found");
                return count != null && count.get() > 0;
            }, 15_000), "O Downloader deve efetuar o pedido HTTP");

            // Verifica que houve exatamente 1 pedido (sem retries para 404)
            AtomicInteger count = requests.get("/not-found");
            assertTrue(count != null && count.get() == 1,
                    "Deve ter ocorrido exatamente 1 pedido HTTP (sem retries para 404), mas houve: " + (count != null ? count.get() : 0));

            assertTrue(await(() -> errorOutput.toString(StandardCharsets.UTF_8)
                            .contains("após 1 tentativa(s): HTTP 404"), 15_000),
                    "O log deve indicar a única tentativa feita para a resposta HTTP 404");

            // Página não deve ser indexada
            assertEquals(0, barrel.getIndexSize(), "Página com 404 não deve ser indexada");
        } finally {
            System.setErr(originalError);
        }
    }

    @Test
    @DisplayName("Servidor que retorna 429 (Too Many Requests) → retry transitório")
    void servidorRetorna429RetryTransitorio() throws Exception {
        final AtomicInteger attemptCount = new AtomicInteger(0);

        http.createContext("/", exchange -> {
            int attempt = attemptCount.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            requests.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();

            if (attempt <= 2) {
                // Primeiras 2 tentativas: 429 (transitório)
                String body = "Too Many Requests";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(429, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } else {
                // Terceira tentativa: sucesso 200
                String body = "<!doctype html><html><head><meta charset=\"utf-8\"><title>Página após 429</title></head><body><p>Conteúdo</p></body></html>";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        http.start();

        String url = baseUrl + "/rate-limited-success";
        gateway.indexUrl(url);

        // Aguarda processamento com retries
        assertTrue(await(() -> barrel.getIndexSize() >= 1, 30_000),
                "A página deve ser indexada após retries de 429");

        // Verifica que houve exatamente 3 pedidos (2 falhas 429 + 1 sucesso)
        AtomicInteger count = requests.get("/rate-limited-success");
        assertTrue(count != null && count.get() == 3,
                "Devem ter ocorrido exatamente 3 pedidos HTTP (2 retries 429 + 1 sucesso), mas houve: " + (count != null ? count.get() : 0));
    }

    @Test
    @DisplayName("Servidor que retorna 500 (Internal Server Error) → retry transitório")
    void servidorRetorna500RetryTransitorio() throws Exception {
        final AtomicInteger attemptCount = new AtomicInteger(0);

        http.createContext("/", exchange -> {
            int attempt = attemptCount.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            requests.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();

            if (attempt <= 1) {
                // Primeiras 2 tentativas: 500 (transitório)
                String body = "Internal Server Error";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(500, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } else {
                // Terceira tentativa: sucesso 200
                String body = "<!doctype html><html><head><meta charset=\"utf-8\"><title>Página após 500</title></head><body><p>Conteúdo</p></body></html>";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        http.start();

        String url = baseUrl + "/server-error-success";
        gateway.indexUrl(url);

        // Aguarda processamento com retries
        assertTrue(await(() -> barrel.getIndexSize() >= 1, 30_000),
                "A página deve ser indexada após retries de 500");

        // Verifica que houve exatamente 3 pedidos (2 falhas 500 + 1 sucesso)
        AtomicInteger count = requests.get("/server-error-success");
        assertTrue(count != null && count.get() == 2,
                "Devem ter ocorrido exatamente 2 pedidos HTTP (1 retry 500 + 1 sucesso), mas houve: " + (count != null ? count.get() : 0));
    }

    @Test
    @DisplayName("Timeout de conexão → retry transitório")
    void timeoutConexaoRetryTransitorio() throws Exception {
        // Usa um porto onde não há servidor a escutar para simular timeout
        String timeoutUrl = "http://127.0.0.1:9999/timeout"; // Porto fechado

        gateway.indexUrl(timeoutUrl);

        // Aguarda o URL ser processado (falha após maxRetries)
        assertTrue(await(() -> gateway.size() == 0, 30_000),
                "O URL deve ser processado (falha após retries) e removido da fila");

        // Página não deve ser indexada
        assertEquals(0, barrel.getIndexSize(), "Página com timeout não deve ser indexada após esgotar retries");
    }

    /** Recetor que conta as entregas por URL. */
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
        public void applySnapshot(BarrelSnapshot snapshot) { index.importSnapshot(snapshot); }
    }
}
