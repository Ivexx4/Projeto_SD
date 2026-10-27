import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

/**
 * Componente servidor RMI de um Storage Barrel: expõe o índice à Gateway.
 * Implementa a interface {@link BarrelService} permitindo pesquisas, contagem de páginas,
 * consulta de ligações e verificação de disponibilidade através de pings periódicos.
 * <p>
 * Apresenta shutdown hook para desregistar o nome no RMI Registry e efetuar {@code unexportObject}
 * graciosamente aquando do encerramento do processo.
 * </p>
 * <p>
 * Uso: {@code java StorageBarrelServer [id] [portoRegistry] [numPaginasSinteticasOpcional]}
 * </p>
 * <p>
 * A receção de atualizações dos Downloaders (reliable multicast) é feita noutra classe pelo Elemento 1,
 * que deve obter o índice via {@link #getIndex()} e chamar {@code addPage(...)}.
 * </p>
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
    public StorageBarrelServer(String barrelId) throws RemoteException {
        super();
        this.barrelId = barrelId;
    }

    /**
     * Devolve a estrutura de dados local do índice em memória.
     *
     * @return Instância de {@link BarrelIndex} deste Barrel
     */
    public BarrelIndex getIndex() {
        return index;
    }

    /**
     * Devolve o identificador deste Storage Barrel.
     *
     * @return String com o ID do Barrel
     */
    public String getBarrelId() {
        return barrelId;
    }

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
     * Conecta-se ao RMI Registry no porto especificado, regista o serviço com o prefixo apropriado
     * e instala shutdown hook de terminação limpa.
     *
     * @param args Argumentos da linha de comandos: [id] [portoRegistry] [numPaginasSinteticas]
     */
    @SuppressWarnings("CallToPrintStackTrace")
    public static void main(String[] args) {
        try {
            String barrelId = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;

            StorageBarrelServer server = new StorageBarrelServer(barrelId);
            Registry registry = LocateRegistry.getRegistry(port);
            String boundName = NAME_PREFIX + barrelId;
            registry.rebind(boundName, server);

            // Shutdown hook para desregistar limpo do registry e libertar porto RMI
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("A encerrar Storage Barrel " + barrelId + "...");
                try {
                    registry.unbind(boundName);
                } catch (Exception ignored) {}
                try {
                    UnicastRemoteObject.unexportObject(server, true);
                } catch (Exception ignored) {}
            }, "barrel-shutdown-" + barrelId));

            // Povoamento opcional para testes independentes (ex: java StorageBarrelServer 1 1099 25)
            if (args.length > 2) {
                try {
                    int mockCount = Integer.parseInt(args[2]);
                    server.getIndex().populateSampleData(mockCount, "pesquisa");
                    System.out.println("Índice inicializado com " + mockCount
                            + " páginas sintéticas de teste (termo comum: 'pesquisa').");
                } catch (NumberFormatException e) {
                    System.err.println("Aviso: argumento de páginas sintéticas inválido: " + args[2]);
                }
            }

            System.out.println("Storage Barrel " + barrelId + " pronto e registado no porto " + port + " (" + boundName + ").");
        } catch (Exception e) {
            System.err.println("Erro fatal no Storage Barrel: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
