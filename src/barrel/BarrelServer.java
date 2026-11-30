package pt.uc.sd.googol.barrel;

import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.rmi.NotBoundException;
import java.rmi.registry.LocateRegistry;
import pt.uc.sd.googol.downloader.PageData;
import pt.uc.sd.googol.barrel.SearchResult;
import pt.uc.sd.googol.barrel.BarrelSnapshot;

/**
 * Barrel consolidado: junta a funcionalidade de pesquisa e receção num único serviço.
 * Substitui StorageBarrelServer, BarrelReceiverServer e BarrelNode.
 */
public class BarrelServer extends UnicastRemoteObject implements Barrel {
    public static final String NAME_PREFIX = "Barrel_";

    private final String barrelId;
    private final BarrelIndex index = new BarrelIndex();

    public BarrelServer(String barrelId) throws RemoteException {
        super();
        this.barrelId = barrelId;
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
     * Sincronização automática ao arrancar (copiada de StorageBarrelServer).
     */
    public boolean syncFromExistingBarrel(Registry registry) {
        if (registry == null || index.size() > 0) return false;
        try {
            for (String name : registry.list()) {
                if (name != null && name.startsWith(NAME_PREFIX) && !name.equals(NAME_PREFIX + barrelId)) {
                    try {
                        Barrel source = (Barrel) registry.lookup(name);
                        BarrelSnapshot snap = source.getSnapshot();
                        if (snap != null && snap.getPageCount() > 0) {
                            applySnapshot(snap);
                            return true;
                        }
                    } catch (RemoteException | NotBoundException ignored) {}
                }
            }
        } catch (RemoteException e) {
            System.err.println("Erro na sincronização: " + e.getMessage());
        }
        return false;
    }

    public static void main(String[] args) {
        try {
            String id = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
            String host = args.length > 2 ? args[2] : "localhost";

            BarrelServer server = new BarrelServer(id);
            Registry registry = LocateRegistry.getRegistry(host, port);

            registry.rebind(NAME_PREFIX + id, server);

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    registry.unbind(NAME_PREFIX + id);
                    UnicastRemoteObject.unexportObject(server, true);
                } catch (Exception ignored) {}
            }));

            if (server.syncFromExistingBarrel(registry)) {
                System.out.println("Barrel " + id + " sincronizado.");
            }
            System.out.println("Barrel " + id + " pronto.");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
