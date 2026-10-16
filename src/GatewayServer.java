import java.net.URI;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.ExportException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Servidor RPC/RMI Gateway: ponto de entrada único e transparente para os clientes do Googol.
 * A Gateway não armazena o índice; atua como coordenadora, balanceadora e monitora:
 *
 * <ul>
 *   <li><b>Descoberta</b>: os Barrels são descobertos no RMI Registry (nomes "BarrelService_*") e validados com ping().</li>
 *   <li><b>Balanceamento</b>: distribuição de pedidos em round-robin sobre os Barrels ativos.</li>
 *   <li><b>Failover</b>: se um Barrel lançar RemoteException a meio de um pedido, é retirado da lista e o
 *       mesmo pedido é repetido noutro Barrel; o cliente não nota a falha.</li>
 *   <li><b>Cache</b>: resultados de pesquisas recentes (TTL de 30 s, política LRU).</li>
 *   <li><b>Estatísticas</b>: top 10 pesquisas, Barrels ativos com tamanho do índice e tempo médio por Barrel
 *       (em décimas de segundo). Enviadas por callback ({@link StatsListener}) apenas quando sofrem alterações.</li>
 *   <li><b>Fila de URLs</b>: incorporada aqui ({@link UrlQueueService}); o processo indexUrl() é resiliente a falhas de Barrels.</li>
 * </ul>
 * <p>
 * Uso: {@code java GatewayServer [portoRegistry]}
 */
public class GatewayServer extends UnicastRemoteObject implements GatewayService, UrlQueueService {
    /** Nome com que o serviço Gateway é registado no RMI Registry. */
    public static final String GATEWAY_NAME = "GatewayService";
    private static final int PAGE_SIZE = 10;
    private static final long CACHE_TTL_MS = 30_000;
    private static final int CACHE_MAX = 200;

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
    private static final class CacheEntry {
        final List<SearchResult> results;
        final long expires;

        CacheEntry(List<SearchResult> r, long e) {
            results = r;
            expires = e;
        }
    }

    private static Registry registryRef; // referência forte ao registry criado localmente

    private final Registry registry;
    private final Map<String, BarrelService> barrels = new ConcurrentHashMap<>();
    private final Map<String, Integer> sizes = new ConcurrentHashMap<>();
    private final Map<String, long[]> timing = new ConcurrentHashMap<>(); // barrel -> {nº pedidos, soma ms}
    private final Map<String, Integer> queryCounts = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, CacheEntry>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> e) {
                    return size() > CACHE_MAX;
                }
            });
    private final List<StatsListener> listeners = new CopyOnWriteArrayList<>();
    private final Queue<String> urlQueue = new ConcurrentLinkedQueue<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final AtomicInteger roundRobin = new AtomicInteger();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "gateway-monitor");
        t.setDaemon(true);
        return t;
    });
    private SystemStats lastStats; // protegido por synchronized(this) em notifyIfChanged

    /**
     * Construtor da Gateway. Inicializa os agendamentos periódicos de monitorização dos Barrels.
     *
     * @param registry Referência para o RMI Registry onde os Barrels estão ou serão registados
     * @throws RemoteException se ocorrer um erro durante a exportação RMI do objeto
     */
    protected GatewayServer(Registry registry) throws RemoteException {
        super();
        this.registry = registry;
        executor.scheduleWithFixedDelay(this::monitor, 0, 2, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ pesquisa

    /**
     * {@inheritDoc}
     */
    @Override
    public SearchPage search(String query, int page) throws RemoteException {
        String[] terms = normalize(query);
        if (terms.length == 0) return new SearchPage(new ArrayList<SearchResult>(), 0, PAGE_SIZE, 0);
        if (page < 0) page = 0;
        String key = String.join(" ", terms);

        if (page == 0) { // só conta a pesquisa original, não a navegação entre páginas
            queryCounts.merge(key, 1, Integer::sum);
            scheduleNotify();
        }

        List<SearchResult> all = null;
        CacheEntry ce = cache.get(key);
        if (ce != null && ce.expires > System.currentTimeMillis()) all = ce.results;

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

    // ------------------------------------------------------------------ failover

    /**
     * Executa uma operação remota num Storage Barrel com balanceamento round-robin e tolerância a falhas.
     * Se um Barrel falhar com {@link RemoteException}, é removido da lista de Barrels ativos e o pedido
     * é automaticamente reenviado para outro Barrel disponível sem falhar para o cliente.
     *
     * @param <T> Tipo do resultado retornado pela chamada
     * @param call Função com a operação a executar no Barrel selecionado
     * @param measure Se true, mede o tempo de resposta e acumula nas métricas de desempenho do Barrel
     * @return Resultado devolvido pelo Barrel
     * @throws RemoteException se nenhum Barrel estiver disponível ou todos falharem após tentativas de reconexão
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
                        System.err.println("Aviso: " + name + " falhou (" + e.getClass().getSimpleName()
                                + "). A tentar outro Barrel...");
                        barrels.remove(name);
                        sizes.remove(name);
                        scheduleNotify();
                    }
                }
            }
            refreshBarrels(); // todos falharam: pode haver Barrels novos/reiniciados
        }
        throw new RemoteException("Nenhum Storage Barrel disponível");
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
     * Sincroniza a lista de Barrels com o RMI Registry.
     * Remove entradas que já não se encontram registadas e valida novas instâncias através de {@link BarrelService#ping()}.
     */
    private synchronized void refreshBarrels() {
        try {
            Set<String> bound = new HashSet<>();
            for (String n : registry.list())
                if (n.startsWith(StorageBarrelServer.NAME_PREFIX)) bound.add(n);
            barrels.keySet().retainAll(bound);
            sizes.keySet().retainAll(bound);
            for (String n : bound) {
                if (barrels.containsKey(n)) continue;
                try {
                    BarrelService b = (BarrelService) registry.lookup(n);
                    if (b.ping()) {
                        barrels.put(n, b);
                        System.out.println("Barrel ativo: " + n);
                    }
                } catch (RemoteException | NotBoundException e) {
                    // entrada antiga/morta no registry: ignorar
                }
            }
        } catch (RemoteException e) {
            System.err.println("Erro ao ler o registry: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ indexação / fila de URLs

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
     */
    @Override
    public void enqueue(String url) throws RemoteException {
        if (url != null && queued.add(url)) urlQueue.add(url); // sem duplicados pendentes
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void enqueueAll(List<String> urls) throws RemoteException {
        for (String u : urls) enqueue(u);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String take() throws RemoteException {
        String u = urlQueue.poll();
        if (u != null) queued.remove(u);
        return u;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int size() throws RemoteException {
        return urlQueue.size();
    }

    // ------------------------------------------------------------------ estatísticas

    /**
     * {@inheritDoc}
     */
    @Override
    public SystemStats getStats() throws RemoteException {
        return computeStats();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void registerStatsListener(StatsListener l) throws RemoteException {
        listeners.add(l);
        l.onStatsChanged(computeStats()); // estado inicial
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void unregisterStatsListener(StatsListener l) throws RemoteException {
        listeners.remove(l);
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
     * Notifica todos os listeners registados via callback RMI caso o estado das estatísticas tenha mudado.
     * Remove automaticamente listeners inacessíveis cuja chamada resulte em RemoteException.
     */
    private synchronized void notifyIfChanged() {
        SystemStats s = computeStats();
        if (s.equals(lastStats)) return;
        lastStats = s;
        for (StatsListener l : listeners) {
            try {
                l.onStatsChanged(s);
            } catch (RemoteException e) {
                listeners.remove(l); // cliente desapareceu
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
            for (Map.Entry<String, BarrelService> e : new ArrayList<>(barrels.entrySet())) {
                try {
                    sizes.put(e.getKey(), e.getValue().getIndexSize());
                } catch (RemoteException ex) {
                    barrels.remove(e.getKey());
                    sizes.remove(e.getKey());
                }
            }
            notifyIfChanged();
        } catch (Throwable t) {
            System.err.println("Erro no monitor: " + t);
        }
    }

    // ------------------------------------------------------------------ main

    /**
     * Ponto de entrada para o servidor Gateway.
     * Localiza ou cria o RMI Registry na porta indicada e regista a instância de {@link GatewayServer}.
     *
     * @param args Argumentos da linha de comandos: [portoRegistry] (predefinição: 1099)
     */
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 1099;
        try {
            try {
                registryRef = LocateRegistry.createRegistry(port);
            } catch (ExportException e) {
                registryRef = LocateRegistry.getRegistry(port); // já existia
            }
            GatewayServer gw = new GatewayServer(registryRef);
            registryRef.rebind(GATEWAY_NAME, gw);
            System.out.println("Gateway pronta no porto " + port + " (nome: " + GATEWAY_NAME + ").");
        } catch (Exception e) {
            System.err.println("Erro ao iniciar a Gateway: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
