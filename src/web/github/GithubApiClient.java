package pt.uc.sd.googol.web.github;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
public class GithubApiClient {
    private static final int MAX_FILES = 5;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final String authorizeUrl;
    private final String tokenUrl;
    private final String apiUrl;

    @Autowired
    public GithubApiClient(
            ObjectMapper objectMapper,
            @Value("${github.client-id:}") String clientId,
            @Value("${github.client-secret:}") String clientSecret,
            @Value("${github.redirect-uri:http://localhost:8080/oauth/github/callback}") String redirectUri,
            @Value("${github.authorize-url:https://github.com/login/oauth/authorize}") String authorizeUrl,
            @Value("${github.token-url:https://github.com/login/oauth/access_token}") String tokenUrl,
            @Value("${github.api-url:https://api.github.com}") String apiUrl) {
        this(objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                clientId, clientSecret, redirectUri,
                authorizeUrl, tokenUrl, apiUrl);
    }

    GithubApiClient(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            String clientId,
            String clientSecret,
            String redirectUri,
            String authorizeUrl,
            String tokenUrl,
            String apiUrl) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.authorizeUrl = authorizeUrl;
        this.tokenUrl = tokenUrl;
        this.apiUrl = apiUrl.replaceAll("/+$", "");
    }

    public boolean isConfigured() {
        return !clientId.isBlank() && !clientSecret.isBlank() && !redirectUri.isBlank();
    }

    public URI authorizationUri(String state) {
        requireConfigured();
        return UriComponentsBuilder.fromUriString(authorizeUrl)
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("state", state)
                .build()
                .encode()
                .toUri();
    }

    public String exchangeCode(String code) {
        requireConfigured();
        try {
            String body = objectMapper.writeValueAsString(new TokenRequest(clientId, clientSecret, code));
            HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            JsonNode response = send(request);
            String token = response.path("access_token").asString("");
            if (token.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY, "O GitHub não devolveu um token OAuth válido.");
            }
            return token;
        } catch (JacksonException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Não foi possível preparar o pedido OAuth para o GitHub.", e);
        }
    }

    public List<GithubCodeFile> searchCode(String token, String query) {
        if (query == null || query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica termos para pesquisar.");
        }
        String githubQuery = query.trim() + " in:file";
        URI uri = URI.create(apiUrl + "/search/code?q="
                + URLEncoder.encode(githubQuery, StandardCharsets.UTF_8)
                + "&per_page=" + MAX_FILES);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2026-03-10")
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();

        JsonNode response = send(request);
        JsonNode items = response.path("items");
        if (!items.isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "A resposta da pesquisa de código do GitHub não tem o formato esperado.");
        }
        List<GithubCodeFile> files = new ArrayList<>();
        for (JsonNode item : items) {
            if (files.size() == MAX_FILES) {
                break;
            }
            String name = item.path("name").asString("");
            String repository = item.path("repository").path("full_name").asString("");
            String url = item.path("html_url").asString("").replace(" ", "%20");
            if (name.isBlank() || repository.isBlank() || url.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Um resultado devolvido pelo GitHub não contém os dados necessários.");
            }
            files.add(new GithubCodeFile(name, repository, url));
        }
        return List.copyOf(files);
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "O pedido ao GitHub falhou (HTTP " + response.statusCode() + ").");
            }
            JsonNode body = objectMapper.readTree(response.body());
            if (body == null || body.isNull()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "A API do GitHub devolveu uma resposta vazia.");
            }
            return body;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "O pedido ao GitHub foi interrompido.", e);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Não foi possível comunicar com a API do GitHub.", e);
        }
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Configura GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET e GITHUB_REDIRECT_URI.");
        }
    }

    private record TokenRequest(String client_id, String client_secret, String code) {
    }
}
