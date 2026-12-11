package pt.uc.sd.googol.gateway;

import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.BarrelServer;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.config.GoogolConfig;
import pt.uc.sd.googol.config.StopWords;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.AccessException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.ExportException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Servidor RPC/RMI Gateway: ponto de entrada único e transparente para os clientes do Googol.
 * A Gateway não armazena o índice; atua como coordenadora, balanceadora e monitora:
 *
 * <ul>
 *   <li><b>Descoberta</b>: os Barrels são descobertos dinamicamente no RMI Registry (prefixo {@code Barrel_})
 *       e validados com ping().</li>
 *   <li><b>Balanceamento</b>: distribuição de pedidos em round-robin sobre os Barrels ativos.</li>
 *   <li><b>Failover transparente</b>: se um Barrel falhar (RemoteException, ConnectException) a meio de um pedido,
 *       é imediatamente desregistado da lista ativa e o pedido é automaticamente reenviado para o Barrel seguinte,
 *       sem que o cliente perceba a falha. As estatísticas são reagendadas de imediato se o estado mudar.</li>
 *   <li><b>Cache</b>: resultados de pesquisas recentes mantidos em cache LRU com TTL de 30 segundos.</li>
 *   <li><b>Estatísticas e Callbacks</b>: cálculo do top 10 pesquisas, Barrels ativos com tamanho do índice e
 *       tempo médio de resposta por Barrel (em décimas de segundo). Notificação por callback ({@link StatsListener})
 *       apenas quando há alterações reais. Clientes inalcançáveis são removidos com segurança sem afetar os restantes.</li>
 *   <li><b>Fila de URLs Resiliente</b>: incorporada aqui ({@link UrlQueueService}), protegida contra concorrência
 *       e persistida em disco através de append-log/compaction para não perder URLs pendentes em caso de reinício.</li>
 * </ul>
 * <p>
 * Uso: {@code java GatewayServer [portoRegistry]}
 * </p>
 */
public class GatewayServer extends UnicastRemoteObject implements GatewayService, UrlQueueService, AutoCloseable {
    /** Nome com que o serviço Gateway é registado no RMI Registry. */
    public static final String GATEWAY_NAME = "GatewayService";
    /** Nome padrão do ficheiro de persistência da fila de URLs. */
    public static final String DEFAULT_QUEUE_FILE = "urls_queue.dat";

    // Parâmetros lidos de googol.properties (ver GoogolConfig)
    private final int pageSize;
    private final long cacheTtlMs;
    private final int cacheMax;
    private final int compactThreshold;
    private final long inFlightTimeoutMs;
    private final int maxCrawlDepth;

    /**
     * Interface funcional interna para encapsular invocações remotas a um {@link Barrel}.
     *
     * @param <T> Tipo de retorno da chamada
     */
    private interface BarrelCall<T> {
        T call(Barrel b) throws RemoteException;
    }

    /**
     * Entrada na cache LRU de pesquisas, contendo a lista completa de resultados e o timestamp de expiração.
     */
    private record CacheEntry(List<SearchResult> results, long expires) {}

    private record QueueFileEntry(String url, int depth) {}

    @SuppressWarnings("FieldCanBeLocal")
    private static Registry registryRef; // referência forte ao registry criado localmente

    private final Registry registry;
    private final Map<String, Barrel> barrels = new ConcurrentHashMap<>();
    private final Map<String, Integer> sizes = new ConcurrentHashMap<>();
    private final Map<String, long[]> timing = new ConcurrentHashMap<>(); // barrel -> {nº pedidos, soma ms}
    private final Map<String, Integer> queryCounts = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> cache;
    private final CopyOnWriteArrayList<StatsListener> listeners = new CopyOnWriteArrayList<>();

    // --- Estruturas da fila de URLs resiliente com persistência em disco ---
    private final Object queueLock = new Object();
    private final Queue<String> urlQueue = new LinkedList<>();       // pendentes para entrega
    private final Set<String> queued = new LinkedHashSet<>();        // pendentes + em processamento (ordem FIFO preservada)
    private final Map<String, Long> inFlight = new HashMap<>();      // URL -> instante do take()
    private final Set<String> visited = new LinkedHashSet<>();       // URLs que já foram enfileirados alguma vez (persistente)
    private final Map<String, Integer> crawlDepth = new HashMap<>(); // menor profundidade conhecida por URL
    private final File queueFile;
    private BufferedWriter queueWriter;
    private int logOpsCount = 0;

    /**
     * Tokenizador da pesquisa: preserva um prefixo {@code -} quando ele inicia um token seguido de
     * pelo menos uma letra/número ({@code "java -python" -> ["java", "-python"]}); um traço a meio
     * de palavra ({@code "ex-aluno"}) continua a ser tratado apenas como separador.
     */
    private static final Pattern TOKENIZER = Pattern.compile("(?:^|[^\\p{L}\\p{N}])(-?(?:\\p{L}|\\p{N})+)");

    private final AtomicInteger roundRobin = new AtomicInteger();
    private final AtomicBoolean notifyScheduled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "gateway-monitor");
        t.setDaemon(true);
        return t;
    });
    private SystemStats lastStats; // protegido por synchronized(this) em notifyIfChanged e no construtor

    /**
     * Construtor da Gateway utilizando o ficheiro padrão de persistência de URLs.
     *
     * @param registry Referência para o RMI Registry onde os Barrels estão ou serão registados
     * @throws RemoteException se ocorrer um erro durante a exportação RMI do objeto
     */
    public GatewayServer(Registry registry) throws RemoteException {
        this(registry, new File(GoogolConfig.get("queue.file", DEFAULT_QUEUE_FILE)));
    }

    /**
     * Construtor da Gateway especificando o ficheiro de persistência de URLs.
     * Permite isolar ambientes de teste e produção.
     *
     * @param registry Referência para o RMI Registry
     * @param queueFile Ficheiro em disco para persistência da fila de URLs
     * @throws RemoteException se ocorrer um erro durante a exportação RMI do objeto
     */
    public GatewayServer(Registry registry, File queueFile) throws RemoteException {
        super();
        this.registry = registry;
        this.queueFile = queueFile;

        this.pageSize = Math.max(1, GoogolConfig.getInt("search.page.size", 10));
        this.cacheTtlMs = Math.max(0, GoogolConfig.getLong("cache.ttl.ms", 30_000));
        this.cacheMax = Math.max(1, GoogolConfig.getInt("cache.max.entries", 200));
        this.compactThreshold = Math.max(1, GoogolConfig.getInt("queue.compact.threshold", 200));
        this.inFlightTimeoutMs = Math.max(1_000, GoogolConfig.getLong("queue.inflight.timeout.ms", 120_000));
        int configuredDepth = GoogolConfig.getInt("crawler.max.depth", -1);
        if (configuredDepth < -1) {
            System.err.println("Aviso: crawler.max.depth inválido (" + configuredDepth
                    + "); usa-se 0 (apenas URLs submetidos).");
            configuredDepth = 0;
        }
        this.maxCrawlDepth = configuredDepth;

        this.cache = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> e) {
                return size() > GatewayServer.this.cacheMax;
            }
        });

        loadQueueFromDisk();
        refreshBarrels();
        this.lastStats = computeStats();

        // Adiciona shutdown hook para fechar e compactar a fila em disco graciosamente
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            close();
        }, "gateway-shutdown"));

        executor.scheduleWithFixedDelay(this::monitor, 0, 2, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ pesquisa

    /**
     * {@inheritDoc}
     */
    @Override
    public SearchPage search(String query, int page) throws RemoteException {
        String[] terms = normalize(query);
        if (terms.length == 0) return new SearchPage(new ArrayList<>(), 0, pageSize, 0);
        // Pesquisa com apenas exclusões (ex.: "-python") não tem termos positivos:
        // devolve uma página vazia sem recorrer aos Barrels.
        boolean onlyExclusions = true;
        for (String t : terms) {
            if (!t.startsWith("-")) { onlyExclusions = false; break; }
        }
        if (onlyExclusions) return new SearchPage(new ArrayList<>(), 0, pageSize, 0);
        if (page < 0) page = 0;
        String key = String.join(" ", terms);

        if (page == 0) { // só conta a pesquisa original, não a navegação entre páginas
            queryCounts.merge(key, 1, Integer::sum);
            scheduleNotify();
        }

        List<SearchResult> all = null;
        CacheEntry ce = cache.get(key);
        if (ce != null && ce.expires() > System.currentTimeMillis()) all = ce.results();

        if (all == null) {
            all = withFailover(b -> b.search(terms), true);
            if (!all.isEmpty())
                cache.put(key, new CacheEntry(all, System.currentTimeMillis() + cacheTtlMs));
        }

        int from = Math.min(page * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        return new SearchPage(all.subList(from, to), page, pageSize, all.size());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return withFailover(b -> b.getIncomingLinks(url), false);
    }

    /**
     * Normaliza a string de pesquisa, convertendo para minúsculas e separando em palavras
     * (letras/números), descartando pontuação — a mesma tokenização usada pelo Downloader.
     * <p>
     * Suporte a pesquisas avançadas: um token que comece por {@code -} seguido de pelo menos
     * uma letra/número mantém o prefixo {@code -} (operador de exclusão, interpretado pelo
     * {@code BarrelIndex.search}). Um {@code -} isolado ou um traço a meio de palavra
     * (ex.: {@code ex-aluno}) continua a ser tratado apenas como separador.
     * </p>
     *
     * @param query String bruta com os termos de pesquisa
     * @return Array de palavras normalizadas (sem entradas vazias)
     */
    private static String[] normalize(String query) {
        if (query == null) return new String[0];
        String q = query.trim().toLowerCase();
        if (q.isEmpty()) return new String[0];
        List<String> terms = new ArrayList<>();
        Matcher m = TOKENIZER.matcher(q);
        while (m.find()) {
            String term = m.group(1);
            if (term.startsWith("-")) {
                if (term.length() > 1 && StopWords.shouldIndex(term.substring(1))) {
                    terms.add(term);
                }
            } else if (StopWords.shouldIndex(term)) {
                terms.add(term);
            }
        }
        return terms.toArray(new String[0]);
    }

    // ------------------------------------------------------------------ failover e balanceamento

    /**
     * Executa uma operação remota num Storage Barrel com balanceamento round-robin e tolerância a falhas.
     * <p>
     * Se um Barrel lançar qualquer {@link RemoteException} (ex: quebra de rede, ConnectException, processo terminado),
     * a Gateway remove-o imediatamente do conjunto de Barrels ativos, reagenda o envio das estatísticas
     * aos clientes e tenta o próximo Barrel disponível de forma 100% transparente.
     * </p>
     *
     * @param <T> Tipo do resultado retornado pela chamada
     * @param call Função com a operação a executar no Barrel selecionado
     * @param measure Se true, mede o tempo de resposta e acumula nas métricas de desempenho do Barrel
     * @return Resultado devolvido pelo Barrel
     * @throws RemoteException se nenhum Barrel estiver disponível ou todos falharem após tentativas
     */
    private <T> T withFailover(BarrelCall<T> call, boolean measure) throws RemoteException {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (barrels.isEmpty()) refreshBarrels();
            List<String> names = new ArrayList<>(barrels.keySet());
            Collections.sort(names);
            if (!names.isEmpty()) {
                int start = Math.floorMod(roundRobin.getAndIncrement(), names.size());
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get((start + i) % names.size());
                    Barrel b = barrels.get(name);
                    if (b == null) continue;
                    long t0 = System.nanoTime();
                    try {
                        T result = call.call(b);
                        if (measure) recordTime(name, (System.nanoTime() - t0) / 1_000_000);
                        return result;
                    } catch (RemoteException e) {
                        System.err.println("Aviso: Falha de comunicação com " + name + " ("
                                + e.getClass().getSimpleName() + ": " + e.getMessage()
                                + "). Barrel removido da lista ativa; a tentar failover...");
                        barrels.remove(name);
                        sizes.remove(name);
                        scheduleNotify(); // Notifica listeners imediatamente da queda do Barrel
                    }
                }
            }
            refreshBarrels(); // Todos os Barrels falharam ou nenhum conhecido: tenta redescobrir no registry
        }
        throw new RemoteException("Nenhum Storage Barrel disponível no momento");
    }

    /**
     * Regista o tempo de resposta medido para um determinado Barrel, atualizando o histórico para estatísticas.
     *
     * @param barrel Nome do Barrel
     * @param ms Duração da resposta em milissegundos
     */
    private void recordTime(String barrel, long ms) {
        long[] t = timing.computeIfAbsent(barrel, k -> new long[2]);
        synchronized (t) { t[0]++; t[1] += ms; }
        scheduleNotify();
    }

    /**
     * Sincroniza a lista de Barrels ativos com o RMI Registry.
     * Remove entradas inativas e valida instâncias ativas através de {@link Barrel#ping()}.
     */
    private synchronized void refreshBarrels() {
        try {
            Set<String> bound = new HashSet<>();
            for (String n : registry.list()) {
                if (n.startsWith(BarrelServer.NAME_PREFIX)) {
                    bound.add(n);
                }
            }

            // Remove barrels que já não constam no registry
            barrels.keySet().retainAll(bound);
            sizes.keySet().retainAll(bound);

            for (String n : bound) {
                if (barrels.containsKey(n)) {
                    // Valida se o stub existente continua contactável
                    try {
                        if (barrels.get(n).ping()) continue;
                    } catch (RemoteException e) {
                        barrels.remove(n);
                        sizes.remove(n);
                    }
                }
                try {
                    Barrel b = (Barrel) registry.lookup(n);
                    if (b.ping()) {
                        barrels.put(n, b);
                        sizes.put(n, b.getIndexSize());
                        System.out.println("Storage Barrel descoberto e ativo: " + n);
                    }
                } catch (RemoteException | NotBoundException e) {
                    // Registo morto/antigo no registry: ignorar
                }
            }
        } catch (RemoteException e) {
            System.err.println("Aviso: Erro ao consultar o RMI Registry na Gateway: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ fila de URLs resiliente

    /**
     * {@inheritDoc}
     * <p>
     * Pedido explícito do utilizador (via Cliente RMI): permite reindexar um URL já visitado,
     * mas continua a não duplicar um URL que esteja pendente ou em processamento.
     * </p>
     */
    @Override
    public boolean indexUrl(String url) throws RemoteException {
        if (!validUrl(url)) return false;
        String clean = url.trim();
        synchronized (queueLock) {
            // Se já está pendente ou em processamento, não duplicar
            if (queued.contains(clean)) {
                Integer previousDepth = crawlDepth.put(clean, 0);
                if (previousDepth != null && previousDepth != 0) {
                    appendLogEntry("+ 0 " + clean);
                    afterLogWriteLocked();
                }
                return true;
            }
            // Se já foi visitado, remove do visited para permitir reindexar
            visited.remove(clean);
            urlQueue.add(clean);
            queued.add(clean);
            crawlDepth.put(clean, 0);
            appendLogEntry("+ 0 " + clean);
            afterLogWriteLocked();
        }
        return true;
    }

    /**
     * Valida sintaticamente se um URL possui esquema http/https e um host válido.
     *
     * @param url String com o URL
     * @return true se o URL for bem formado e http/https; false caso contrário
     */
    private static boolean validUrl(String url) {
        if (url == null) return false;
        try {
            URI u = new URI(url.trim());
            String s = u.getScheme();
            return u.getHost() != null && ("http".equalsIgnoreCase(s) || "https".equalsIgnoreCase(s));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Valida o URL, ignora URLs já visitados (enfileirados alguma vez), garante adição atómica
     * em memória e persistência síncrona no log em disco.
     * </p>
     */
    @Override
    public void enqueue(String url) throws RemoteException {
        if (!validUrl(url)) return;
        String clean = url.trim();
        synchronized (queueLock) {
            // URLs descobertos pelos Downloaders: ignorar se já visitado
            if (visited.contains(clean)) {
                return;
            }
            if (queued.add(clean)) {
                urlQueue.add(clean);
                visited.add(clean);
                crawlDepth.put(clean, 0);
                appendLogEntry("+ 0 " + clean);
                afterLogWriteLocked();
            }
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Valida cada URL, ignora URLs já visitados (enfileirados alguma vez), garante adição atómica
     * em lote e persistência no log em disco.
     * </p>
     */
    @Override
    public void enqueueAll(List<String> urls) throws RemoteException {
        if (urls == null || urls.isEmpty()) return;
        synchronized (queueLock) {
            boolean added = false;
            for (String u : urls) {
                if (!validUrl(u)) continue;
                String clean = u.trim();
                // URLs descobertos pelos Downloaders: ignorar se já visitado
                if (visited.contains(clean)) {
                    continue;
                }
                if (queued.add(clean)) {
                    urlQueue.add(clean);
                    visited.add(clean);
                    crawlDepth.put(clean, 0);
                    appendLogEntry("+ 0 " + clean);
                    added = true;
                }
            }
            if (added) afterLogWriteLocked();
        }
    }

    @Override
    public void enqueueChildren(String parentUrl, List<String> urls) throws RemoteException {
        if (parentUrl == null || urls == null || urls.isEmpty()) return;
        synchronized (queueLock) {
            int parentDepth = crawlDepth.getOrDefault(parentUrl.trim(), defaultCrawlDepth());
            if (maxCrawlDepth >= 0 && parentDepth >= maxCrawlDepth) return;
            int childDepth = parentDepth + 1;
            boolean added = false;
            for (String url : urls) {
                if (!validUrl(url)) continue;
                String clean = url.trim();
                Integer previousDepth = crawlDepth.get(clean);
                if (previousDepth != null && previousDepth <= childDepth) continue;

                if (queued.contains(clean)) {
                    crawlDepth.put(clean, childDepth);
                    appendLogEntry("+ " + childDepth + " " + clean);
                    added = true;
                    continue;
                }
                if (visited.contains(clean)) continue;
                if (queued.add(clean)) {
                    urlQueue.add(clean);
                    visited.add(clean);
                    crawlDepth.put(clean, childDepth);
                    appendLogEntry("+ " + childDepth + " " + clean);
                    added = true;
                }
            }
            if (added) afterLogWriteLocked();
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Retira o próximo URL e marca-o como "em processamento" (in-flight), sem o remover
     * do estado durável. A remoção definitiva só acontece em {@link #ack(String)}.
     * Assim, se o Downloader ou a Gateway falharem a meio, o URL não se perde: é
     * restaurado no arranque ou reenfileirado após {@code queue.inflight.timeout.ms}.
     * </p>
     */
    @Override
    public String take() throws RemoteException {
        synchronized (queueLock) {
            requeueExpiredLocked();
            String u = urlQueue.poll();
            if (u != null) inFlight.put(u, System.currentTimeMillis());
            return u;
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Confirma o processamento do URL. O URL é adicionado ao conjunto de visitados
     * para garantir deduplicação persistente mesmo após compactação do log.
     * </p>
     */
    @Override
    public void ack(String url) throws RemoteException {
        if (url == null) return;
        String clean = url.trim();
        synchronized (queueLock) {
            if (inFlight.remove(clean) == null) return; // já confirmado/re-enfileirado
            queued.remove(clean);
            visited.add(clean); // URL processado = visitado (persistência de deduplicação)
            appendLogEntry("- " + crawlDepth.getOrDefault(clean, maxCrawlDepth) + " " + clean);
            afterLogWriteLocked();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int size() throws RemoteException {
        synchronized (queueLock) {
            return urlQueue.size();
        }
    }

    /**
     * Reenfileira URLs cujo processamento excedeu o tempo limite (Downloader morto/lento).
     * Deve ser chamado com {@link #queueLock} adquirido.
     */
    private void requeueExpiredLocked() {
        if (inFlight.isEmpty()) return;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Long>> it = inFlight.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (now - e.getValue() >= inFlightTimeoutMs) {
                it.remove();
                urlQueue.add(e.getKey()); // 'queued' mantém-se: continua por confirmar
            }
        }
    }

    /**
     * Regista uma operação de escrita no log e dispara compactação quando o limiar é atingido.
     * Deve ser chamado com {@link #queueLock} adquirido.
     */
    private void afterLogWriteLocked() {
        logOpsCount++;
        if (logOpsCount >= compactThreshold) compactLogLocked(true);
    }

    /**
     * Carrega os URLs pendentes e visitados a partir do ficheiro de persistência no arranque.
     * Qualquer URL que estivesse in-flight quando a Gateway caiu volta a ficar pendente
     * (semântica at-least-once). Executa automaticamente uma compactação.
     */
    private void loadQueueFromDisk() {
        synchronized (queueLock) {
            if (queueFile.exists() && queueFile.length() > 0) {
                try (BufferedReader br = new BufferedReader(new FileReader(queueFile, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        line = line.trim();
                        if (line.isEmpty()) continue;
                        if (line.startsWith("+ ")) {
                            QueueFileEntry entry = parseQueueFileEntry(line.substring(2));
                            String u = entry.url();
                            if (!u.isEmpty()) {
                                if (queued.add(u)) {
                                    urlQueue.add(u);
                                }
                                visited.add(u); // URLs enfileirados são visitados
                                crawlDepth.put(u, entry.depth());
                            }
                        } else if (line.startsWith("- ")) {
                            String u = parseQueueFileEntry(line.substring(2)).url();
                            if (!u.isEmpty()) {
                                queued.remove(u);
                                urlQueue.remove(u);
                                // visited mantém-se - URL já foi processado
                            }
                        } else if (line.startsWith("S ")) {
                            // Linha de URL visitado (semântica persistente)
                            QueueFileEntry entry = parseQueueFileEntry(line.substring(2));
                            String u = entry.url();
                            if (!u.isEmpty()) {
                                visited.add(u);
                                crawlDepth.put(u, entry.depth());
                            }
                        } else {
                            // Compatibilidade com ficheiros simples contendo 1 URL por linha
                            if (queued.add(line)) {
                                urlQueue.add(line);
                            }
                            visited.add(line);
                            crawlDepth.put(line, defaultCrawlDepth());
                        }
                    }
                    System.out.println("Fila de URLs restaurada do disco com " + urlQueue.size() + " URLs pendentes (" + visited.size() + " visitados).");
                } catch (IOException e) {
                    System.err.println("Aviso ao ler ficheiro de persistência da fila: " + e.getMessage());
                }
            }
            inFlight.clear();
            compactLogLocked(true);
        }
    }

    private QueueFileEntry parseQueueFileEntry(String value) {
        String clean = value.trim();
        int separator = clean.indexOf(' ');
        if (separator > 0) {
            try {
                int depth = Integer.parseInt(clean.substring(0, separator));
                if (depth >= 0) {
                    return new QueueFileEntry(clean.substring(separator + 1).trim(), depth);
                }
            } catch (NumberFormatException ignored) {
                // Legacy queue entries contain only the URL.
            }
        }
        return new QueueFileEntry(clean, defaultCrawlDepth());
    }

    private int defaultCrawlDepth() {
        return maxCrawlDepth < 0 ? 0 : maxCrawlDepth;
    }

    /**
     * Escreve uma entrada no ficheiro de log da fila e descarrega imediatamente os buffers.
     *
     * @param entry Linha a escrever no log (ex: "+ URL" ou "- URL")
     */
    private void appendLogEntry(String entry) {
        try {
            if (queueWriter == null) {
                openWriterLocked();
            }
            if (queueWriter != null) {
                queueWriter.write(entry);
                queueWriter.newLine();
                queueWriter.flush();
            }
        } catch (IOException e) {
            System.err.println("Erro ao persistir entrada na fila de URLs: " + e.getMessage());
        }
    }

    /**
     * Abre o escritor em modo append para o ficheiro de persistência.
     */
    private void openWriterLocked() {
        try {
            File parent = queueFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            queueWriter = new BufferedWriter(new FileWriter(queueFile, StandardCharsets.UTF_8, true));
        } catch (IOException e) {
            System.err.println("Erro ao abrir escritor para fila de URLs: " + e.getMessage());
        }
    }

    /**
     * Fecha com segurança o escritor do ficheiro de log.
     */
    private void closeWriterLocked() {
        if (queueWriter != null) {
            try {
                queueWriter.close();
            } catch (IOException ignored) {}
            queueWriter = null;
        }
    }

    /**
     * Compacta o ficheiro de log em disco, reescrevendo unicamente os URLs ainda por confirmar
     * (pendentes + in-flight) e o conjunto de URLs visitados, preservando o estado mesmo perante um crash.
     * Deve ser chamado sempre com o lock {@link #queueLock} adquirido.
     *
     * @param reopen se true, reabre o escritor em modo append no fim
     */
    private void compactLogLocked(boolean reopen) {
        closeWriterLocked();
        try {
            File parent = queueFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (BufferedWriter bw = new BufferedWriter(new FileWriter(queueFile, StandardCharsets.UTF_8, false))) {
                for (String url : queued) {
                    bw.write("+ " + crawlDepth.getOrDefault(url, maxCrawlDepth) + " " + url);
                    bw.newLine();
                }
                for (String url : visited) {
                    bw.write("S " + crawlDepth.getOrDefault(url, maxCrawlDepth) + " " + url);
                    bw.newLine();
                }
                bw.flush();
            }
            logOpsCount = 0;
        } catch (IOException e) {
            System.err.println("Aviso ao compactar ficheiro da fila de URLs: " + e.getMessage());
        } finally {
            if (reopen) openWriterLocked();
        }
    }

    /**
     * Encerra graciosamente os recursos da Gateway (ficheiro de log e executor de monitorização).
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return; // idempotente: shutdown hook + chamada explícita
        synchronized (queueLock) {
            compactLogLocked(false);
            closeWriterLocked();
        }
        executor.shutdownNow();
    }

    // ------------------------------------------------------------------ estatísticas e callbacks

    /**
     * {@inheritDoc}
     */
    @Override
    public SystemStats getStats() throws RemoteException {
        return computeStats();
    }

    /**
     * {@inheritDoc}
     * <p>
     * Regista o listener de forma thread-safe sem duplicações e envia imediatamente
     * o snapshot de estatísticas atual. Se a chamada remota inicial falhar, o listener
     * é prontamente desregistado.
     * </p>
     */
    @Override
    public void registerStatsListener(StatsListener l) throws RemoteException {
        if (l == null) return;
        listeners.addIfAbsent(l);
        SystemStats current;
        synchronized (this) {
            current = computeStats();
            lastStats = current;
        }
        try {
            l.onStatsChanged(current); // Envio imediato do estado inicial
        } catch (RemoteException e) {
            listeners.remove(l);
            throw e;
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void unregisterStatsListener(StatsListener l) throws RemoteException {
        if (l != null) {
            listeners.remove(l);
        }
    }

    @Override
    public synchronized void registerBarrel(String id, Barrel barrel, String token)
            throws RemoteException {
        validateBarrelRegistration(id, token);
        if (barrel == null || !barrel.ping()) {
            throw new RemoteException("Barrel inválido/inacessível.");
        }

        String barrelName = BarrelServer.NAME_PREFIX + id;
        registry.rebind(barrelName, barrel);
        System.out.println("Barrel " + id + " registado remotamente no Registry.");
    }

    @Override
    public synchronized void unregisterBarrel(String id, String token) throws RemoteException {
        validateBarrelRegistration(id, token);
        unbindIfPresent(BarrelServer.NAME_PREFIX + id);
        System.out.println("Barrel " + id + " removido do Registry.");
    }

    private void validateBarrelRegistration(String id, String token) throws RemoteException {
        String expectedToken = GoogolConfig.get("barrel.registration.token", "");
        if (expectedToken.isEmpty() || token == null || !MessageDigest.isEqual(
                expectedToken.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            throw new AccessException("Registo remoto recusado: token inválido ou não configurado.");
        }
        if (id == null || !id.matches("[A-Za-z0-9_-]+")) {
            throw new AccessException("Identificador de Barrel inválido.");
        }
        boolean configured = Arrays.stream(GoogolConfig.get("barrel.replicas", "1,2").split(","))
                .map(String::trim)
                .anyMatch(id::equals);
        if (!configured) {
            throw new AccessException("Barrel " + id + " não está listado em barrel.replicas.");
        }
    }

    private void unbindIfPresent(String name) throws RemoteException {
        try {
            registry.unbind(name);
        } catch (NotBoundException ignored) {
            // Já foi removido.
        }
    }

    /**
     * Calcula o instantâneo atual de estatísticas: top 10 pesquisas, tamanhos de índices e tempos médios de resposta.
     *
     * @return Objeto {@link SystemStats} calculado
     */
    private SystemStats computeStats() {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(queryCounts.entrySet());
        entries.sort((a, b) -> b.getValue() != a.getValue().intValue()
                ? Integer.compare(b.getValue(), a.getValue()) : a.getKey().compareTo(b.getKey()));
        Map<String, Integer> top = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(10, entries.size()); i++)
            top.put(entries.get(i).getKey(), entries.get(i).getValue());

        Map<String, Integer> sz = new TreeMap<>();
        Map<String, Double> avg = new TreeMap<>();
        for (String name : barrels.keySet()) {
            sz.put(name, sizes.getOrDefault(name, 0));
            long[] t = timing.get(name);
            double ds = 0.0;
            if (t != null) synchronized (t) { if (t[0] > 0) ds = (double) t[1] / t[0] / 100.0; }
            avg.put(name, Math.round(ds * 10) / 10.0);
        }
        return new SystemStats(top, sz, avg);
    }

    /**
     * Agenda assincronamente no executor a notificação aos listeners se houver alterações
     * nas estatísticas. As notificações são coalescidas: enquanto uma está agendada/em curso,
     * pedidos adicionais não acumulam tarefas no executor.
     */
    private void scheduleNotify() {
        if (!notifyScheduled.compareAndSet(false, true)) return;
        try {
            executor.execute(() -> {
                notifyScheduled.set(false);
                notifyIfChanged();
            });
        } catch (RejectedExecutionException e) {
            notifyScheduled.set(false); // Gateway em encerramento
        }
    }

    /**
     * Notifica todos os listeners registados via callback RMI estritamente quando o estado das estatísticas mudar.
     * <p>
     * O cálculo e a atualização de {@code lastStats} são feitos sob o monitor da Gateway, mas as
     * chamadas remotas são efetuadas fora do lock (sobre uma cópia da lista de subscritores), para
     * que um cliente lento não bloqueie as pesquisas nem o monitor.
     * Se um listener estiver inalcançável (RemoteException), é removido de imediato sem bloquear
     * nem lançar exceções para os restantes listeners.
     * </p>
     */
    private void notifyIfChanged() {
        SystemStats s;
        List<StatsListener> snapshot;
        synchronized (this) {
            s = computeStats();
            if (s.equals(lastStats)) return; // Notifica apenas perante mudanças reais
            lastStats = s;
            snapshot = new ArrayList<>(listeners);
        }

        for (StatsListener l : snapshot) {
            try {
                l.onStatsChanged(s);
            } catch (RemoteException e) {
                System.out.println("StatsListener inalcançável detetado (" + e.getClass().getSimpleName()
                        + "). Removido da lista de callbacks.");
                listeners.remove(l);
            } catch (Throwable t) {
                System.err.println("Erro inesperado no callback de estatísticas: " + t.getMessage());
                listeners.remove(l);
            }
        }
    }

    /**
     * Tarefa periódica de monitorização executada em background:
     * descobre novos Barrels, atualiza os tamanhos de índice e dispara notificações caso hajam alterações.
     */
    private void monitor() {
        try {
            refreshBarrels();
            boolean changed = false;
            for (Map.Entry<String, Barrel> e : new ArrayList<>(barrels.entrySet())) {
                try {
                    int sz = e.getValue().getIndexSize();
                    Integer prev = sizes.put(e.getKey(), sz);
                    if (prev == null || prev != sz) {
                        changed = true;
                    }
                } catch (RemoteException ex) {
                    barrels.remove(e.getKey());
                    sizes.remove(e.getKey());
                    changed = true;
                }
            }
            if (changed) {
                notifyIfChanged();
            }
        } catch (Throwable t) {
            System.err.println("Erro no monitor da Gateway: " + t);
        }
    }

    // ------------------------------------------------------------------ main

    /**
     * Ponto de entrada para o servidor Gateway.
     * Localiza ou cria o RMI Registry na porta indicada e regista a instância de {@link GatewayServer}.
     *
     * @param args Argumentos da linha de comandos: [portoRegistry] (predefinição: 1099)
     */
    @SuppressWarnings("CallToPrintStackTrace")
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : GoogolConfig.getInt("registry.port", 1099);
        try {
            Registry localReg;
            try {
                localReg = LocateRegistry.createRegistry(port);
            } catch (ExportException e) {
                localReg = LocateRegistry.getRegistry(port); // já existia
            }
            registryRef = localReg;
            Registry remoteReg = LocateRegistry.getRegistry("localhost", port);
            GatewayServer gw = new GatewayServer(remoteReg);
            localReg.rebind(GATEWAY_NAME, gw);
            System.out.println("Gateway pronta no porto " + port + " (nome: " + GATEWAY_NAME + ").");
        } catch (Exception e) {
            System.err.println("Erro ao iniciar a Gateway: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
