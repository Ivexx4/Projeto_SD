import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.downloader.BloomFilter;
import pt.uc.sd.googol.downloader.Downloader;
import pt.uc.sd.googol.downloader.ReliableMulticast;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.client.SearchPage;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste de integração da indexação iterativa/recursiva: um Downloader parte de um
 * URL raiz, descobre os hiperlinks de cada página, devolve os novos URLs à fila da
 * Gateway e repete até não restarem URLs por visitar.
 * <p>
 * O "site" é servido por um {@link HttpServer} local, pelo que o teste não depende
 * da Internet. O grafo inclui ciclos, ligações repetidas, fragmentos e um esquema
 * não suportado, para confirmar que cada URL é indexado uma única vez.
 * </p>
 */
class RecursiveCrawlTest extends GatewayTestSupport {

    private static final String TERM_ROOT = "raiz";
    private static final String TERM_A = "alfa";
    private static final String TERM_B = "beta";
    private static final String TERM_C = "gama";

    private HttpServer http;
    private String baseUrl;
    private BarrelServer barrel;
    private Downloader downloader;
    private Thread downloaderThread;
    private String previousCrawlDepth;

    @BeforeEach
    void startSiteAndCluster() throws Exception {
        previousCrawlDepth = System.getProperty("crawler.max.depth");
        System.setProperty("crawler.max.depth", "2");
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("/", page("Raiz", "inicio raiz", "/a", "/b", "/a#repetido", "mailto:teste@example.com"));
        pages.put("/a", page("Alfa", "pagina alfa", "/c", "/", "/b#topo"));
        pages.put("/b", page("Beta", "pagina beta", "/a"));
        pages.put("/c", page("Gama", "pagina gama", "/d"));
        pages.put("/d", page("Delta", "pagina delta"));

        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            String html = pages.get(exchange.getRequestURI().getPath());
            if (html == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        http.start();
        baseUrl = "http://127.0.0.1:" + http.getAddress().getPort();

        barrel = startBarrel("1", 0, "irrelevante");
                startGateway();

        Set<String> visited = ConcurrentHashMap.newKeySet();
        ReliableMulticast multicast = new ReliableMulticast("localhost", registryPort, List.of("1"));
        BloomFilter bloomFilter = new BloomFilter(1_000_000, 5);
        downloader = new Downloader(1, "localhost", registryPort, visited, bloomFilter, multicast);
        downloaderThread = new Thread(downloader, "downloader-recursivo");
        downloaderThread.start();
    }

    @AfterEach
    void stopSiteAndDownloader() throws Exception {
        try {
            if (downloader != null) downloader.stop();
            if (downloaderThread != null) {
                downloaderThread.interrupt();
                downloaderThread.join(3_000);
            }
            if (http != null) {
                http.stop(0);
                http = null;
            }
        } finally {
            if (previousCrawlDepth == null) {
                System.clearProperty("crawler.max.depth");
            } else {
                System.setProperty("crawler.max.depth", previousCrawlDepth);
            }
        }
    }

    @Test
    @DisplayName("O Downloader indexa iterativamente todos os URLs descobertos a partir da raiz")
    void indexaTodosOsUrlsDescobertos() throws Exception {
        assertTrue(gateway.indexUrl(baseUrl + "/"), "O URL raiz deve ser aceite na fila");

        assertTrue(await(this::crawlFinished, 20_000),
                "Todos os URLs descobertos devem ser indexados e a fila deve ficar vazia");

        assertEquals(4, barrel.getIndex().size(), "As quatro páginas alcançáveis devem estar no índice");
        assertSingleResult(TERM_ROOT, baseUrl + "/");
        assertSingleResult(TERM_A, baseUrl + "/a");
        assertSingleResult(TERM_B, baseUrl + "/b");
        assertSingleResult(TERM_C, baseUrl + "/c");
        assertTrue(barrel.getIndex().search(new String[]{"delta"}).isEmpty(),
                "Uma página a três níveis de profundidade não deve ser indexada");

        assertEquals(List.of(baseUrl + "/a"), barrel.getIndex().incomingLinks(baseUrl + "/"),
                "A raiz recebe uma única ligação, apesar de /a apontar para ela duas vezes");
        assertEquals(0, gateway.size(), "No fim da exploração não deve restar nenhum URL pendente");
    }

    private boolean crawlFinished() {
        try {
            return barrel.getIndex().size() == 4 && gateway.size() == 0;
        } catch (RemoteException e) {
            return false;
        }
    }

    private void assertSingleResult(String term, String expectedUrl) {
        List<SearchResult> results = barrel.getIndex().search(new String[]{term});
        assertEquals(1, results.size(), "O termo '" + term + "' deve aparecer numa única página");
        assertEquals(expectedUrl, results.get(0).getUrl(),
                "O termo '" + term + "' deve identificar a página esperada");
    }

    private static String page(String title, String text, String... links) {
        StringBuilder html = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\">")
                .append("<title>").append(title).append("</title></head><body><p>")
                .append(text).append("</p>");
        for (String link : links) {
            html.append("<a href=\"").append(link).append("\">").append(link).append("</a> ");
        }
        return html.append("</body></html>").toString();
    }
}



