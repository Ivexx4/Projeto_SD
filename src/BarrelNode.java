import java.net.InetAddress;
import java.net.NetworkInterface;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

/**
 * Ponto de arranque de um Barrel completo: junta o {@link StorageBarrelServer}
 * (pesquisa, usado pela Gateway) ao {@link BarrelReceiverServer} (receção de páginas,
 * usado pelos Downloaders), partilhando o mesmo índice.
 * <p>
 * Uso: {@code java BarrelNode [id] [portoRegistry] [hostRegistry]}
 * </p>
 * <p>
 * O {@code hostRegistry} é opcional (por omissão {@code localhost}). Se o Barrel
 * correr noutra máquina, regista-se através da Gateway (o Registry RMI padrão não
 * permite rebind remoto) e requer {@code barrel.registration.token} configurado
 * igualmente nos dois computadores.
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
            boolean localRegistry = isLocalHost(host);
            String token = GoogolConfig.get("barrel.registration.token", "");
            GatewayService gateway = null;
            if (localRegistry) {
                registry.rebind(RECEIVER_PREFIX + id, receiver);
                registry.rebind(StorageBarrelServer.NAME_PREFIX + id, barrel);
            } else {
                gateway = (GatewayService) registry.lookup(GatewayServer.GATEWAY_NAME);
                gateway.registerBarrel(id, barrel, receiver, token);
            }

            GatewayService remoteGateway = gateway;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    if (remoteGateway == null) {
                        registry.unbind(RECEIVER_PREFIX + id);
                        registry.unbind(StorageBarrelServer.NAME_PREFIX + id);
                    } else {
                        remoteGateway.unregisterBarrel(id, token);
                    }
                } catch (Exception e) {
                    System.err.println("Aviso ao desregistar o Barrel " + id + ": " + e.getMessage());
                } finally {
                    try {
                        UnicastRemoteObject.unexportObject(receiver, true);
                        UnicastRemoteObject.unexportObject(barrel, true);
                    } catch (Exception e) {
                        System.err.println("Aviso ao fechar o Barrel " + id + ": " + e.getMessage());
                    }
                }
            }, "barrel-node-shutdown-" + id));

            // Um Barrel que arranca vazio recupera o estado de outra réplica (se existir).
            if (barrel.syncFromExistingBarrel(registry)) {
                System.out.println("Barrel " + id + " sincronizado com uma réplica existente.");
            } else {
                System.out.println("Barrel " + id + " arrancou sem réplica de origem (índice vazio).");
            }

            System.out.println("Barrel " + id + " pronto (pesquisa + recetor), ligado ao Registry "
                    + host + ":" + port + ".");
        } catch (Exception e) {
            System.err.println("Erro ao iniciar o Barrel: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static boolean isLocalHost(String host) throws Exception {
        InetAddress address = InetAddress.getByName(host);
        return address.isAnyLocalAddress() || address.isLoopbackAddress()
                || NetworkInterface.getByInetAddress(address) != null;
    }
}
