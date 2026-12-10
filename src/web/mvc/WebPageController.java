package pt.uc.sd.googol.web.mvc;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.web.gateway.GatewayClient;
import pt.uc.sd.googol.web.gemini.GeminiSummaryService;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;
import pt.uc.sd.googol.web.openai.GitHubIndexService;

import java.rmi.RemoteException;

@Controller
public class WebPageController {
    private final GatewayClient gateway;
    private final StatsWebSocketHandler statsWebSocketHandler;
    private final GitHubIndexService githubIndexService;
    private final GeminiSummaryService geminiSummaryService;

    public WebPageController(
            GatewayClient gateway,
            StatsWebSocketHandler statsWebSocketHandler,
            GitHubIndexService githubIndexService,
            GeminiSummaryService geminiSummaryService) {
        this.gateway = gateway;
        this.statsWebSocketHandler = statsWebSocketHandler;
        this.githubIndexService = githubIndexService;
        this.geminiSummaryService = geminiSummaryService;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("connected", gateway.isConnected());
        model.addAttribute("stats", statsWebSocketHandler.getLatestStats());
        return "index";
    }

    @PostMapping("/index")
    public String index(@RequestParam String url, RedirectAttributes redirectAttributes) throws RemoteException {
        if (url == null || url.isBlank()) {
            redirectAttributes.addFlashAttribute("error", "Indica um URL para indexar.");
            return "redirect:/";
        }
        boolean accepted = gateway.indexUrl(url.trim());
        if (accepted) {
            redirectAttributes.addFlashAttribute("message", "URL enviado para a fila de indexação.");
        } else {
            redirectAttributes.addFlashAttribute("error", "O URL tem de ser válido e usar HTTP ou HTTPS.");
        }
        return "redirect:/";
    }

    @GetMapping("/search")
    public String search(
            @RequestParam String query,
            @RequestParam(defaultValue = "0") int page,
            Model model) throws RemoteException {
        validateSearch(query, page);
        SearchPage results = gateway.search(query.trim(), page);
        model.addAttribute("query", query.trim());
        model.addAttribute("results", results);
        model.addAttribute(
                "analysis",
                geminiSummaryService.generateContextualAnalysis(query.trim(), results.getResults()));
        return "search";
    }

    @GetMapping("/links")
    public String incomingLinks(@RequestParam String url, Model model) throws RemoteException {
        if (url.isBlank()) {
            throw new IllegalArgumentException("Indica o URL de destino.");
        }
        model.addAttribute("url", url.trim());
        model.addAttribute("links", gateway.getIncomingLinks(url.trim()));
        return "links";
    }

    @PostMapping("/github/index")
    public String indexGitHubFiles(
            @RequestParam String query,
            @RequestParam(required = false) String repository,
            RedirectAttributes redirectAttributes) throws RemoteException {
        if (query == null || query.isBlank()) {
            redirectAttributes.addFlashAttribute("error", "Indica os termos a procurar no GitHub.");
            return "redirect:/";
        }
        GitHubIndexService.GitHubSearchResult result =
                githubIndexService.indexMatchingFiles(query, repository);
        redirectAttributes.addFlashAttribute(
                "message",
                result.indexedUrls().isEmpty()
                        ? "Nenhum ficheiro foi encontrado para adicionar à fila."
                        : result.indexedUrls().size() + " ficheiro(s) enviado(s) para a fila de indexação.");
        return "redirect:/";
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
