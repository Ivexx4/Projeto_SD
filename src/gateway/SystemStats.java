package pt.uc.sd.googol.gateway;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Instantâneo das estatísticas globais do motor de pesquisa Googol.
 * Contém o top 10 das pesquisas mais frequentes, a lista de Barrels ativos com o tamanho
 * dos respetivos índices e o tempo médio de resposta por Barrel (medido em décimas de segundo).
 */
public class SystemStats implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final LinkedHashMap<String, Integer> topQueries;     // pesquisa -> nº de vezes (ordem decrescente)
    private final TreeMap<String, Integer> barrelIndexSizes;     // barrel -> nº de páginas no índice
    private final TreeMap<String, Double> avgResponseDeciseconds; // barrel -> tempo médio (décimas de segundo)

    /**
     * Constrói uma nova instância de estatísticas do sistema.
     *
     * @param topQueries Mapa ordenado com as pesquisas mais populares e respetivas frequências
     * @param sizes Mapa com os nomes dos Barrels ativos e o tamanho dos seus índices
     * @param avg Mapa com os nomes dos Barrels ativos e os tempos médios de resposta em décimas de segundo
     */
    public SystemStats(Map<String, Integer> topQueries, Map<String, Integer> sizes, Map<String, Double> avg) {
        this.topQueries = new LinkedHashMap<>(topQueries);
        this.barrelIndexSizes = new TreeMap<>(sizes);
        this.avgResponseDeciseconds = new TreeMap<>(avg);
    }

    /**
     * Devolve o mapa com as pesquisas mais realizadas e respetiva frequência.
     *
     * @return Mapa com as top pesquisas
     */
    @SuppressWarnings("unused")
    public Map<String, Integer> getTopQueries() { return topQueries; }

    /**
     * Devolve o mapa com os Barrels ativos e a quantidade de páginas indexadas em cada um.
     *
     * @return Mapa nome do Barrel -> número de páginas
     */
    @SuppressWarnings("unused")
    public Map<String, Integer> getBarrelIndexSizes() { return barrelIndexSizes; }

    /**
     * Devolve o mapa com os tempos médios de resposta de cada Barrel em décimas de segundo.
     *
     * @return Mapa nome do Barrel -> tempo médio em décimas de segundo
     */
    @SuppressWarnings("unused")
    public Map<String, Double> getAvgResponseDeciseconds() { return avgResponseDeciseconds; }

    /**
     * Compara este objeto com outro para verificar igualdade dos dados estatísticos.
     *
     * @param o Objeto a comparar
     * @return true se ambos contiverem exatamente as mesmas estatísticas
     */
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SystemStats s)) return false;
        return topQueries.equals(s.topQueries)
                && barrelIndexSizes.equals(s.barrelIndexSizes)
                && avgResponseDeciseconds.equals(s.avgResponseDeciseconds);
    }

    /**
     * Calcula o código hash para este conjunto de estatísticas.
     *
     * @return Código hash baseado nas três coleções de métricas
     */
    @Override
    public int hashCode() { return Objects.hash(topQueries, barrelIndexSizes, avgResponseDeciseconds); }

    /**
     * Formata as estatísticas numa representação textual amigável para apresentação em consola.
     *
     * @return String formatada com os blocos de estatísticas
     */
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
