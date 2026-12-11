package pt.uc.sd.googol.web.github;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Controller
public class GithubOAuthController {
    private static final String STATE_ATTRIBUTE = "github.oauth.state";
    private static final String TOKEN_ATTRIBUTE = "github.oauth.access-token";
    private static final String RETURN_ATTRIBUTE = "github.oauth.return-to";
    private static final String DEFAULT_RETURN = "/integrations";
    private final GithubApiClient githubApiClient;
    private final SecureRandom secureRandom = new SecureRandom();

    public GithubOAuthController(GithubApiClient githubApiClient) {
        this.githubApiClient = githubApiClient;
    }

    @GetMapping("/oauth/github")
    public void authorize(
            @RequestParam(required = false) String returnTo,
            HttpSession session,
            HttpServletResponse response) throws IOException {
        byte[] randomState = new byte[32];
        secureRandom.nextBytes(randomState);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(randomState);
        session.setAttribute(STATE_ATTRIBUTE, state);
        String destination = internalDestination(returnTo);
        if (destination != null) {
            session.setAttribute(RETURN_ATTRIBUTE, destination);
        }
        response.sendRedirect(githubApiClient.authorizationUri(state).toString());
    }

    @GetMapping("/oauth/github/callback")
    public String callback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpSession session,
            jakarta.servlet.http.HttpServletRequest request) {
        if (error != null) {
            session.removeAttribute(STATE_ATTRIBUTE);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "A autorização GitHub foi recusada: " + error);
        }
        String expectedState = (String) session.getAttribute(STATE_ATTRIBUTE);
        session.removeAttribute(STATE_ATTRIBUTE);
        if (expectedState == null || state == null || !constantTimeEquals(expectedState, state)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "O estado OAuth do GitHub é inválido ou expirou.");
        }
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "O GitHub não devolveu um código de autorização.");
        }

        String token = githubApiClient.exchangeCode(code);
        request.changeSessionId();
        session.setAttribute(TOKEN_ATTRIBUTE, token);
        String destination = internalDestination(
                (String) session.getAttribute(RETURN_ATTRIBUTE));
        session.removeAttribute(RETURN_ATTRIBUTE);
        return "redirect:" + (destination == null ? DEFAULT_RETURN : destination);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ModelAndView oauthFailure(ResponseStatusException exception) {
        ModelAndView modelAndView = new ModelAndView("unavailable");
        modelAndView.addObject(
                "message",
                exception.getReason() == null
                        ? "Falha na autorização GitHub (HTTP " + exception.getStatusCode().value() + ")."
                        : exception.getReason());
        modelAndView.setStatus(exception.getStatusCode());
        return modelAndView;
    }

    static String accessToken(HttpSession session) {
        return (String) session.getAttribute(TOKEN_ATTRIBUTE);
    }

    /**
     * Devolve o destino apenas se for um caminho interno, para impedir
     * open redirects. Aceita "/path" mas rejeita "https://…" ou "//evil.com".
     */
    static String internalDestination(String candidate) {
        if (candidate == null || !candidate.startsWith("/") || candidate.startsWith("//")) {
            return null;
        }
        if (candidate.contains("://")) {
            return null;
        }
        return candidate;
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
