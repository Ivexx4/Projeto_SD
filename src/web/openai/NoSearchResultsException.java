package pt.uc.sd.googol.web.openai;

public class NoSearchResultsException extends RuntimeException {
    public NoSearchResultsException() {
        super("Não existem resultados nesta página para resumir.");
    }
}
