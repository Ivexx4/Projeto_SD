package pt.uc.sd.googol.web.openai;

public class OpenAiNotConfiguredException extends RuntimeException {
    public OpenAiNotConfiguredException() {
        super("Configure a variável de ambiente OPENAI_API_KEY no servidor.");
    }
}
