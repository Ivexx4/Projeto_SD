import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Estado do sistema: top 10 pesquisas, Barrels ativos (tamanho do índice) e tempo médio por Barrel. */
public class SystemStats implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final LinkedHashMap<String, Integer> topQueries;     // pesquisa -> nº de vezes (ordem decrescente)
    private final TreeMap<String, Integer> barrelIndexSizes;     // barrel -> nº de páginas no índice
    private final TreeMap<String, Double> avgResponseDeciseconds; // barrel -> tempo médio (décimas de segundo)

    public SystemStats(Map<String, Integer> topQueries, Map<String, Integer> sizes, Map<String, Double> avg) {
        this.topQueries = new LinkedHashMap<>(topQueries);
        this.barrelIndexSizes = new TreeMap<>(sizes);
        this.avgResponseDeciseconds = new TreeMap<>(avg);
    }

    @SuppressWarnings("unused")
    public Map<String, Integer> getTopQueries() { return topQueries; }
    @SuppressWarnings("unused")
    public Map<String, Integer> getBarrelIndexSizes() { return barrelIndexSizes; }
    @SuppressWarnings("unused")
    public Map<String, Double> getAvgResponseDeciseconds() { return avgResponseDeciseconds; }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SystemStats s)) return false;
        return topQueries.equals(s.topQueries)
                && barrelIndexSizes.equals(s.barrelIndexSizes)
                && avgResponseDeciseconds.equals(s.avgResponseDeciseconds);
    }

    @Override
    public int hashCode() { return Objects.hash(topQueries, barrelIndexSizes, avgResponseDeciseconds); }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("=== Estatísticas do Googol ===\n");
        sb.append("Top pesquisas:\n");
        if (topQueries.isEmpty()) sb.append("  (ainda sem pesquisas)\n");
        int i = 1;
        for (Map.Entry<String, Integer> e : topQueries.entrySet())
            sb.append(String.format("  %2d. %s (%d)%n", i++, e.getKey(), e.getValue()));
        sb.append("Barrels ativos:\n");
        if (barrelIndexSizes.isEmpty()) sb.append("  (nenhum)\n");
        for (Map.Entry<String, Integer> e : barrelIndexSizes.entrySet())
            sb.append(String.format("  %s: %d páginas indexadas, tempo médio %.1f décimas de segundo%n",
                    e.getKey(), e.getValue(), avgResponseDeciseconds.getOrDefault(e.getKey(), 0.0)));
        return sb.toString();
    }
}
