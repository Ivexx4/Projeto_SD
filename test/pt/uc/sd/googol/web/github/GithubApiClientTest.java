package pt.uc.sd.googol.web.github;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubApiClientTest {
    private HttpServer server;
    private GithubApiClient client;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<String> apiVersion = new AtomicReference<>();

    @BeforeEach
    void startStubApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search/code", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            query.set(URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8));
            apiVersion.set(exchange.getRequestHeaders().getFirst("X-GitHub-Api-Version"));
            StringBuilder items = new StringBuilder("{\"items\":[");
            for (int i = 0; i < 7; i++) {
                if (i > 0) items.append(',');
                String filename = i == 0 ? "file 0.java" : "file" + i + ".java";
                items.append("{\"name\":\"").append(filename)
                        .append("\",\"repository\":{\"full_name\":\"owner/repo\"},")
                        .append("\"html_url\":\"https://github.com/owner/repo/blob/main/")
                        .append(filename).append("\"}");
            }
            byte[] body = items.append("]}").toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        client = new GithubApiClient(
                JsonMapper.builder().build(),
                HttpClient.newHttpClient(),
                "client-id",
                "client-secret",
                "http://localhost/callback",
                "http://localhost/authorize",
                "http://localhost/token",
                "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopStubApi() {
        server.stop(0);
    }

    @Test
    void searchUsesOAuthAndReturnsAtMostFiveFiles() {
        var files = client.searchCode("oauth-token", "distributed systems");

        assertEquals(5, files.size());
        assertEquals("file 0.java", files.get(0).name());
        assertEquals("https://github.com/owner/repo/blob/main/file%200.java", files.get(0).url());
        assertEquals("Bearer oauth-token", authorization.get());
        assertEquals("2026-03-10", apiVersion.get());
        assertTrue(query.get().contains("distributed systems in:file"));
        assertTrue(query.get().contains("per_page=5"));
    }

    @Test
    void blankQueryIsRejectedBeforeCallingGithub() {
        ResponseStatusException error = assertThrows(
                ResponseStatusException.class, () -> client.searchCode("oauth-token", "  "));

        assertEquals(400, error.getStatusCode().value());
    }
}
