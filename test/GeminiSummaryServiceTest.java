import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.web.gemini.GeminiSummaryService;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiSummaryServiceTest {

    @Test
    void enviaPedidoRestEExtraiAnaliseDaResposta() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        AtomicReference<String> requestQuery = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/generateContent", exchange -> {
            requestQuery.set(exchange.getRequestURI().getRawQuery());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {"candidates":[{"content":{"parts":[
                      {"text":"Conclusão baseada nos resultados."},
                      {"text":" Segunda observação."}
                    ]}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        try {
            GeminiSummaryService service = new GeminiSummaryService(
                    JsonMapper.builder().build(),
                    "test+key",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/generateContent");

            String analysis = service.generateContextualAnalysis(
                    "java",
                    List.of(new SearchResult("Java", "https://example.test", "Conteúdo relevante", 1)));

            assertEquals("Conclusão baseada nos resultados.\n Segunda observação.", analysis);
            assertEquals("key=test%2Bkey", requestQuery.get());
            var prompt = JsonMapper.builder().build().readTree(requestBody.get())
                    .path("contents").path(0).path("parts").path(0).path("text").asString();
            assertTrue(prompt.contains("java"));
            assertTrue(prompt.contains("Conteúdo relevante"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void devolveMensagemAmigavelQuandoChaveNaoEstaConfigurada() {
        GeminiSummaryService service = new GeminiSummaryService(
                JsonMapper.builder().build(),
                "",
                "https://example.test/generateContent");

        assertEquals(
                "A análise com IA não está configurada. Define a variável GEMINI_API_KEY.",
                service.generateContextualAnalysis(
                        "java",
                        List.of(new SearchResult("Java", "https://example.test", "Excerto", 0))));
    }

    @Test
    void devolveMensagemAmigavelQuandoApiRespondeComErro() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/generateContent", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();

        try {
            GeminiSummaryService service = new GeminiSummaryService(
                    JsonMapper.builder().build(),
                    "test-key",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/generateContent");

            assertEquals(
                    "A análise com IA não está disponível neste momento.",
                    service.generateContextualAnalysis(
                            "java",
                            List.of(new SearchResult("Java", "https://example.test", "Excerto", 0))));
        } finally {
            server.stop(0);
        }
    }
}
