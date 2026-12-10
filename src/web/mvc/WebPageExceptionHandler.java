package pt.uc.sd.googol.web.mvc;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.rmi.RemoteException;
import pt.uc.sd.googol.web.openai.GitHubIndexException;

@ControllerAdvice(assignableTypes = WebPageController.class)
public class WebPageExceptionHandler {

    @ExceptionHandler(RemoteException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public String gatewayUnavailable(Model model) {
        model.addAttribute("message", "A Gateway RMI está indisponível. Confirma que está em execução.");
        return "unavailable";
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalidRequest(IllegalArgumentException e, Model model) {
        model.addAttribute("message", e.getMessage());
        return "unavailable";
    }

    @ExceptionHandler(GitHubIndexException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public String githubIndexUnavailable(GitHubIndexException e, Model model) {
        model.addAttribute("message", e.getMessage());
        return "unavailable";
    }
}
