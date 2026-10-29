import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.Collections;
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
 * <p>
 * Se o Barrel arrancar com o índice vazio e já existir outra réplica registada, o método
 * {@link #syncFromExistingBarrel(Registry)} copia automaticamente o estado completo dessa
 * réplica (snapshot RMI), pelo que um Barrel reiniciado após uma avaria recupera o índice.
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
     * {@inheritDoc}
     */
    @Override
    public BarrelSnapshot getSnapshot() throws RemoteException {
        return BarrelSnapshot.fromIndex(index);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void applySnapshot(BarrelSnapshot snapshot) throws RemoteException {
        if (snapshot == null) return;
        index.importSnapshot(snapshot);
        System.out.println("Sincronização automática concluída: " + snapshot.getPageCount() + " páginas importadas.");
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

            // Sincronização automática ao iniciar um novo Barrel: copiar índice de um Barrel existente
            try {
                server.syncFromExistingBarrel(registry);
            } catch (Exception e) {
                System.err.println("Aviso: não foi possível efetuar sincronização automática: " + e.getMessage());
            }

            // Povoamento opcional para testes independentes (ex: java StorageBarrelServer 1 1099 25)
            if (args.length > 2) {
                try {
                    int mockCount = Integer.parseInt(args[2]);
                    if (server.getIndex().size() == 0) {
                        server.getIndex().populateSampleData(mockCount, "pesquisa");
                        System.out.println("Índice inicializado com " + mockCount
                                + " páginas sintéticas de teste (termo comum: 'pesquisa').");
                    } else {
                        System.out.println("Índice já sincronizado; ignorado povoamento com dados sintéticos.");
                    }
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

    /**
     * Sincroniza este Barrel, no arranque, com outra réplica já registada no RMI Registry.
     * <p>
     * O método consulta todos os nomes {@code BarrelService_*} exceto o do próprio Barrel,
     * pela ordem alfabética, e copia o snapshot do primeiro que tenha conteúdo. A cópia é
     * aplicada ao índice local através de {@link #applySnapshot(BarrelSnapshot)}.
     * </p>
     * <p>
     * A sincronização é ignorada se o índice local já tiver páginas (evita sobrescrever
     * dados locais) ou se não existir nenhuma outra réplica com conteúdo. Assim, um Barrel
     * que arranca vazio recupera automaticamente o estado após uma avaria, enquanto um
     * Barrel que já tem dados continua a arrancar sem alterações.
     * </p>
     *
     * @param registry Registry onde estão registadas as réplicas ({@code null} é ignorado)
     * @return {@code true} se um snapshot foi importado; {@code false} caso contrário
     */
    public boolean syncFromExistingBarrel(Registry registry) {
        if (registry == null) return false;
        int localPages = index.size();
        if (localPages > 0) {
            System.out.println("Sincronização automática ignorada: o Barrel " + barrelId
                    + " já tem " + localPages + " páginas indexadas.");
            return false;
        }
        try {
            List<String> candidates = new ArrayList<>();
            for (String name : registry.list()) {
                if (name != null && name.startsWith(NAME_PREFIX)
                        && !name.equals(NAME_PREFIX + barrelId)) {
                    candidates.add(name);
                }
            }
            Collections.sort(candidates);
            for (String sourceName : candidates) {
                try {
                    BarrelService source = (BarrelService) registry.lookup(sourceName);
                    if (source == null) continue;
                    BarrelSnapshot snap = source.getSnapshot();
                    if (snap != null && snap.getPageCount() > 0) {
                        applySnapshot(snap);
                        System.out.println("Sincronização automática: índice copiado de "
                                + sourceName + " (" + snap.getPageCount() + " páginas).");
                        return true;
                    }
                } catch (RemoteException | NotBoundException e) {
                    System.err.println("Aviso: falha ao tentar sincronizar de " + sourceName
                            + ": " + e.getMessage());
                }
            }
            System.out.println("Sincronização automática: nenhuma réplica com conteúdo disponível.");
        } catch (RemoteException e) {
            System.err.println("Aviso: não foi possível consultar o RMI Registry para sincronização: "
                    + e.getMessage());
        }
        return false;
    }
}
