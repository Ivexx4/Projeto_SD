import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Ponto de arranque de um Barrel completo: junta o {@link StorageBarrelServer}
 * (pesquisa, usado pela Gateway) ao {@link BarrelReceiverServer} (receção de páginas,
 * usado pelos Downloaders), partilhando o mesmo índice.
 * <p>
 * Uso: {@code java BarrelNode [id] [portoRegistry]}
 * <p>
 * Existe como classe separada para não ser preciso alterar o StorageBarrelServer.
 */
public class BarrelNode {
    /** Prefixo do nome do recetor no RMI Registry. */
    public static final String RECEIVER_PREFIX = "BarrelReceiver_";

    /**
     * Arranca o Barrel e regista no Registry o serviço de pesquisa e o recetor.
     *
     * @param args argumentos da linha de comandos: [id] [portoRegistry]
     */
    @SuppressWarnings("CallToPrintStackTrace")
    public static void main(String[] args) {
        try {
            String id = args.length > 0 ? args[0] : "1";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 1099;

            StorageBarrelServer barrel = new StorageBarrelServer(id);
            BarrelReceiverServer receiver = new BarrelReceiverServer(barrel.getIndex());

            Registry registry = LocateRegistry.getRegistry(port);
            registry.rebind(RECEIVER_PREFIX + id, receiver);                // primeiro o recetor
            registry.rebind(StorageBarrelServer.NAME_PREFIX + id, barrel);  // depois a Gateway já o pode usar

            System.out.println("Barrel " + id + " pronto (pesquisa + recetor).");
        } catch (Exception e) {
            System.err.println("Erro ao iniciar o Barrel: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
