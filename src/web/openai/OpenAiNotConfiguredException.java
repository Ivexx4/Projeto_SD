package pt.uc.sd.googol.web.openai;

public class OpenAiNotConfiguredException extends RuntimeException {
    public OpenAiNotConfiguredException() {
        super("Configure a variável de ambiente AI_API_KEY no servidor.");
    }
}
