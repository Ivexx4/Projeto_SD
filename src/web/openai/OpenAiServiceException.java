package pt.uc.sd.googol.web.openai;

public class OpenAiServiceException extends RuntimeException {
    public OpenAiServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
