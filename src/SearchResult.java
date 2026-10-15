import java.io.Serial;
import java.io.Serializable;

/** Resultado de pesquisa devolvido pelos Barrels (e reenviado pela Gateway ao cliente). */
public class SearchResult implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String title;
    private final String url;
    private final String citation;
    private final int incomingLinks; // nº de páginas que apontam para este URL (critério de relevância)

    @SuppressWarnings("unused")
    public SearchResult(String title, String url, String citation) {
        this(title, url, citation, 0);
    }

    public SearchResult(String title, String url, String citation, int incomingLinks) {
        this.title = title;
        this.url = url;
        this.citation = citation;
        this.incomingLinks = incomingLinks;
    }

    public String getTitle() { return title; }
    public String getUrl() { return url; }
    public String getCitation() { return citation; }
    public int getIncomingLinks() { return incomingLinks; }
}
