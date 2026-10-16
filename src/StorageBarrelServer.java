import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

/**
 * Componente servidor RMI de um Storage Barrel: expõe o índice à Gateway.
 * Implementa a interface {@link BarrelService} permitindo pesquisas, contagem de páginas
 * e verificação de disponibilidade através de pings periódicos.
 * <p>
 * Uso: {@code java StorageBarrelServer [id] [portoRegistry]}
 * <p>
 * A receção de atualizações dos Downloaders (reliable multicast) é feita noutra classe,
 * que deve obter o índice via {@link #getIndex()} e chamar {@code addPage(...)}.
 */
public class StorageBarrelServer extends UnicastRemoteObject implements BarrelService {
    /** Prefixo do nome registado no RMI Registry para cada Storage Barrel. */
    public static final String NAME_PREFIX = "BarrelService_";

    private final String barrelId;
    private final BarrelIndex index = new BarrelIndex();

    /**
     * Constrói e exporta um novo servidor Storage Barrel associado ao identificador indicado.
     *
     * @param barrelId Identificador único deste Barrel (ex: "1", "2")
     * @throws RemoteException se ocorrer um erro ao exportar o objeto remoto RMI
     */
    protected StorageBarrelServer(String barrelId) throws RemoteException {
        super();
        this.barrelId = barrelId;
    }

    /**
     * Devolve a estrutura de dados local do índice em memória.
     *
     * @return Instância de {@link BarrelIndex} deste Barrel
     */
    @SuppressWarnings("unused")
    public BarrelIndex getIndex() { return index; }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<SearchResult> search(String[] terms) throws RemoteException {
        return index.search(terms);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return index.incomingLinks(url);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int getIndexSize() throws RemoteException {
        return index.size();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getBarrelStats() throws RemoteException {
        return "Barrel " + barrelId + " ativo, " + index.size() + " páginas indexadas.";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean ping() throws RemoteException {
        return true;
    }

    /**
     * Ponto de entrada para arranque de um processo Storage Barrel.
     * Conecta-se ao RMI Registry no porto especificado e regista o serviço com o prefixo apropriado.
     *
     * @param args Argumentos da linha de comandos: [id] [portoRegistry]
     */
    @SuppressWarnings("CallToPrintStackTrace")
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
