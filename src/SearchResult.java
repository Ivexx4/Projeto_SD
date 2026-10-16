import java.io.Serial;
import java.io.Serializable;

/**
 * Representa um resultado individual de pesquisa devolvido pelos Barrels e reenviado ao cliente.
 * Contém o título da página, URL, citação textual e o número de ligações de entrada (critério de ranking).
 */
public class SearchResult implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String title;
    private final String url;
    private final String citation;
    private final int incomingLinks; // nº de páginas que apontam para este URL (critério de relevância)

    /**
     * Construtor simplificado inicializando a contagem de ligações recebidas a zero.
     *
     * @param title Título da página
     * @param url URL da página
     * @param citation Excerto ou citação de texto representativa da página
     */
    @SuppressWarnings("unused")
    public SearchResult(String title, String url, String citation) {
        this(title, url, citation, 0);
    }

    /**
     * Construtor completo com contagem de ligações recebidas.
     *
     * @param title Título da página
     * @param url URL da página
     * @param citation Excerto ou citação de texto representativa da página
     * @param incomingLinks Quantidade de páginas conhecidas que possuem hiperligações para este URL
     */
    public SearchResult(String title, String url, String citation, int incomingLinks) {
        this.title = title;
        this.url = url;
        this.citation = citation;
        this.incomingLinks = incomingLinks;
    }

    /**
     * Devolve o título da página.
     *
     * @return Título da página
     */
    public String getTitle() { return title; }

    /**
     * Devolve o URL da página.
     *
     * @return URL canónico da página
     */
    public String getUrl() { return url; }

    /**
     * Devolve a citação ou resumo do conteúdo da página.
     *
     * @return Excerto textual
     */
    public String getCitation() { return citation; }

    /**
     * Devolve o número de hiperligações recebidas (in-links), usado como pontuação de relevância.
     *
     * @return Número de ligações recebidas
     */
    public int getIncomingLinks() { return incomingLinks; }
}
