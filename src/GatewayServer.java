import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.ExportException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Servidor RPC/RMI Gateway: ponto de entrada único e transparente para os clientes do Googol.
 * A Gateway não armazena o índice; atua como coordenadora, balanceadora e monitora:
 *
 * <ul>
 *   <li><b>Descoberta</b>: os Barrels são descobertos dinamicamente no RMI Registry (prefixo "BarrelService_*")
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
    private static final int PAGE_SIZE = 10;
    private static final long CACHE_TTL_MS = 30_000;
    private static final int CACHE_MAX = 200;
    private static final int COMPACT_THRESHOLD = 200;

    /**
     * Interface funcional interna para encapsular invocações remotas a um {@link BarrelService}.
     *
     * @param <T> Tipo de retorno da chamada
     */
    private interface BarrelCall<T> {
        T call(BarrelService b) throws RemoteException;
    }

    /**
     * Entrada na cache LRU de pesquisas, contendo a lista completa de resultados e o timestamp de expiração.
     */
    private record CacheEntry(List<SearchResult> results, long expires) {}

    @SuppressWarnings("FieldCanBeLocal")
    private static Registry registryRef; // referência forte ao registry criado localmente

    private final Registry registry;
    private final Map<String, BarrelService> barrels = new ConcurrentHashMap<>();
    private final Map<String, Integer> sizes = new ConcurrentHashMap<>();
    private final Map<String, long[]> timing = new ConcurrentHashMap<>(); // barrel -> {nº pedidos, soma ms}
    private final Map<String, Integer> queryCounts = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> e) {
                    return size() > CACHE_MAX;
                }
            });
    private final CopyOnWriteArrayList<StatsListener> listeners = new CopyOnWriteArrayList<>();

    // --- Estruturas da fila de URLs resiliente com persistência em disco ---
    private final Object queueLock = new Object();
    private final Queue<String> urlQueue = new LinkedList<>();
    private final Set<String> queued = new HashSet<>();
    private final File queueFile;
    private BufferedWriter queueWriter;
    private int logOpsCount = 0;

    private final AtomicInteger roundRobin = new AtomicInteger();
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
        this(registry, new File(DEFAULT_QUEUE_FILE));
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
        if (terms.length == 0) return new SearchPage(new ArrayList<>(), 0, PAGE_SIZE, 0);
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
                cache.put(key, new CacheEntry(all, System.currentTimeMillis() + CACHE_TTL_MS));
        }

        int from = Math.min(page * PAGE_SIZE, all.size());
        int to = Math.min(from + PAGE_SIZE, all.size());
        return new SearchPage(all.subList(from, to), page, PAGE_SIZE, all.size());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return withFailover(b -> b.getIncomingLinks(url), false);
    }

    /**
     * Normaliza a string de pesquisa, convertendo para minúsculas e dividindo por espaços em branco.
     *
     * @param query String bruta com os termos de pesquisa
     * @return Array de palavras normalizadas (sem espaços vazios)
     */
    private static String[] normalize(String query) {
        if (query == null) return new String[0];
        String q = query.trim().toLowerCase();
        return q.isEmpty() ? new String[0] : q.split("\\s+");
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
                    BarrelService b = barrels.get(name);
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
     * Remove entradas inativas e valida instâncias ativas através de {@link BarrelService#ping()}.
     */
    private synchronized void refreshBarrels() {
        try {
            Set<String> bound = new HashSet<>();
            for (String n : registry.list()) {
                if (n.startsWith(StorageBarrelServer.NAME_PREFIX)) {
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
                    BarrelService b = (BarrelService) registry.lookup(n);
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
     */
    @Override
    public boolean indexUrl(String url) throws RemoteException {
        if (!validUrl(url)) return false;
        enqueue(url.trim());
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
     * Garante adição atómica em memória e persistência síncrona no log em disco.
     * </p>
     */
    @Override
    public void enqueue(String url) throws RemoteException {
        if (url == null || url.isBlank()) return;
        String clean = url.trim();
        synchronized (queueLock) {
            if (queued.add(clean)) {
                urlQueue.add(clean);
                appendLogEntry("+ " + clean);
            }
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Garante adição atómica em lote e persistência no log em disco.
     * </p>
     */
    @Override
    public void enqueueAll(List<String> urls) throws RemoteException {
        if (urls == null || urls.isEmpty()) return;
        synchronized (queueLock) {
            for (String u : urls) {
                if (u != null && !u.isBlank()) {
                    String clean = u.trim();
                    if (queued.add(clean)) {
                        urlQueue.add(clean);
                        appendLogEntry("+ " + clean);
                    }
                }
            }
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Retira o próximo URL de forma thread-safe e regista a remoção no log de persistência.
     * Dispara compactação periódica do log quando o limiar de operações é atingido.
     * </p>
     */
    @Override
    public String take() throws RemoteException {
        synchronized (queueLock) {
            String u = urlQueue.poll();
            if (u != null) {
                queued.remove(u);
                appendLogEntry("- " + u);
                logOpsCount++;
                if (logOpsCount >= COMPACT_THRESHOLD) {
                    compactLogLocked();
                }
            }
            return u;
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
     * Carrega os URLs pendentes a partir do ficheiro de persistência no arranque.
     * Executa automaticamente uma compactação para manter o ficheiro limpo.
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
                            String u = line.substring(2).trim();
                            if (!u.isEmpty() && queued.add(u)) {
                                urlQueue.add(u);
                            }
                        } else if (line.startsWith("- ")) {
                            String u = line.substring(2).trim();
                            if (!u.isEmpty()) {
                                queued.remove(u);
                                urlQueue.remove(u);
                            }
                        } else {
                            // Compatibilidade com ficheiros simples contendo 1 URL por linha
                            if (queued.add(line)) {
                                urlQueue.add(line);
                            }
                        }
                    }
                    System.out.println("Fila de URLs restaurada do disco com " + urlQueue.size() + " URLs pendentes.");
                } catch (IOException e) {
                    System.err.println("Aviso ao ler ficheiro de persistência da fila: " + e.getMessage());
                }
            }
            compactLogLocked();
        }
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
     * Compacta o ficheiro de log em disco, reescrevendo unicamente os URLs pendentes atuais.
     * Deve ser chamado sempre com o lock {@link #queueLock} adquirido.
     */
    private void compactLogLocked() {
        closeWriterLocked();
        try {
            File parent = queueFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (BufferedWriter bw = new BufferedWriter(new FileWriter(queueFile, StandardCharsets.UTF_8, false))) {
                for (String url : urlQueue) {
                    bw.write("+ " + url);
                    bw.newLine();
                }
                bw.flush();
            }
            logOpsCount = 0;
        } catch (IOException e) {
            System.err.println("Aviso ao compactar ficheiro da fila de URLs: " + e.getMessage());
        } finally {
            openWriterLocked();
        }
    }

    /**
     * Encerra graciosamente os recursos da Gateway (ficheiro de log e executor de monitorização).
     */
    @Override
    public void close() {
        synchronized (queueLock) {
            compactLogLocked();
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
     * Agenda assincronamente no executor a notificação aos listeners se houver alterações nas estatísticas.
     */
    private void scheduleNotify() {
        executor.execute(this::notifyIfChanged);
    }

    /**
     * Notifica todos os listeners registados via callback RMI estritamente quando o estado das estatísticas mudar.
     * <p>
     * Se um listener estiver inalcançável (RemoteException), é removido de imediato da lista de subscritores
     * sem bloquear nem lançar exceções para os restantes listeners.
     * </p>
     */
    private synchronized void notifyIfChanged() {
        SystemStats s = computeStats();
        if (s.equals(lastStats)) return; // Notifica apenas perante mudanças reais
        lastStats = s;

        for (StatsListener l : listeners) {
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
            for (Map.Entry<String, BarrelService> e : new ArrayList<>(barrels.entrySet())) {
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
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 1099;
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
