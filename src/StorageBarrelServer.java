import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

/**
 * Componente RMI de um Storage Barrel: expõe o índice à Gateway.
 * Uso: java StorageBarrelServer [id] [portoRegistry]
 * A receção de atualizações dos Downloaders (reliable multicast) é feita noutra classe,
 * que deve obter o índice via {@link #getIndex()} e chamar {@code addPage(...)}.
 */
public class StorageBarrelServer extends UnicastRemoteObject implements BarrelService {
    public static final String NAME_PREFIX = "BarrelService_";

    private final String barrelId;
    private final BarrelIndex index = new BarrelIndex();

    protected StorageBarrelServer(String barrelId) throws RemoteException {
        super();
        this.barrelId = barrelId;
    }

    public BarrelIndex getIndex() { return index; }

    @Override
    public List<SearchResult> search(String[] terms) throws RemoteException {
        return index.search(terms);
    }

    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return index.incomingLinks(url);
    }

    @Override
    public int getIndexSize() throws RemoteException {
        return index.size();
    }

    @Override
    public String getBarrelStats() throws RemoteException {
        return "Barrel " + barrelId + " ativo, " + index.size() + " páginas indexadas.";
    }

    @Override
    public boolean ping() throws RemoteException {
        return true;
    }

    public static void main(String[] args) {
        try {
            String barrelId = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;

            StorageBarrelServer server = new StorageBarrelServer(barrelId);
            Registry registry = LocateRegistry.getRegistry(port);
            registry.rebind(NAME_PREFIX + barrelId, server);

            System.out.println("Storage Barrel " + barrelId + " pronto e registado.");
        } catch (Exception e) {
            System.err.println("Erro no Storage Barrel: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
