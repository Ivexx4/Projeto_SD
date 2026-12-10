import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.downloader.BloomFilter;
import pt.uc.sd.googol.downloader.Downloader;
import pt.uc.sd.googol.downloader.ReliableMulticast;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.client.SearchPage;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste de integração ponta a ponta de todas as componentes da Meta 1.
 * <p>
 * O percurso exercitado é o mesmo da demonstração real:
 * cliente submete um URL pela {@link GatewayService} &rarr; a Gateway guarda-o na
 * fila &rarr; um {@link Downloader} retira-o, descarrega e analisa a página &rarr;
 * o {@link ReliableMulticast} entrega a página aos <b>dois</b> Barrels &rarr; a
 * Gateway passa a devolver a página nas pesquisas.
 * </p>
 * <p>
 * O «site» é servido por um {@link HttpServer} local, pelo que o teste é
 * determinístico e não depende da Internet. No fim verifica-se que as duas
 * réplicas ficaram exatamente iguais (tolerância a falhas por replicação).
 * </p>
 */
class EndToEndIndexingTest extends GatewayTestSupport {

    private static final String COMMON = "comum";
    private static final String ALFA = "alfa";
    private static final String BETA = "beta";

    private HttpServer http;
    private String baseUrl;
    private BarrelServer barrel1;
    private BarrelServer barrel2;
    private ReliableMulticast multicast;
    private Downloader downloader;
    private Thread downloaderThread;

    @BeforeEach
    void startSiteAndFullCluster() throws Exception {
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("/", page("Raiz", COMMON + " inicio", "/a", "/b"));
        pages.put("/a", page("Alfa", COMMON + " " + ALFA, "/"));
        pages.put("/b", page("Beta", COMMON + " " + BETA, "/"));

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

        // Duas réplicas completas com interface Barrel unificada.
        barrel1 = startBarrel("1", 0, "irrelevante");
        barrel2 = startBarrel("2", 0, "irrelevante");

        startGateway();

        Set<String> visited = ConcurrentHashMap.newKeySet();
                multicast = new ReliableMulticast("localhost", registryPort, List.of("1", "2"), 100);
        BloomFilter bloomFilter = new BloomFilter(1_000_000, 5);
                downloader = new Downloader(1, "localhost", registryPort, visited, bloomFilter, multicast);
        downloaderThread = new Thread(downloader, "downloader-ponta-a-ponta");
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
    @DisplayName("Um URL submetido pelo cliente fica pesquisável nas duas réplicas através da Gateway")
    void urlDoUtilizadorFicaPesquisavel() throws Exception {
        // O cliente usa exatamente o stub que o GoogolClient usa em produção.
        GatewayService client = (GatewayService) remote.lookup(GatewayServer.GATEWAY_NAME);
        assertTrue(client.indexUrl(baseUrl + "/"), "O URL introduzido pelo utilizador deve ser aceite");

        assertTrue(await(() -> barrelsIndexaram(3) && queueVazia(), 20_000),
                "As três páginas alcançáveis devem ser indexadas e a fila deve esvaziar");

        // RF1 + RF2: o URL submetido e os URLs descobertos ficaram indexados.
        assertTrue(indexContem(barrel1, ALFA), "A réplica 1 deve conter a página /a descoberta recursivamente");
        assertTrue(indexContem(barrel2, BETA), "A réplica 2 deve conter a página /b descoberta recursivamente");

        // RF3: pesquisa por um conjunto de palavras.
        SearchPage comum = gateway.search(COMMON, 0);
        assertEquals(3, comum.getTotalResults(), "As três páginas contêm o termo comum");
        assertEquals(3, comum.getResults().size(), "Cabe numa única página de 10 resultados");
        assertTrue(comum.getResults().stream().noneMatch(
                        result -> result.getCitation().toLowerCase().contains("pokemon")),
                "O excerto não deve incluir texto de navegação");
        assertEquals(0, gateway.search("pokemon data science", 0).getTotalResults(),
                "Termos presentes apenas no cabeçalho de navegação não devem ser indexados");

        SearchPage combinada = gateway.search(COMMON + " " + ALFA, 0);
        assertEquals(1, combinada.getTotalResults(), "A conjunção dos dois termos identifica apenas /a");
        assertEquals(baseUrl + "/a", combinada.getResults().get(0).getUrl(),
                "O resultado da conjunção é a página /a");

        // RF5: ligações de entrada.
        assertEquals(List.of(baseUrl + "/a", baseUrl + "/b"),
                gateway.getIncomingLinks(baseUrl + "/"),
                "A raiz é apontada por /a e /b");

        // TF1: as duas réplicas têm exatamente a mesma informação.
        assertEquals(barrel1.getIndex().search(new String[]{COMMON}),
                barrel2.getIndex().search(new String[]{COMMON}),
                "As duas réplicas devem devolver resultados idênticos");

        // RF6: estatísticas em tempo real. O monitor da Gateway atualiza os tamanhos
        // periodicamente, por isso espera-se até refletirem as 3 páginas.
        assertTrue(await(() -> estatisticasAtualizadas(3), 6_000),
                "As estatísticas devem refletir o tamanho atual do índice das réplicas");
        assertEquals(3, gateway.getStats().getBarrelIndexSizes()
                .get(BarrelServer.NAME_PREFIX + "1"), "A réplica 1 reporta 3 páginas");
        assertEquals(3, gateway.getStats().getBarrelIndexSizes()
                .get(BarrelServer.NAME_PREFIX + "2"), "A réplica 2 reporta 3 páginas");
    }

    private boolean estatisticasAtualizadas(int paginas) {
        try {
            return gateway.getStats().getBarrelIndexSizes()
                    .getOrDefault(BarrelServer.NAME_PREFIX + "1", -1) == paginas
                    && gateway.getStats().getBarrelIndexSizes()
                    .getOrDefault(BarrelServer.NAME_PREFIX + "2", -1) == paginas;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean barrelsIndexaram(int paginas) {
        return barrel1.getIndex().size() == paginas && barrel2.getIndex().size() == paginas;
    }

    private boolean queueVazia() {
        try {
            return gateway.size() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean indexContem(BarrelServer barrel, String termo) {
        return !barrel.getIndex().search(new String[]{termo}).isEmpty();
    }

    private static String page(String title, String text, String... links) {
        StringBuilder html = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\">")
                .append("<title>").append(title).append("</title></head><body>")
                .append("<header><nav>pokemon data science</nav></header>")
                .append("<main><h1>").append(title).append("</h1><p>")
                .append(text).append("</p>");
        for (String link : links) {
            html.append("<a href=\"").append(link).append("\">").append(link).append("</a> ");
        }
        return html.append("</main></body></html>").toString();
    }
}

