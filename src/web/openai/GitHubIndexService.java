package pt.uc.sd.googol.web.openai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import pt.uc.sd.googol.config.StopWords;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import tools.jackson.databind.JsonNode;

import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class GitHubIndexService {
    private final RestClient restClient;
    private final String token;
    private final GatewayClient gateway;

    public GitHubIndexService(
            RestClient.Builder builder,
            GatewayClient gateway,
            @Value("${github.api-base-url:https://api.github.com}") String apiBaseUrl,
            @Value("${github.token:}") String token) {
        this.restClient = builder.baseUrl(apiBaseUrl).build();
        this.gateway = gateway;
        this.token = token;
    }

    public String[] meaningfulTerms(String query) {
        if (query == null) return new String[0];
        Set<String> terms = new LinkedHashSet<>();
        for (String value : query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (StopWords.shouldIndex(value)) terms.add(value);
        }
        return terms.toArray(new String[0]);
    }

    public GitHubSearchResult indexMatchingFiles(String query, String repository) throws RemoteException {
        if (token.isBlank()) {
            throw new GitHubIndexException("Configure a variável de ambiente GITHUB_TOKEN no servidor.", null);
        }

        String[] terms = meaningfulTerms(query);
        if (terms.length == 0) {
            throw new IllegalArgumentException("A pesquisa GitHub não pode conter apenas palavras vazias.");
        }

        String q = String.join(" ", terms);
        if (repository != null && !repository.isBlank()) {
            String repositoryName = repository.trim();
            if (!repositoryName.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                throw new IllegalArgumentException("O repositório deve usar o formato owner/repository.");
            }
            q += " repo:" + repositoryName;
        }
        final String searchQuery = q;

        JsonNode response;
        try {
            response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/search/code")
                            .queryParam("q", searchQuery)
                            .queryParam("per_page", 10)
                            .build())
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        headers.setBearerAuth(token);
                        headers.set("Accept", "application/vnd.github+json");
                        headers.set("X-GitHub-Api-Version", "2022-11-28");
                        headers.set("User-Agent", "Googol-SD");
                    })
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException e) {
            throw new GitHubIndexException(
                    "O GitHub respondeu com HTTP " + e.getStatusCode().value() + ".", e);
        } catch (ResourceAccessException e) {
            throw new GitHubIndexException("Não foi possível contactar a API do GitHub.", e);
        }

        int totalMatches = response == null ? 0 : response.path("total_count").asInt(0);
        JsonNode items = response == null ? null : response.path("items");
        List<String> indexedUrls = new ArrayList<>();
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                String htmlUrl = item.path("html_url").asString("");
                String downloadUrl = item.path("download_url").asString("");
                String targetUrl = !downloadUrl.isBlank() ? downloadUrl : htmlUrl;
                if (!targetUrl.isBlank() && gateway.indexUrl(targetUrl)) {
                    indexedUrls.add(targetUrl);
                }
            }
        }
        return new GitHubSearchResult(query.trim(), totalMatches, indexedUrls);
    }

    public record GitHubSearchResult(String query, int totalMatches, List<String> indexedUrls) {
    }
}
