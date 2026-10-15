import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Uma página (até 10 resultados) de uma pesquisa. */
public class SearchPage implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final ArrayList<SearchResult> results;
    private final int page;          // começa em 0
    private final int pageSize;
    private final int totalResults;

    public SearchPage(List<SearchResult> results, int page, int pageSize, int totalResults) {
        this.results = new ArrayList<>(results);
        this.page = page;
        this.pageSize = pageSize;
        this.totalResults = totalResults;
    }

    public List<SearchResult> getResults() { return results; }
    public int getPage() { return page; }
    public int getTotalResults() { return totalResults; }
    public int getTotalPages() { return (totalResults + pageSize - 1) / pageSize; }
    public boolean hasNext() { return (page + 1) * pageSize < totalResults; }
    public boolean hasPrevious() { return page > 0; }
}
