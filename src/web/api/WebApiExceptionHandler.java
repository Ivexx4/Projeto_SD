package pt.uc.sd.googol.web.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import pt.uc.sd.googol.web.openai.NoSearchResultsException;
import pt.uc.sd.googol.web.openai.OpenAiNotConfiguredException;
import pt.uc.sd.googol.web.openai.OpenAiServiceException;
import pt.uc.sd.googol.web.openai.GitHubIndexException;

import java.rmi.RemoteException;

@RestControllerAdvice(assignableTypes = WebApiController.class)
public class WebApiExceptionHandler {
    @ExceptionHandler(GitHubIndexException.class)
    public ResponseEntity<ApiError> githubIndexFailed(GitHubIndexException e) {
        return ResponseEntity.status(e.getCause() == null ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY)
                .body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> invalidRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(NoSearchResultsException.class)
    public ResponseEntity<ApiError> noResults(NoSearchResultsException e) {
        return ResponseEntity.unprocessableContent().body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(OpenAiNotConfiguredException.class)
    public ResponseEntity<ApiError> openAiNotConfigured(OpenAiNotConfiguredException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(OpenAiServiceException.class)
    public ResponseEntity<ApiError> openAiFailed(OpenAiServiceException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(new ApiError(e.getMessage()));
    }

    @ExceptionHandler(RemoteException.class)
    public ResponseEntity<ApiError> gatewayUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiError("A Gateway RMI está indisponível."));
    }
}
