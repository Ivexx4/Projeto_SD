package pt.uc.sd.googol.web.github;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import pt.uc.sd.googol.web.gateway.GatewayClient;

import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.List;

@RestController
public class GithubIndexController {
    private final GithubApiClient githubApiClient;
    private final GatewayClient gatewayClient;

    public GithubIndexController(GithubApiClient githubApiClient, GatewayClient gatewayClient) {
        this.githubApiClient = githubApiClient;
        this.gatewayClient = gatewayClient;
    }

    @PostMapping("/api/github/search-and-index")
    public GithubIndexResponse searchAndIndex(@RequestParam String query, HttpSession session) {
        String token = GithubOAuthController.accessToken(session);
        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Liga primeiro a tua conta GitHub através do OAuth.");
        }

        List<GithubCodeFile> files = githubApiClient.searchCode(token, query);

        List<GithubIndexedFile> indexedFiles = new ArrayList<>(files.size());
        for (GithubCodeFile file : files) {
            try {
                boolean accepted = gatewayClient.indexUrl(file.url());
                indexedFiles.add(new GithubIndexedFile(
                        file.name(), file.repository(), file.url(), accepted));
            } catch (RemoteException e) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "A Gateway falhou ao aceitar um URL do GitHub para indexação.", e);
            }
        }
        return new GithubIndexResponse(query.trim(), List.copyOf(indexedFiles));
    }
}
