package pt.uc.sd.googol.web.github;

import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.web.GatewayRmiClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GithubIndexControllerTest {
    private static final String TOKEN_ATTRIBUTE = "github.oauth.access-token";

    @Test
    void searchResultsAreSubmittedToGatewayAndReportedIndividually() throws Exception {
        GithubApiClient githubApiClient = mock(GithubApiClient.class);
        GatewayRmiClient gatewayRmiClient = mock(GatewayRmiClient.class);
        GatewayService gateway = mock(GatewayService.class);
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(TOKEN_ATTRIBUTE)).thenReturn("oauth-token");
        when(githubApiClient.searchCode("oauth-token", " distributed "))
                .thenReturn(List.of(
                        new GithubCodeFile("A.java", "owner/repo-a",
                                "https://github.com/owner/repo-a/blob/main/A.java"),
                        new GithubCodeFile("B.java", "owner/repo-b",
                                "https://github.com/owner/repo-b/blob/main/B.java")));
        when(gatewayRmiClient.lookup()).thenReturn(gateway);
        when(gateway.indexUrl("https://github.com/owner/repo-a/blob/main/A.java")).thenReturn(true);
        when(gateway.indexUrl("https://github.com/owner/repo-b/blob/main/B.java")).thenReturn(false);
        GithubIndexController controller = new GithubIndexController(githubApiClient, gatewayRmiClient);

        GithubIndexResponse response = controller.searchAndIndex(" distributed ", session);

        assertEquals("distributed", response.query());
        assertEquals(2, response.files().size());
        assertEquals(true, response.files().get(0).accepted());
        assertEquals(false, response.files().get(1).accepted());
        verify(gateway, org.mockito.Mockito.times(2)).indexUrl(anyString());
    }

    @Test
    void searchRequiresGithubAuthorization() throws Exception {
        GithubApiClient githubApiClient = mock(GithubApiClient.class);
        GatewayRmiClient gatewayRmiClient = mock(GatewayRmiClient.class);
        HttpSession session = mock(HttpSession.class);
        GithubIndexController controller = new GithubIndexController(githubApiClient, gatewayRmiClient);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.searchAndIndex("distributed", session));

        assertEquals(401, error.getStatusCode().value());
        verify(githubApiClient, never()).searchCode(anyString(), anyString());
        verify(gatewayRmiClient, never()).lookup();
    }
}
