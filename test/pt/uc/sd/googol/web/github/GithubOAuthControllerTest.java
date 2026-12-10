package pt.uc.sd.googol.web.github;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GithubOAuthControllerTest {

    @Test
    void authorizeStoresRandomStateAndRedirectsToGithub() throws Exception {
        GithubApiClient githubApiClient = mock(GithubApiClient.class);
        when(githubApiClient.authorizationUri(anyString()))
                .thenReturn(URI.create("https://github.com/login/oauth/authorize"));
        GithubOAuthController controller = new GithubOAuthController(githubApiClient);
        MockHttpSession session = new MockHttpSession();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.authorize(session, response);

        String state = (String) session.getAttribute("github.oauth.state");
        verify(githubApiClient).authorizationUri(state);
        assertEquals(43, state.length());
        assertEquals("https://github.com/login/oauth/authorize", response.getRedirectedUrl());
    }

    @Test
    void callbackRejectsInvalidStateWithoutExchangingCode() {
        GithubApiClient githubApiClient = mock(GithubApiClient.class);
        GithubOAuthController controller = new GithubOAuthController(githubApiClient);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("github.oauth.state", "expected-state");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.callback("code", "wrong-state", null, session, request));

        assertEquals(400, error.getStatusCode().value());
        verify(githubApiClient, never()).exchangeCode(anyString());
    }

    @Test
    void callbackStoresTokenAndRotatesSessionId() {
        GithubApiClient githubApiClient = mock(GithubApiClient.class);
        when(githubApiClient.exchangeCode("auth-code")).thenReturn("access-token");
        GithubOAuthController controller = new GithubOAuthController(githubApiClient);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("github.oauth.state", "expected-state");
        String originalSessionId = session.getId();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);

        String view = controller.callback("auth-code", "expected-state", null, session, request);

        assertEquals("redirect:/integrations", view);
        assertEquals("access-token", GithubOAuthController.accessToken(session));
        assertNotEquals(originalSessionId, session.getId());
    }

    @Test
    void oauthFailureDisplaysReasonAndPreservesHttpStatus() {
        GithubOAuthController controller = new GithubOAuthController(mock(GithubApiClient.class));
        ResponseStatusException exception =
                new ResponseStatusException(HttpStatus.BAD_GATEWAY, "O pedido ao GitHub falhou (HTTP 400).");

        ModelAndView errorPage = controller.oauthFailure(exception);

        assertEquals("unavailable", errorPage.getViewName());
        assertEquals(HttpStatus.BAD_GATEWAY, errorPage.getStatus());
        assertEquals("O pedido ao GitHub falhou (HTTP 400).", errorPage.getModel().get("message"));
    }
}
