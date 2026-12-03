package pt.uc.sd.googol.barrel;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.config.GoogolConfig;

/**
 * Estrutura de dados do índice de um Storage Barrel (thread-safe, em memória).
 * <p>
 * Mantém o índice invertido (termo -&gt; URLs), metadados das páginas (título e citação),
 * bem como os grafos de hiperligações de saída e de entrada (in-links).
 * A adição de páginas através de {@link #addPage} é idempotente e segura para
 * invocações concorrentes por parte da camada de multicast e/ou mocks de teste.
 * </p>
 * <p>
 * Inclui ainda métodos auxiliares para povoamento controlado de dados sintéticos
 * ({@link #populateSampleData(int, String)}) e limpeza integral ({@link #clear()}),
 * facilitando testes automatizados e isolados das restantes componentes.
 * </p>
 */
public class BarrelIndex {
    private final Map<String, Set<String>> invertedIndex = new HashMap<>(); // palavra -> URLs
    private final Map<String, String[]> pages = new HashMap<>();            // URL -> {título, citação}
    private final Map<String, Set<String>> pageWords = new HashMap<>();     // URL -> palavras (para reindexação)
    private final Map<String, Set<String>> outLinks = new HashMap<>();      // URL -> URLs para onde aponta
    private final Map<String, Set<String>> incoming = new HashMap<>();      // URL -> URLs que apontam para ele
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Object snapshotLock = new Object();
    private long modCount = 0;
    private long lastSavedModCount = -1;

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
    public void addPage(String url, String title, String citation,
                        Collection<String> words, Collection<String> links) {
        if (url == null || title == null) return;
        lock.writeLock().lock();
        try {
            modCount++;
            removeLocked(url); // idempotência / reindexação limpa
            pages.put(url, new String[]{title, citation != null ? citation : ""});
            Set<String> ws = new HashSet<>();
            if (words != null) {
                for (String w : words) {
                    if (w == null) continue;
                    String n = w.toLowerCase().trim();
                    if (n.isEmpty()) continue;
                    ws.add(n);
                    invertedIndex.computeIfAbsent(n, k -> new HashSet<>()).add(url);
                }
            }
            pageWords.put(url, ws);

            Set<String> out = new HashSet<>();
            if (links != null) {
                for (String target : links) {
                    if (target != null && !target.equals(url)) {
                        out.add(target);
                    }
                }
            }
            outLinks.put(url, out);
            for (String target : out) {
                incoming.computeIfAbsent(target, k -> new HashSet<>()).add(url);
            }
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
                if (s != null) {
                    s.remove(url);
                    if (s.isEmpty()) invertedIndex.remove(w);
                }
            }
        }
        Set<String> out = outLinks.remove(url);
        if (out != null) {
            for (String t : out) {
                Set<String> s = incoming.get(t);
                if (s != null) {
                    s.remove(url);
                    if (s.isEmpty()) incoming.remove(t);
                }
            }
        }
    }

    /**
     * Pesquisa avançada de páginas com suporte a ranking composto (Extra 3):
     * Combina a contagem de in-links (autoridade), densidade/frequência dos termos na página
     * e bónus por ocorrência no título da página. Suporta também exclusões (termos com prefixo '-')
     * e correspondência exata.
     *
     * @param terms Termos da pesquisa
     * @return Lista ordenada de resultados de pesquisa por pontuação avançada de relevância
     */
    public List<SearchResult> search(String[] terms) {
        List<SearchResult> res = new ArrayList<>();
        if (terms == null || terms.length == 0) return res;
        lock.readLock().lock();
        try {
            Set<String> hits = null;
            Set<String> exclusions = new HashSet<>();
            List<String> positiveTerms = new ArrayList<>();

            for (String t : terms) {
                if (t == null) continue;
                String trimmed = t.trim();
                if (trimmed.startsWith("-") && trimmed.length() > 1) {
                    exclusions.add(trimmed.substring(1).toLowerCase());
                    continue;
                }
                String normalized = trimmed.toLowerCase();
                if (normalized.isEmpty()) continue;
                positiveTerms.add(normalized);
                Set<String> s = invertedIndex.get(normalized);
                if (s == null || s.isEmpty()) return Collections.emptyList();
                if (hits == null) {
                    hits = new HashSet<>(s);
                } else {
                    hits.retainAll(s);
                    if (hits.isEmpty()) return Collections.emptyList();
                }
            }
            if (hits == null || hits.isEmpty()) return Collections.emptyList();

            // Aplicar exclusões se existirem
            if (!exclusions.isEmpty()) {
                hits.removeIf(url -> {
                    Set<String> words = pageWords.get(url);
                    if (words == null) return false;
                    for (String ex : exclusions) {
                        if (words.contains(ex)) return true;
                    }
                    return false;
                });
            }
            if (hits.isEmpty()) return Collections.emptyList();

            // Calcular score avançado para cada resultado
            List<ScoredResult> scoredResults = new ArrayList<>();
            for (String url : hits) {
                String[] meta = pages.get(url);
                String title = meta != null ? meta[0] : url;
                String citation = meta != null ? meta[1] : "";
                int inLinksCount = incoming.getOrDefault(url, Collections.emptySet()).size();
                Set<String> words = pageWords.get(url);

                // Fórmula de ranking avançado (Extra 3):
                // Score = (inLinksCount * 2.0) + (título contém termos ? 10.0 : 0.0) + (frequência de termos na página)
                double score = inLinksCount * 2.0;
                if (meta != null && meta[0] != null) {
                    String lowerTitle = meta[0].toLowerCase();
                    for (String pt : positiveTerms) {
                        if (lowerTitle.contains(pt)) {
                            score += 10.0;
                        }
                    }
                }
                if (words != null) {
                    for (String pt : positiveTerms) {
                        if (words.contains(pt)) {
                            score += 1.0;
                        }
                    }
                }

                scoredResults.add(new ScoredResult(new SearchResult(title, url, citation, inLinksCount), score));
            }

            // Ordenar por score decrescente e em caso de empate por inLinks e URL
            scoredResults.sort((a, b) -> {
                int cmp = Double.compare(b.score, a.score);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(b.result.getIncomingLinks(), a.result.getIncomingLinks());
                if (cmp != 0) return cmp;
                return a.result.getUrl().compareTo(b.result.getUrl());
            });

            for (ScoredResult sr : scoredResults) {
                res.add(sr.result);
            }
            return res;
        } finally {
            lock.readLock().unlock();
        }
    }

    private static class ScoredResult {
        final SearchResult result;
        final double score;
        ScoredResult(SearchResult result, double score) {
            this.result = result;
            this.score = score;
        }
    }

    /**
     * Devolve a lista de páginas conhecidas que possuem hiperligações a apontar para o URL indicado.
     *
     * @param url URL de destino
     * @return Lista ordenada alfabeticamente de URLs que apontam para o URL fornecido
     */
    public List<String> incomingLinks(String url) {
        if (url == null) return Collections.emptyList();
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
        try {
            return pages.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Limpa completamente todas as estruturas internas do índice de forma thread-safe.
     * Útil para reiniciar o estado em baterias de testes automatizados.
     */
    public void clear() {
        lock.writeLock().lock();
        try {
            modCount++;
            invertedIndex.clear();
            pages.clear();
            pageWords.clear();
            outLinks.clear();
            incoming.clear();
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Devolve todas as páginas indexadas como uma lista de objetos PageData.
     * Necessário para a replicação via snapshot.
     */
    public List<PageData> getAllPages() {
        lock.readLock().lock();
        try {
            List<PageData> all = new ArrayList<>();
            for (Map.Entry<String, String[]> e : pages.entrySet()) {
                String url = e.getKey();
                String[] meta = e.getValue();
                all.add(new PageData(url, meta[0], meta[1],
                        new ArrayList<>(pageWords.getOrDefault(url, Collections.emptySet())),
                        new ArrayList<>(outLinks.getOrDefault(url, Collections.emptySet()))));
            }
            return all;
        } finally {
            lock.readLock().unlock();
        }
    }

    Map<String, String[]> exportPages() {
        lock.readLock().lock();
        try {
            Map<String, String[]> copy = new HashMap<>(pages.size() * 2);
            for (Map.Entry<String, String[]> e : pages.entrySet()) {
                String[] meta = e.getValue();
                copy.put(e.getKey(), new String[]{meta[0], meta[1]});
            }
            return copy;
        } finally {
            lock.readLock().unlock();
        }
    }

    Map<String, Set<String>> exportInvertedIndex() {
        lock.readLock().lock();
        try {
            Map<String, Set<String>> copy = new HashMap<>(invertedIndex.size() * 2);
            for (Map.Entry<String, Set<String>> e : invertedIndex.entrySet()) {
                copy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            return copy;
        } finally {
            lock.readLock().unlock();
        }
    }

    Map<String, Set<String>> exportPageWords() {
        lock.readLock().lock();
        try {
            Map<String, Set<String>> copy = new HashMap<>(pageWords.size() * 2);
            for (Map.Entry<String, Set<String>> e : pageWords.entrySet()) {
                copy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            return copy;
        } finally {
            lock.readLock().unlock();
        }
    }

    Map<String, Set<String>> exportOutLinks() {
        lock.readLock().lock();
        try {
            Map<String, Set<String>> copy = new HashMap<>(outLinks.size() * 2);
            for (Map.Entry<String, Set<String>> e : outLinks.entrySet()) {
                copy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            return copy;
        } finally {
            lock.readLock().unlock();
        }
    }

    Map<String, Set<String>> exportIncoming() {
        lock.readLock().lock();
        try {
            Map<String, Set<String>> copy = new HashMap<>(incoming.size() * 2);
            for (Map.Entry<String, Set<String>> e : incoming.entrySet()) {
                copy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            return copy;
        } finally {
            lock.readLock().unlock();
        }
    }

    public void importSnapshot(BarrelSnapshot snap) {
        if (snap == null) return;
        lock.writeLock().lock();
        try {
            modCount++;
            invertedIndex.clear();
            pages.clear();
            pageWords.clear();
            outLinks.clear();
            incoming.clear();

            // Restaurar páginas
            Map<String, String[]> sp = snap.getPages();
            if (sp != null) {
                for (Map.Entry<String, String[]> e : sp.entrySet()) {
                    String[] meta = e.getValue();
                    pages.put(e.getKey(), new String[]{meta != null && meta.length > 0 ? meta[0] : e.getKey(),
                            meta != null && meta.length > 1 && meta[1] != null ? meta[1] : ""});
                }
            }

            // Restaurar página -> palavras
            Map<String, Set<String>> spw = snap.getPageWords();
            if (spw != null) {
                for (Map.Entry<String, Set<String>> e : spw.entrySet()) {
                    pageWords.put(e.getKey(), e.getValue() != null ? new HashSet<>(e.getValue()) : new HashSet<>());
                }
            }

            // Restaurar índice invertido
            Map<String, Set<String>> sii = snap.getInvertedIndex();
            if (sii != null) {
                for (Map.Entry<String, Set<String>> e : sii.entrySet()) {
                    invertedIndex.put(e.getKey(), e.getValue() != null ? new HashSet<>(e.getValue()) : new HashSet<>());
                }
            }

            // Restaurar out-links
            Map<String, Set<String>> sol = snap.getOutLinks();
            if (sol != null) {
                for (Map.Entry<String, Set<String>> e : sol.entrySet()) {
                    outLinks.put(e.getKey(), e.getValue() != null ? new HashSet<>(e.getValue()) : new HashSet<>());
                }
            }

            // Restaurar in-links
            Map<String, Set<String>> sin = snap.getIncoming();
            if (sin != null) {
                for (Map.Entry<String, Set<String>> e : sin.entrySet()) {
                    incoming.put(e.getKey(), e.getValue() != null ? new HashSet<>(e.getValue()) : new HashSet<>());
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Adiciona ou atualiza páginas a partir de um snapshot sem apagar as existentes.
     * Para o mesmo URL, mantém a versão local existente.
     *
     * @param snap Snapshot com as páginas a fundir
     */
    public void mergeSnapshot(BarrelSnapshot snap) {
        if (snap == null) return;
        lock.writeLock().lock();
        try {
            boolean changed = false;
            Map<String, String[]> sp = snap.getPages();
            Map<String, Set<String>> spw = snap.getPageWords();
            Map<String, Set<String>> sol = snap.getOutLinks();

            if (sp != null) {
                for (Map.Entry<String, String[]> e : sp.entrySet()) {
                    String url = e.getKey();
                    if (!pages.containsKey(url)) {
                        String[] meta = e.getValue();
                        String title = (meta != null && meta.length > 0) ? meta[0] : url;
                        String citation = (meta != null && meta.length > 1) ? meta[1] : "";
                        Set<String> words = (spw != null) ? spw.get(url) : null;
                        Set<String> links = (sol != null) ? sol.get(url) : null;

                        // Adiciona através do método público para garantir consistência de todas as estruturas
                        // e incremento do modCount.
                        addPage(url, title, citation, words, links);
                        changed = true;
                    }
                }
            }
            if (changed) {
                // O modCount já foi incrementado pelo addPage, mas garantimos aqui se necessário.
                // Na verdade, addPage já faz tudo.
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Povoa o índice com dados sintéticos controlados para validação da paginação (10 em 10),
     * ordenação decrescente por in-links e testes funcionais sem dependência de Downloaders.
     * <p>
     * A estrutura de hiperligações criada assegura que a página 1 recebe {@code (numPages - 1)} in-links,
     * a página 2 recebe {@code (numPages - 2)} in-links, até à última página com 0 in-links,
     * gerando uma ordenação de relevância perfeitamente previsível.
     * </p>
     *
     * @param numPages Número total de páginas sintéticas a gerar (deve ser &gt;= 1)
     * @param commonTerm Termo de pesquisa comum injetado em todas as páginas
     */
    public void populateSampleData(int numPages, String commonTerm) {
        if (numPages <= 0) return;
        String term = (commonTerm == null || commonTerm.isBlank()) ? "googol" : commonTerm.toLowerCase().trim();

        // 1. Gera lista de URLs canónicos previsíveis
        List<String> urls = new ArrayList<>(numPages);
        for (int i = 1; i <= numPages; i++) {
            urls.add(String.format("https://exemplo.sd/pagina%03d", i));
        }

        // 2. Indexa páginas onde a página i aponta para todas as páginas anteriores [0 .. i-1].
        // Consequência: a página 0 recebe in-links de todas as restantes páginas (numPages - 1 in-links),
        // a página 1 recebe (numPages - 2) in-links, etc.
        for (int i = 0; i < numPages; i++) {
            String url = urls.get(i);
            int pageNum = i + 1;
            String title = "Página Sintética #" + pageNum;
            String citation = "Resumo informativo da página " + pageNum + " contendo o termo " + term + ".";

            Set<String> words = new HashSet<>();
            words.add(term);
            words.add("termo" + pageNum);
            words.add("computacao");
            words.add("sistemas");

            List<String> links = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                links.add(urls.get(j));
            }

            addPage(url, title, citation, words, links);
        }
    }

    /**
     * Guarda o estado do índice num ficheiro de forma atómica (ficheiro temporário + rename).
     * O ficheiro contém um {@link BarrelSnapshot} serializado.
     *
     * @param file Caminho do ficheiro de destino
     * @throws IOException se a escrita falhar
     */
    public void saveSnapshot(Path file) throws IOException {
        BarrelSnapshot snap = BarrelSnapshot.fromIndex(this);
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, file.getFileName() + ".tmp", null);
        try {
            try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(temp))) {
                out.writeObject(snap);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {}
            throw e;
        }
    }

    /**
     * Carrega o estado do índice a partir de um ficheiro.
     * Se o ficheiro não existir, não faz nada (inicia vazio).
     * Se o ficheiro estiver corrompido, avisa e inicia vazio.
     *
     * @param file Caminho do ficheiro de origem
     * @return true se carregou com sucesso, false caso contrário
     */
    public boolean loadSnapshot(Path file) {
        if (!Files.exists(file)) {
            return false; // sem ficheiro, inicia vazio
        }
        try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(file))) {
            Object obj = in.readObject();
            if (obj instanceof BarrelSnapshot snap) {
                synchronized (snapshotLock) {
                    lock.writeLock().lock();
                    try {
                        importSnapshot(snap);
                        lastSavedModCount = modCount;
                    } finally {
                        lock.writeLock().unlock();
                    }
                }
                System.out.println("Estado do Barrel carregado de " + file + " (" + snap.getPageCount() + " páginas).");
                return true;
            } else {
                System.err.println("Aviso: ficheiro " + file + " não contém um BarrelSnapshot válido; inicia vazio.");
                return false;
            }
        } catch (IOException | ClassNotFoundException e) {
            System.err.println("Aviso: erro ao ler " + file + " (" + e.getMessage() + "); inicia vazio.");
            return false;
        }
    }

    /**
     * Guarda o snapshot se o índice tiver sido alterado desde a última gravação.
     * Compara o contador de modificações (modCount) para decidir se vale a pena reescrever.
     *
     * @param file Caminho do ficheiro de destino
     * @return true se gravou, false se não havia alterações
     */
    public boolean saveSnapshotIfChanged(Path file) {
        synchronized (snapshotLock) {
            long currentMod;
            lock.readLock().lock();
            try {
                currentMod = modCount;
            } finally {
                lock.readLock().unlock();
            }

            if (currentMod == lastSavedModCount && Files.exists(file)) {
                return false;
            }

            try {
                saveSnapshot(file);
                lastSavedModCount = currentMod;
                return true;
            } catch (IOException e) {
                System.err.println("Erro ao gravar snapshot periódico: " + e.getMessage());
                return false;
            }
        }
    }
}
