package pt.uc.sd.googol.web.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.openai.OpenAiSummaryService;
import pt.uc.sd.googol.web.openai.GitHubIndexService;

import java.rmi.RemoteException;
import java.util.List;

@RestController
@RequestMapping("/api")
public class WebApiController {
    private final GatewayClient gateway;
    private final OpenAiSummaryService openAiSummaryService;
    private final GitHubIndexService githubIndexService;

    public WebApiController(
            GatewayClient gateway,
            OpenAiSummaryService openAiSummaryService,
            GitHubIndexService githubIndexService) {
        this.gateway = gateway;
        this.openAiSummaryService = openAiSummaryService;
        this.githubIndexService = githubIndexService;
    }

    @GetMapping("/search")
    public SearchPage search(
            @RequestParam String query,
            @RequestParam(defaultValue = "0") int page) throws RemoteException {
        validateSearch(query, page);
        return gateway.search(query.trim(), page);
    }

    @PostMapping("/index")
    public ResponseEntity<IndexResponse> index(@RequestBody IndexRequest request) throws RemoteException {
        if (request == null || request.url() == null || request.url().isBlank()) {
            throw new IllegalArgumentException("Indica um URL para indexar.");
        }
        boolean accepted = gateway.indexUrl(request.url());
        return ResponseEntity.status(accepted ? HttpStatus.ACCEPTED : HttpStatus.BAD_REQUEST)
                .body(new IndexResponse(accepted));
    }

    @GetMapping("/links")
    public List<String> incomingLinks(@RequestParam String url) throws RemoteException {
        if (url.isBlank()) {
            throw new IllegalArgumentException("Indica o URL de destino.");
        }
        return gateway.getIncomingLinks(url.trim());
    }

    @GetMapping("/stats")
    public SystemStats stats() throws RemoteException {
        return gateway.getStats();
    }

    @PostMapping("/ai/summary")
    public OpenAiSummaryResponse summarize(@RequestBody OpenAiSummaryRequest request) throws RemoteException {
        if (request == null) {
            throw new IllegalArgumentException("Indica a pesquisa a resumir.");
        }
        validateSearch(request.query(), request.page());
        String query = request.query().trim();
        SearchPage results = gateway.search(query, request.page());
        return new OpenAiSummaryResponse(query, openAiSummaryService.summarize(query, results));
    }

    @PostMapping("/github/index")
    public GitHubIndexResponse indexGitHubFiles(@RequestBody GitHubIndexRequest request) throws RemoteException {
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw new IllegalArgumentException("Indica os termos da pesquisa no GitHub.");
        }
        GitHubIndexService.GitHubSearchResult result =
                githubIndexService.indexMatchingFiles(request.query(), request.repository());
        return new GitHubIndexResponse(result.query(), result.totalMatches(), result.indexedUrls());
    }

    private static void validateSearch(String query, int page) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("A pesquisa não pode estar vazia.");
        }
        if (query.length() > 200) {
            throw new IllegalArgumentException("A pesquisa não pode exceder 200 caracteres.");
        }
        if (page < 0) {
            throw new IllegalArgumentException("A página não pode ser negativa.");
        }
    }
}
