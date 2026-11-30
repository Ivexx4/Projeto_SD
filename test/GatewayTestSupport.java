import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Infraestrutura comum aos testes automatizados da Gateway (Elemento 2).
 * <p>
 * Cada teste corre com um RMI Registry próprio num porto livre e com um ficheiro de
 * persistência da fila temporário, pelo que os testes são independentes entre si e
 * não interferem com uma instância real do Googol nem com a porta 1099.
 * </p>
 * <p>
 * Os objetos remotos criados são automaticamente desexportados e os ficheiros
 * temporários apagados no fim de cada teste.
 * </p>
 */
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.barrel.BarrelServer;

abstract class GatewayTestSupport {

    /** Porto do RMI Registry isolado deste teste. */
    protected int registryPort;

    /** Registry local criado para o teste. */
    protected Registry registry;

    /** Vista remota do mesmo Registry, equivalente à usada pela Gateway real. */
    protected Registry remote;

    /** Ficheiro temporário de persistência da fila de URLs. */
    protected File queueFile;

    /** Gateway em teste (pode ser substituída nos testes de reinício). */
    protected GatewayServer gateway;

    private final List<BarrelServer> barrels = new ArrayList<>();
    private final List<Remote> extraRemoteObjects = new ArrayList<>();

    /**
     * Cria um RMI Registry isolado e um ficheiro de fila temporário.
     *
     * @throws IOException se não for possível obter um porto livre ou criar o ficheiro
     */
    @BeforeEach
    void startIsolatedRegistry() throws IOException {
        registryPort = freePort();
        registry = LocateRegistry.createRegistry(registryPort);
        remote = LocateRegistry.getRegistry("localhost", registryPort);
        queueFile = File.createTempFile("googol-test-", ".dat");
    }

    /**
     * Liberta a Gateway, os Barrels, os restantes objetos remotos e o Registry.
     */
    @AfterEach
    void releaseResources() {
        closeGateway();

        for (BarrelServer barrel : barrels) {
            unexport(barrel);
        }
        barrels.clear();

        for (Remote object : extraRemoteObjects) {
            unexport(object);
        }
        extraRemoteObjects.clear();

        if (registry != null) {
            unexport(registry);
            registry = null;
            remote = null;
        }
        if (queueFile != null) {
            //noinspection ResultOfMethodCallIgnored
            queueFile.delete();
            queueFile = null;
        }
    }

    /**
     * Cria um Storage Barrel, opcionalmente povoado com dados sintéticos, e regista-o no Registry.
     *
     * @param id         identificador do Barrel (ex: {@code "1"})
     * @param pages      número de páginas sintéticas a gerar (0 para nenhuma)
     * @param commonTerm termo comum presente em todas as páginas sintéticas
     * @return o Barrel criado
     * @throws RemoteException se a exportação RMI ou o registo falharem
     */
    protected BarrelServer startBarrel(String id, int pages, String commonTerm) throws RemoteException {
        BarrelServer barrel = new BarrelServer(id);
        if (pages > 0) {
            barrel.getIndex().populateSampleData(pages, commonTerm);
        }
        registry.rebind(BarrelServer.NAME_PREFIX + id, barrel);
        barrels.add(barrel);
        return barrel;
    }

    /**
     * Simula a queda de um Barrel: desregistra-o do Registry e desexporta o objeto remoto.
     *
     * @param barrel Barrel a desligar
     */
    protected void stopBarrel(BarrelServer barrel) {
        try {
            registry.unbind(BarrelServer.NAME_PREFIX + barrel.getBarrelId());
        } catch (Exception ignored) {
            // O Barrel pode já não estar registado; a queda continua a ser simulada.
        }
        unexport(barrel);
        barrels.remove(barrel);
    }

    /**
     * Cria a Gateway ligada ao Registry isolado deste teste e registra-a com o
     * mesmo nome usado em produção, para que os testes possam obter o stub RMI
     * exatamente como o cliente real o faz.
     *
     * @return a Gateway criada
     * @throws RemoteException se a exportação RMI ou o registo no Registry falharem
     */
    protected GatewayServer startGateway() throws RemoteException {
        gateway = new GatewayServer(remote, queueFile);
        registry.rebind(GatewayServer.GATEWAY_NAME, gateway);
        return gateway;
    }

    /**
     * Encerra a Gateway atual e arranca outra sobre o mesmo ficheiro de fila,
     * simulando um reinício do processo.
     *
     * @return a nova Gateway
     * @throws RemoteException se a exportação RMI falhar
     */
    protected GatewayServer restartGateway() throws RemoteException {
        closeGateway();
        return startGateway();
    }

    /**
     * Encerra e desexporta a Gateway atual, se existir.
     */
    protected void closeGateway() {
        if (gateway == null) return;
        try {
            gateway.close();
        } catch (Exception ignored) {
            // O objetivo é libertar recursos; erros de fecho não invalidam o teste.
        }
        unexport(gateway);
        gateway = null;
    }

    /**
     * Regista um objeto remoto auxiliar (ex: um {@link StatsListener}) para ser
     * desexportado automaticamente no fim do teste.
     *
     * @param object objeto remoto a registar
     * @param <T>    tipo do objeto
     * @return o próprio objeto, para uso fluente
     */
    protected <T extends Remote> T track(T object) {
        extraRemoteObjects.add(object);
        return object;
    }

    /**
     * Espera até a condição ser verdadeira ou o tempo limite expirar.
     * Aceita condições que lançam exceções verificadas.
     *
     * @param condition condição a avaliar periodicamente
     * @param timeoutMs tempo máximo de espera em milissegundos
     * @return true se a condição se verificou dentro do prazo
     * @throws InterruptedException se a thread for interrompida
     */
    protected static boolean await(ThrowingBooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (condition.getAsBoolean()) return true;
            } catch (Exception ignored) {
                // Espera pelo próximo ciclo
            }
            Thread.sleep(50);
        }
        try {
            return condition.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    @FunctionalInterface
    protected interface ThrowingBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }

    private static void unexport(Remote object) {
        try {
            UnicastRemoteObject.unexportObject(object, true);
        } catch (Exception ignored) {
            // Objeto já desexportado ou nunca exportado.
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}

