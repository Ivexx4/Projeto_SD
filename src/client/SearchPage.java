package pt.uc.sd.googol.client;

import pt.uc.sd.googol.barrel.SearchResult;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Representa uma página individual de resultados de pesquisa (tipicamente até 10 itens).
 * Encapsula a lista de resultados da página atual e a informação de paginação.
 */
public class SearchPage implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final ArrayList<SearchResult> results;
    private final int page;          // começa em 0
    private final int pageSize;
    private final int totalResults;

    /**
     * Constrói uma nova página de resultados.
     *
     * @param results Lista de resultados incluídos nesta página
     * @param page Índice da página atual (iniciando em 0)
     * @param pageSize Tamanho máximo de resultados por página
     * @param totalResults Número total de resultados encontrados em todas as páginas
     */
    public SearchPage(List<SearchResult> results, int page, int pageSize, int totalResults) {
        this.results = new ArrayList<>(results);
        this.page = page;
        this.pageSize = pageSize;
        this.totalResults = totalResults;
    }

    /**
     * Devolve a lista de resultados presentes nesta página.
     *
     * @return Lista com os resultados da página
     */
    public List<SearchResult> getResults() { return results; }

    /**
     * Devolve o índice da página atual (base 0).
     *
     * @return Índice da página (0 para a primeira página)
     */
    public int getPage() { return page; }

    /**
     * Devolve o número total de resultados encontrados em toda a pesquisa.
     *
     * @return Contagem global de resultados
     */
    public int getTotalResults() { return totalResults; }

    /**
     * Devolve o tamanho máximo de uma página de resultados.
     *
     * @return Número máximo de resultados por página
     */
    public int getPageSize() { return pageSize; }

    /**
     * Calcula o número total de páginas disponíveis com base no tamanho de página configurado.
     *
     * @return Número total de páginas
     */
    public int getTotalPages() { return (totalResults + pageSize - 1) / pageSize; }

    /**
     * Indica se existe uma próxima página de resultados após a atual.
     *
     * @return true se existir próxima página; false caso contrário
     */
    public boolean hasNext() { return (page + 1) * pageSize < totalResults; }

    /**
     * Indica se existe uma página de resultados anterior à atual.
     *
     * @return true se a página atual for superior a 0; false caso contrário
     */
    public boolean hasPrevious() { return page > 0; }
}
