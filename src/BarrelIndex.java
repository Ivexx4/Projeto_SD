import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Estrutura de dados do índice de um Barrel (thread-safe, em memória).
 * A camada de reliable multicast (elemento 1) deve chamar {@link #addPage} ao entregar cada
 * atualização; addPage é idempotente, por isso reenvios/duplicados não corrompem o índice.
 * TODO (persistência): serializar para ficheiro/BD ao arrancar e após alterações.
 */
public class BarrelIndex {
    private final Map<String, Set<String>> invertedIndex = new HashMap<>(); // palavra -> URLs
    private final Map<String, String[]> pages = new HashMap<>();            // URL -> {título, citação}
    private final Map<String, Set<String>> pageWords = new HashMap<>();     // URL -> palavras (para reindexar)
    private final Map<String, Set<String>> outLinks = new HashMap<>();      // URL -> URLs para onde aponta
    private final Map<String, Set<String>> incoming = new HashMap<>();      // URL -> URLs que apontam para ele
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    /**
     * Cria uma nova instância de {@code BarrelIndex} com estruturas de indexação vazias.
     */
    public BarrelIndex() {
    }

    /**
     * Adiciona ou atualiza uma página no índice invertido e mapas de ligações.
     * Esta operação é idempotente e segura para chamadas concorrentes.
     *
     * @param url URL canónico da página
     * @param title Título da página
     * @param citation Citação ou resumo da página
     * @param words Coleção de palavras encontradas no texto da página
     * @param links Coleção de URLs de destino encontrados nas hiperligações da página
     */
    @SuppressWarnings("unused")
    public void addPage(String url, String title, String citation,
                        Collection<String> words, Collection<String> links) {
        lock.writeLock().lock();
        try {
            removeLocked(url); // idempotência / reindexação
            pages.put(url, new String[]{title, citation});
            Set<String> ws = new HashSet<>();
            for (String w : words) {
                String n = w.toLowerCase().trim();
                if (n.isEmpty()) continue;
                ws.add(n);
                invertedIndex.computeIfAbsent(n, _ -> new HashSet<>()).add(url);
            }
            pageWords.put(url, ws);
            Set<String> out = new HashSet<>(links);
            out.remove(url);
            outLinks.put(url, out);
            for (String target : out) incoming.computeIfAbsent(target, _ -> new HashSet<>()).add(url);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Remove os dados anteriores de um URL dos índices, mantendo a consistência dos mapas.
     * Deve ser invocado apenas com o write lock adquirido.
     *
     * @param url URL a remover
     */
    private void removeLocked(String url) {
        if (!pages.containsKey(url)) return;
        pages.remove(url);
        Set<String> ws = pageWords.remove(url);
        if (ws != null) {
            for (String w : ws) {
                Set<String> s = invertedIndex.get(w);
                if (s != null) { s.remove(url); if (s.isEmpty()) invertedIndex.remove(w); }
            }
        }
        Set<String> out = outLinks.remove(url);
        if (out != null) {
            for (String t : out) {
                Set<String> s = incoming.get(t);
                if (s != null) { s.remove(url); if (s.isEmpty()) incoming.remove(t); }
            }
        }
    }

    /**
     * Pesquisa páginas que contenham simultaneamente todos os termos especificados.
     * Os resultados são ordenados por ordem decrescente de número de ligações recebidas
     * e, em caso de empate, alfabeticamente por URL.
     *
     * @param terms Termos da pesquisa
     * @return Lista de resultados de pesquisa correspondentes
     */
    public List<SearchResult> search(String[] terms) {
        List<SearchResult> res = new ArrayList<>();
        if (terms == null || terms.length == 0) return res;
        lock.readLock().lock();
        try {
            Set<String> hits = null;
            for (String t : terms) {
                Set<String> s = invertedIndex.get(t.toLowerCase().trim());
                if (s == null || s.isEmpty()) return res;
                if (hits == null) hits = new HashSet<>(s);
                else { hits.retainAll(s); if (hits.isEmpty()) return res; }
            }
            for (String url : hits) {
                String[] meta = pages.get(url);
                int n = incoming.getOrDefault(url, Collections.emptySet()).size();
                res.add(new SearchResult(meta[0], url, meta[1], n));
            }
            res.sort(Comparator.comparingInt(SearchResult::getIncomingLinks).reversed()
                    .thenComparing(SearchResult::getUrl));
            return res;
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Devolve a lista de páginas conhecidas que possuem hiperligações a apontar para o URL indicado.
     *
     * @param url URL de destino
     * @return Lista ordenada alfabeticamente de URLs que apontam para o URL fornecido
     */
    public List<String> incomingLinks(String url) {
        lock.readLock().lock();
        try {
            List<String> l = new ArrayList<>(incoming.getOrDefault(url, Collections.emptySet()));
            Collections.sort(l);
            return l;
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Devolve o número total de páginas indexadas no Barrel.
     *
     * @return Contagem de páginas indexadas
     */
    public int size() {
        lock.readLock().lock();
        try { return pages.size(); } finally { lock.readLock().unlock(); }
    }
}
