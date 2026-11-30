package pt.uc.sd.googol.downloader;

import pt.uc.sd.googol.barrel.Barrel;
import pt.uc.sd.googol.barrel.BarrelServer;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Emissor do reliable multicast sobre RMI: entrega cada página a TODAS as réplicas
 * (Barrels) e garante que nenhuma fica para trás, mesmo que uma esteja em baixo.
 *
 * <h2>Algoritmo</h2>
 * <ol>
 *   <li><b>Envio</b>: para cada réplica, o emissor chama {@link Barrel#deliver(PageData)}.
 *       Se a chamada RMI volta sem exceção, esse retorno é o ACK da réplica.</li>
 *   <li><b>Omissão</b>: se a chamada falha (RemoteException ou réplica não registada),
 *       a página fica numa fila de pendentes dessa réplica.</li>
 *   <li><b>Retransmissão</b>: uma thread tenta de dois em dois segundos entregar os
 *       pendentes de cada réplica, até haver ACK. Ao reiniciar, a réplica volta a ser
 *       encontrada no Registry e recebe o que lhe faltava.</li>
 *   <li><b>Duplicados</b>: não precisam de tratamento especial, porque
 *       {@link BarrelIndex#addPage} é idempotente (o mesmo URL volta a substituir a versão anterior).</li>
 *   <li><b>Ordem</b>: a fila de pendentes guarda só a versão mais recente de cada URL,
 *       por isso uma versão antiga nunca é reenviada por cima de uma nova.</li>
 * </ol>
 * Os IDs passados no arranque são mantidos como destinos esperados, e os recetores
 * registados posteriormente no Registry são descobertos
 * automaticamente no envio seguinte e durante a tarefa de retransmissão.
 * Limitação: os pendentes vivem em memória; se o Downloader terminar com pendentes por
 * entregar, a réplica em falta só os recupera através do {@link Barrel#snapshot()} da outra.
 */
public class ReliableMulticast implements AutoCloseable {
    /** Período por omissão entre tentativas de retransmissão (ms). */
    private static final long RETRY_PERIOD_MS = 2000;

    private final String host;
    private final int port;
    private final Set<String> replicaIds = ConcurrentHashMap.newKeySet();
    private final Map<String, Barrel> stubs = new ConcurrentHashMap<>();
    private final Map<String, Map<String, PageData>> pending = new ConcurrentHashMap<>(); // réplica -> URL -> página
    private final ScheduledExecutorService retrier = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "multicast-retry");
        t.setDaemon(true);
        return t;
    });

    /**
     * Cria o emissor e arranca a thread de retransmissão com o período por omissão (2 s).
     *
     * @param host       máquina onde está o RMI Registry
     * @param port       porto do RMI Registry
     * @param replicaIds identificadores esperados (ex.: "1", "2"), que correspondem
     *                   aos nomes {@code BarrelReceiver_<id>} no Registry; outros
     *                   recetores registados são descobertos automaticamente
     */
    public ReliableMulticast(String host, int port, List<String> replicaIds) {
        this(host, port, replicaIds, RETRY_PERIOD_MS);
    }

    /**
     * Cria o emissor com um período de retransmissão configurável.
     * <p>
     * A sobrecarga com período explícito existe para testes automatizados, que podem
     * assim validar a retransmissão sem esperar os 2 segundos do valor de produção.
     * </p>
     *
     * @param host          máquina onde está o RMI Registry
     * @param port          porto do RMI Registry
     * @param replicaIds    identificadores iniciais das réplicas; novas réplicas
     *                      registadas no Registry são descobertas automaticamente
     * @param retryPeriodMs período entre tentativas de retransmissão, em milissegundos
     */
    public ReliableMulticast(String host, int port, List<String> replicaIds, long retryPeriodMs) {
        this.host = host;
        this.port = port;
        this.replicaIds.addAll(replicaIds);
        for (String id : replicaIds) pending.put(id, new ConcurrentHashMap<>());
        long period = Math.max(1, retryPeriodMs);
        retrier.scheduleWithFixedDelay(this::retryPending, period, period, TimeUnit.MILLISECONDS);
    }

    /**
     * Pára a thread de retransmissão. As entregas já efetuadas mantêm-se; os pendentes
     * que restarem deixam de ser retentados. Útil em testes para não deixar threads ativas.
     */
    @Override
    public void close() {
        retrier.shutdownNow();
    }

    /**
     * Envia uma página a todas as réplicas. Não bloqueia à espera de réplicas em baixo:
     * as que falharem ficam com a página pendente e são retentadas em segundo plano.
     *
     * @param page página a difundir
     */
    public void send(PageData page) {
        refreshReplicas();
        for (String id : new ArrayList<>(replicaIds)) {
            if (tryDeliver(id, page)) {
                pending.get(id).remove(page.url()); // já entregue: descarta versão antiga pendente
            } else {
                pending.get(id).put(page.url(), page);
                System.err.println("[multicast] Barrel " + id + " indisponível; pendente: " + page.url());
            }
        }
    }

    /**
     * Devolve o número total de páginas ainda por entregar (somando todas as réplicas).
     *
     * @return número de entregas pendentes
     */
    public int pendingCount() {
        int n = 0;
        for (Map<String, PageData> m : pending.values()) n += m.size();
        return n;
    }

    /** Tenta entregar uma página a uma réplica; devolve true se houve ACK. */
    private boolean tryDeliver(String id, PageData page) {
        try {
            receiver(id).deliver(page);
            return true;
        } catch (RemoteException | NotBoundException e) {
            stubs.remove(id); // força nova procura no Registry (a réplica pode ter reiniciado)
            return false;
        }
    }

    /** Devolve o stub da réplica, procurando-o no Registry se ainda não o temos. */
    private Barrel receiver(String id) throws RemoteException, NotBoundException {
        Barrel r = stubs.get(id);
        if (r == null) {
            Registry registry = LocateRegistry.getRegistry(host, port);
            r = (Barrel) registry.lookup(BarrelServer.NAME_PREFIX + id);
            stubs.put(id, r);
        }
        return r;
    }

    /**
     * Descobre recetores que foram registados no Registry depois do arranque do Downloader.
     * Os IDs inicialmente configurados continuam a ser tentados mesmo quando ainda não
     * estão registados, para preservar a retransmissão de páginas pendentes.
     */
    private void refreshReplicas() {
        try {
            Registry registry = LocateRegistry.getRegistry(host, port);
            for (String name : registry.list()) {
                if (name == null || !name.startsWith(BarrelServer.NAME_PREFIX)) continue;
                String id = name.substring(BarrelServer.NAME_PREFIX.length());
                if (id.isBlank()) continue;
                replicaIds.add(id);
                pending.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>());
            }
        } catch (RemoteException e) {
            System.err.println("[multicast] não foi possível atualizar a lista de Barrels: "
                    + e.getMessage());
        }
    }

    /** Tarefa periódica: retransmite os pendentes de cada réplica até haver ACK. */
    private void retryPending() {
        try {
            refreshReplicas();
            for (String id : new ArrayList<>(replicaIds)) {
                Map<String, PageData> queue = pending.get(id);
                if (queue == null) continue;
                for (PageData p : new ArrayList<>(queue.values())) {
                    if (tryDeliver(id, p)) queue.remove(p.url(), p);
                    else break; // réplica ainda em baixo: tenta no próximo ciclo
                }
            }
        } catch (Throwable t) {
            System.err.println("[multicast] erro na retransmissão: " + t); // mantém o agendador vivo
        }
    }
}
