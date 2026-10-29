import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Ponto de arranque de um Barrel completo: junta o {@link StorageBarrelServer}
 * (pesquisa, usado pela Gateway) ao {@link BarrelReceiverServer} (receção de páginas,
 * usado pelos Downloaders), partilhando o mesmo índice.
 * <p>
 * Uso: {@code java BarrelNode [id] [portoRegistry] [hostRegistry]}
 * </p>
 * <p>
 * O {@code hostRegistry} é opcional (por omissão {@code localhost}) e permite que o
 * Barrel corra numa máquina diferente da Gateway, registando-se no Registry remoto.
 * Nesse caso deve também definir-se {@code -Djava.rmi.server.hostname=<IP desta máquina>}
 * para que a Gateway e os Downloaders consigam contactar os objetos RMI exportados.
 * </p>
 * <p>
 * Existe como classe separada para não ser preciso alterar o StorageBarrelServer.
 * </p>
 */
public class BarrelNode {
    /** Prefixo do nome do recetor no RMI Registry. */
    public static final String RECEIVER_PREFIX = "BarrelReceiver_";

    /**
     * Arranca o Barrel e regista no Registry o serviço de pesquisa e o recetor.
     *
     * @param args argumentos da linha de comandos: [id] [portoRegistry] [hostRegistry]
     */
    @SuppressWarnings("CallToPrintStackTrace")
    public static void main(String[] args) {
        try {
            String id = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;
            String host = args.length > 2 ? args[2] : "localhost";

            StorageBarrelServer barrel = new StorageBarrelServer(id);
            BarrelReceiverServer receiver = new BarrelReceiverServer(barrel.getIndex());

            Registry registry = LocateRegistry.getRegistry(host, port);
            registry.rebind(RECEIVER_PREFIX + id, receiver);                // primeiro o recetor
            registry.rebind(StorageBarrelServer.NAME_PREFIX + id, barrel);  // depois a Gateway já o pode usar

            // Um Barrel que arranca vazio recupera o estado de outra réplica (se existir).
            if (barrel.syncFromExistingBarrel(registry)) {
                System.out.println("Barrel " + id + " sincronizado com uma réplica existente.");
            } else {
                System.out.println("Barrel " + id + " arrancou sem réplica de origem (índice vazio).");
            }

            System.out.println("Barrel " + id + " pronto (pesquisa + recetor) no Registry "
                    + host + ":" + port + ".");
        } catch (Exception e) {
            System.err.println("Erro ao iniciar o Barrel: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
