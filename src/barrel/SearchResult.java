package pt.uc.sd.googol.barrel;

import java.io.Serial;
import java.io.Serializable;

/**
 * Resultado de pesquisa devolvido pelos Barrels (e reenviado pela Gateway ao cliente).
 *
 * @param title Título da página
 * @param url URL da página indexada
 * @param citation Citação ou resumo da página
 * @param incomingLinks Número de páginas que apontam para este URL (critério de relevância)
 */
public record SearchResult(String title, String url, String citation, int incomingLinks) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @SuppressWarnings("unused")
    public SearchResult(String title, String url, String citation) {
        this(title, url, citation, 0);
    }

    public String getTitle() { return title; }
    public String getUrl() { return url; }
    public String getCitation() { return citation; }
    public int getIncomingLinks() { return incomingLinks; }
}
