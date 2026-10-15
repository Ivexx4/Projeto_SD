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
 * RPC/RMI Gateway: único ponto de entrada dos clientes. Não guarda índice.
 *
 * <ul>
 *   <li><b>Descoberta</b>: os Barrels são descobertos no RMI Registry (nomes "BarrelService_*") e validados com ping().</li>
 *   <li><b>Balanceamento</b>: round-robin sobre os Barrels ativos.</li>
 *   <li><b>Failover</b>: se um Barrel lançar RemoteException a meio de um pedido, é retirado da lista e o
 *       mesmo pedido é repetido noutro Barrel; o cliente não nota a falha.</li>
 *   <li><b>Cache</b>: resultados de pesquisas recentes (TTL de 30 s, LRU).</li>
 *   <li><b>Estatísticas</b>: top 10 pesquisas, Barrels ativos com tamanho do índice, tempo médio por Barrel
 *       (décimas de segundo). Enviadas por callback ({@link StatsListener}) apenas quando mudam.</li>
 *   <li><b>Fila de URLs</b>: incorporada aqui ({@link UrlQueueService}); indexUrl() não se perde se um Barrel falhar.</li>
 * </ul>
 * Uso: java GatewayServer [portoRegistry]
 */
public class GatewayServer extends UnicastRemoteObject implements GatewayService, UrlQueueService {
    public static final String GATEWAY_NAME = "GatewayService";
    private static final int PAGE_SIZE = 10;
    private static final long CACHE_TTL_MS = 30_000;
    private static final int CACHE_MAX = 200;

    private interface BarrelCall<T> { T call(BarrelService b) throws RemoteException; }

    private static final class CacheEntry {
        final List<SearchResult> results;
        final long expires;
        CacheEntry(List<SearchResult> r, long e) { results = r; expires = e; }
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

    protected GatewayServer(Registry registry) throws RemoteException {
        super();
        this.registry = registry;
        executor.scheduleWithFixedDelay(this::monitor, 0, 2, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ pesquisa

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

    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return withFailover(b -> b.getIncomingLinks(url), false);
    }

    private static String[] normalize(String query) {
        if (query == null) return new String[0];
        String q = query.trim().toLowerCase();
        return q.isEmpty() ? new String[0] : q.split("\\s+");
    }

    // ------------------------------------------------------------------ failover

    /** Executa a chamada num Barrel (round-robin); em caso de RemoteException passa ao seguinte. */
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

    private void recordTime(String barrel, long ms) {
        long[] t = timing.computeIfAbsent(barrel, k -> new long[2]);
        synchronized (t) { t[0]++; t[1] += ms; }
        scheduleNotify();
    }

    /** Sincroniza a lista de Barrels com o registry (remove desaparecidos, valida novos com ping). */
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

    @Override
    public boolean indexUrl(String url) throws RemoteException {
        if (!validUrl(url)) return false;
        enqueue(url.trim());
        return true;
    }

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

    @Override
    public void enqueue(String url) throws RemoteException {
        if (url != null && queued.add(url)) urlQueue.add(url); // sem duplicados pendentes
    }

    @Override
    public void enqueueAll(List<String> urls) throws RemoteException {
        for (String u : urls) enqueue(u);
    }

    @Override
    public String take() throws RemoteException {
        String u = urlQueue.poll();
        if (u != null) queued.remove(u);
        return u;
    }

    @Override
    public int size() throws RemoteException {
        return urlQueue.size();
    }

    // ------------------------------------------------------------------ estatísticas

    @Override
    public SystemStats getStats() throws RemoteException {
        return computeStats();
    }

    @Override
    public void registerStatsListener(StatsListener l) throws RemoteException {
        listeners.add(l);
        l.onStatsChanged(computeStats()); // estado inicial
    }

    @Override
    public void unregisterStatsListener(StatsListener l) throws RemoteException {
        listeners.remove(l);
    }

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

    private void scheduleNotify() {
        executor.execute(this::notifyIfChanged);
    }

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

    /** Tarefa periódica: descobre Barrels, atualiza tamanhos de índice e notifica se algo mudou. */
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
