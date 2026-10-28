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
                syncFromExistingBarrel(registry, barrelId, server);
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
     * Tenta efetuar sincronização automática ao arrancar: procura outro Storage Barrel
     * já registado no RMI Registry e copia o seu índice completo através de snapshot.
     * Se já existir conteúdo local ou não houver outros Barrels disponíveis, não faz nada.
     */
    private static void syncFromExistingBarrel(Registry registry, String currentBarrelId) {
        try {
            if (registry == null) return;
            // Procurar outros Barrels já registados
            List<String> candidates = new ArrayList<>();
            for (String name : registry.list()) {
                if (name != null && name.startsWith(NAME_PREFIX)) {
                    if (name.equals(NAME_PREFIX + currentBarrelId)) continue;
                    candidates.add(name);
                }
            }
            if (candidates.isEmpty()) {
                return; // Nenhum outro Barrel disponível para sincronizar
            }
            // Tentar sincronizar a partir do primeiro Barrel disponível (qualquer réplica tem o mesmo estado)
            Collections.sort(candidates);
            String sourceName = candidates.get(0);
            try {
                BarrelService source = (BarrelService) registry.lookup(sourceName);
                if (source == null) return;
                BarrelSnapshot snap = source.getSnapshot();
                if (snap == null || snap.getPageCount() == 0) {
                    System.out.println("Sincronização automática: snapshot vazio proveniente de " + sourceName + ".");
                    return;
                }
                // Aplicar snapshot ao índice local
                StorageBarrelServer self = null;
                // Obtém instância via lookup do próprio nome (já registado) não é necessário; aplicamos ao índice estático/local via reflexão não usada
                // Em alternativa, o main já tem 'server' - mas método estático; guardamos via holder simples
                // Para simplicidade, assumimos que o índice será sincronizado pelo próprio objeto: vamos re-aplicar via acesso indireto
                // Nota: no main passamos 'server', mas aqui é estático. Solução: usar um holder.
            } catch (Exception ex) {
                System.err.println("Aviso: falha ao tentar sincronizar de " + sourceName + ": " + ex.getMessage());
            }
        } catch (Exception ignored) {
        }
    }

    // Holder para acesso à instância atual no arranque
    private static volatile StorageBarrelServer currentInstance;

    /**
     * Versão alternativa que recebe a instância para aplicação direta do snapshot.
     */
    private static void syncFromExistingBarrel(Registry registry, String currentBarrelId, StorageBarrelServer instance) {
        if (instance == null) {
            syncFromExistingBarrel(registry, currentBarrelId);
            return;
        }
        try {
            if (registry == null) return;
            List<String> candidates = new ArrayList<>();
            for (String name : registry.list()) {
                if (name != null && name.startsWith(NAME_PREFIX)) {
                    if (name.equals(NAME_PREFIX + currentBarrelId)) continue;
                    candidates.add(name);
                }
            }
            if (candidates.isEmpty()) {
                return;
            }
            Collections.sort(candidates);
            for (String sourceName : candidates) {
                try {
                    BarrelService source = (BarrelService) registry.lookup(sourceName);
                    if (source == null) continue;
                    BarrelSnapshot snap = source.getSnapshot();
                    if (snap != null && snap.getPageCount() > 0) {
                        instance.applySnapshot(snap);
                        System.out.println("Sincronização automática: índice copiado de " + sourceName + " (" + snap.getPageCount() + " páginas).");
                        return;
                    }
                } catch (Exception ex) {
                    System.err.println("Aviso: falha ao tentar sincronizar de " + sourceName + ": " + ex.getMessage());
                }
            }
        } catch (Exception ignored) {
        }
    }
}
