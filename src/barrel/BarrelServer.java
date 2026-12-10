package pt.uc.sd.googol.barrel;

import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.config.GoogolConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.rmi.NotBoundException;
import java.rmi.registry.LocateRegistry;
import java.rmi.AccessException;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.BarrelSnapshot;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Enumeration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Barrel consolidado: junta a funcionalidade de pesquisa e receção num único serviço.
 * Substitui StorageBarrelServer, BarrelReceiverServer e BarrelNode.
 * <p>
 * Suporta registo local (bind direto no Registry) ou registo remoto via Gateway
 * quando o Registry está noutra máquina (RMI recusa bind remoto).
 * <p>
 * Persistência: carrega estado do ficheiro data/barrel_<id>.dat ao arrancar,
 * grava periodicamente (configurável via barrel.persist.interval.ms) e no shutdown.
 * </p>
 */
public class BarrelServer extends UnicastRemoteObject implements Barrel {
    public static final String NAME_PREFIX = "Barrel_";

    private final String barrelId;
    private final BarrelIndex index = new BarrelIndex();
    private Path dataFile;
    private ScheduledExecutorService persistScheduler;

    public BarrelServer(String barrelId) throws RemoteException {
        super();
        this.barrelId = barrelId;
    }

    /**
     * Inicia os serviços do Barrel: carrega persistência e ativa gravação periódica.
     */
    public void start() {
        // --- Persistência: configurar ficheiro de dados ---
        String dataDirStr = GoogolConfig.get("barrel.data.dir", "data");
        Path dataDir = Paths.get(dataDirStr);
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            System.err.println("Aviso: não foi possível criar diretório de dados " + dataDir + ": " + e.getMessage());
        }
        this.dataFile = dataDir.resolve("barrel_" + barrelId + ".dat");

        // Carregar snapshot ao arrancar
        if (index.loadSnapshot(dataFile)) {
            System.out.println("Barrel " + barrelId + " carregou estado persistido (" + index.size() + " páginas).");
        } else {
            System.out.println("Barrel " + barrelId + " sem estado persistido; inicia vazio.");
        }

        // Iniciar scheduler de persistência periódica
        long intervalMs = GoogolConfig.getLong("barrel.persist.interval.ms", 30000);
        if (intervalMs > 0) {
            persistScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "BarrelPersist-" + barrelId);
                t.setDaemon(true);
                return t;
            });
            persistScheduler.scheduleAtFixedRate(() -> {
                if (index.saveSnapshotIfChanged(dataFile)) {
                    System.out.println("Snapshot periódico gravado: " + index.size() + " páginas.");
                }
            }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
            System.out.println("Persistência periódica ativada a cada " + intervalMs + " ms.");
        }
    }

    /**
     * Para os serviços do Barrel: grava snapshot final (só se alterado) e desliga scheduler.
     */
    public void stop() {
        // Gravar snapshot final apenas se houver alterações
        if (dataFile != null) {
            try {
                if (index.saveSnapshotIfChanged(dataFile)) {
                    System.out.println("Snapshot final gravado (" + index.size() + " páginas).");
                } else {
                    System.out.println("Snapshot final não necessário (índice inalterado).");
                }
            } catch (Exception e) {
                System.err.println("Erro ao gravar snapshot final: " + e.getMessage());
            }
        }

        if (persistScheduler != null) {
            persistScheduler.shutdown();
            try {
                persistScheduler.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
        }
    }

    // --- Barrel Implementation ---
    @Override
    public List<SearchResult> search(String[] terms) throws RemoteException { return index.search(terms); }
    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException { return index.incomingLinks(url); }
    @Override
    public int getIndexSize() throws RemoteException { return index.size(); }
    @Override
    public String getBarrelStats() throws RemoteException { return "Barrel " + barrelId + " ativo, " + index.size() + " páginas."; }
    @Override
    public boolean ping() throws RemoteException { return true; }
    @Override
    public BarrelSnapshot getSnapshot() throws RemoteException { return BarrelSnapshot.fromIndex(index); }
    @Override
    public void applySnapshot(BarrelSnapshot snapshot) throws RemoteException {
        if (snapshot == null) return;
        index.importSnapshot(snapshot);
        System.out.println("Snapshot importado: " + snapshot.getPageCount() + " páginas.");
    }
    @Override
    public void deliver(PageData page) throws RemoteException {
        if (page == null) return;
        getIndex().addPage(page.url(), page.title(), page.citation(), page.words(), page.links());
    }
    @Override
    public List<PageData> snapshot() throws RemoteException {
        return index.getAllPages();
    }

    public BarrelIndex getIndex() { return index; }

    public String getBarrelId() { return barrelId; }

    /**
     * Sincronização automática ao arrancar: importa páginas das réplicas vivas e
     * envia-lhes as páginas locais que ainda não possuem.
     *
     * @param registry Registry RMI onde procurar réplicas
     * @return true se contactou pelo menos uma réplica, false caso contrário
     */
    public boolean syncWithExistingBarrels(Registry registry) {
        if (registry == null) return false;

        Map<String, Barrel> peers = new LinkedHashMap<>();
        Map<String, Set<String>> peerPageUrls = new LinkedHashMap<>();
        try {
            for (String name : registry.list()) {
                if (name != null && name.startsWith(NAME_PREFIX) && !name.equals(NAME_PREFIX + barrelId)) {
                    try {
                        Barrel source = (Barrel) registry.lookup(name);
                        BarrelSnapshot snap = source.getSnapshot();
                        if (snap == null) {
                            System.err.println("Aviso: snapshot nulo recebido de " + name + ".");
                            continue;
                        }

                        peers.put(name, source);
                        Map<String, String[]> pages = snap.getPages();
                        peerPageUrls.put(name, pages == null ? Collections.emptySet() : new HashSet<>(pages.keySet()));
                        int sizeBeforeMerge = index.size();
                        if (snap.getPageCount() > 0) {
                            index.mergeSnapshot(snap);
                        }
                        int imported = index.size() - sizeBeforeMerge;
                        System.out.println("Barrel " + barrelId + " importou " + imported
                                + " páginas de " + name + ".");
                    } catch (RemoteException | NotBoundException e) {
                        System.err.println("Aviso: não foi possível sincronizar com " + name + ": " + e.getMessage());
                    }
                }
            }
        } catch (RemoteException e) {
            System.err.println("Erro na sincronização: " + e.getMessage());
            return false;
        }

        List<PageData> localPages = index.getAllPages();
        for (Map.Entry<String, Barrel> peer : peers.entrySet()) {
            Set<String> knownUrls = peerPageUrls.get(peer.getKey());
            int exported = 0;
            try {
                for (PageData page : localPages) {
                    if (!knownUrls.contains(page.url())) {
                        peer.getValue().deliver(page);
                        exported++;
                    }
                }
                System.out.println("Barrel " + barrelId + " exportou " + exported
                        + " páginas para " + peer.getKey() + ".");
            } catch (RemoteException e) {
                System.err.println("Aviso: falha ao exportar páginas para " + peer.getKey()
                        + " após " + exported + " entregas: " + e.getMessage());
            }
        }
        return !peers.isEmpty();
    }

    /**
     * Verifica se o host indicado corresponde à máquina local.
     * Aceita "localhost", "127.0.0.1", "::1" e qualquer endereço IP da máquina.
     */
    private static boolean isLocalHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase();
        if ("localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h)) return true;
        try {
            InetAddress addr = InetAddress.getByName(host);
            return addr.isAnyLocalAddress() || addr.isLoopbackAddress() || isLocalAddress(addr);
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * Verifica se um InetAddress pertence a uma interface de rede local.
     */
    private static boolean isLocalAddress(InetAddress target) {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    if (addrs.nextElement().equals(target)) return true;
                }
            }
        } catch (SocketException ignored) {}
        return false;
    }

    public static void main(String[] args) {
        try {
            String id = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
            String host = args.length > 2 ? args[2] : "localhost";

            BarrelServer server = new BarrelServer(id);
            Registry registry = LocateRegistry.getRegistry(host, port);

            boolean isLocal = isLocalHost(host);
            String token = GoogolConfig.get("barrel.registration.token", "");

            // Iniciar persistência e carregar estado
            server.start();

            // Sincronização bidirecional antes do registo
            if (server.syncWithExistingBarrels(registry)) {
                System.out.println("Barrel " + id + " sincronizado nos dois sentidos.");
            } else {
                System.out.println("Barrel " + id + " não encontrou par para sincronização ou já está atualizado.");
            }

            if (isLocal) {
                // Registo local: bind direto no Registry
                registry.rebind(NAME_PREFIX + id, server);
                System.out.println("Barrel " + id + " registado localmente no Registry.");
            } else {
                // Registo remoto: via Gateway.registerBarrel
                if (token.isEmpty()) {
                    System.err.println("Erro: barrel.registration.token não configurado em googol.properties (necessário para registo remoto).");
                    System.exit(1);
                }
                try {
                    GatewayService gateway = (GatewayService) registry.lookup(GatewayServer.GATEWAY_NAME);
                    gateway.registerBarrel(id, server, token);
                    System.out.println("Barrel " + id + " registado remotamente via Gateway.");
                } catch (AccessException e) {
                    System.err.println("Erro de acesso no registo remoto: " + e.getMessage());
                    System.err.println("Verifique se o token está correto e se o id '" + id + "' está listado em barrel.replicas.");
                    System.exit(1);
                } catch (Exception e) {
                    System.err.println("Erro ao registar Barrel remotamente via Gateway: " + e.getMessage());
                    e.printStackTrace();
                    System.exit(1);
                }
            }

            // Shutdown hook: faz o inverso do registo E grava snapshot final via server.stop()
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    server.stop();

                    if (isLocal) {
                        registry.unbind(NAME_PREFIX + id);
                        System.out.println("Barrel " + id + " desregistado localmente do Registry.");
                    } else {
                        if (!token.isEmpty()) {
                            try {
                                GatewayService gateway = (GatewayService) registry.lookup(GatewayServer.GATEWAY_NAME);
                                gateway.unregisterBarrel(id, token);
                                System.out.println("Barrel " + id + " desregistado remotamente via Gateway.");
                            } catch (Exception e) {
                                System.err.println("Aviso: erro ao desregistar Barrel remotamente: " + e.getMessage());
                            }
                        }
                    }
                    UnicastRemoteObject.unexportObject(server, true);
                } catch (Exception e) {
                    System.err.println("Aviso: erro no shutdown hook do Barrel " + id + ": " + e.getMessage());
                }
            }));

            System.out.println("Barrel " + id + " pronto.");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}