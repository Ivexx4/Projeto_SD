package pt.uc.sd.googol.web.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.List;

@Component
public class RmiGatewayClient implements GatewayClient {
    private static final Logger logger = LoggerFactory.getLogger(RmiGatewayClient.class);

    private final String host;
    private final int port;
    private final StatsWebSocketHandler statsWebSocketHandler;
    private final GatewayLookup gatewayLookup;

    private GatewayService gateway;
    private boolean gatewayReachable;

    @Autowired
    public RmiGatewayClient(
            @Value("${googol.gateway.host:localhost}") String host,
            @Value("${googol.gateway.port:1099}") int port,
            StatsWebSocketHandler statsWebSocketHandler) {
        this(host, port, statsWebSocketHandler, () -> lookupGateway(host, port));
    }

    RmiGatewayClient(
            String host,
            int port,
            StatsWebSocketHandler statsWebSocketHandler,
            GatewayLookup gatewayLookup) {
        this.host = host;
        this.port = port;
        this.statsWebSocketHandler = statsWebSocketHandler;
        this.gatewayLookup = gatewayLookup;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void connectOnStartup() {
        monitorGateway();
    }

    @Scheduled(fixedDelayString = "${googol.gateway.reconnect-interval-ms:5000}")
    public void monitorGateway() {
        GatewayService remote = null;
        try {
            remote = connectedGateway();
            SystemStats stats = remote.getStats();
            markConnected(remote);
            statsWebSocketHandler.publish(stats);
        } catch (RemoteException e) {
            if (remote != null && disconnect(remote)) {
                logger.warn("Ligação à Gateway RMI perdida em {}:{}; será tentada novamente.",
                        host, port, e);
            } else {
                logger.debug("Gateway RMI indisponível em {}:{}: {}", host, port, e.getMessage());
            }
        }
    }

    @Override
    public SearchPage search(String query, int page) throws RemoteException {
        return invoke(remote -> remote.search(query, page));
    }

    @Override
    public List<String> getIncomingLinks(String url) throws RemoteException {
        return invoke(remote -> remote.getIncomingLinks(url));
    }

    @Override
    public boolean indexUrl(String url) throws RemoteException {
        return invoke(remote -> remote.indexUrl(url));
    }

    @Override
    public SystemStats getStats() throws RemoteException {
        return invoke(GatewayService::getStats);
    }

    @Override
    public synchronized boolean isConnected() {
        return gatewayReachable;
    }

    private <T> T invoke(RemoteOperation<T> operation) throws RemoteException {
        GatewayService remote = connectedGateway();
        try {
            T result = operation.apply(remote);
            markConnected(remote);
            return result;
        } catch (RemoteException e) {
            disconnect(remote);
            throw e;
        }
    }

    private synchronized GatewayService connectedGateway() throws RemoteException {
        if (gateway != null) {
            return gateway;
        }

        gateway = gatewayLookup.lookup();
        return gateway;
    }

    private synchronized void markConnected(GatewayService connected) {
        if (gateway == connected) {
            gatewayReachable = true;
        }
    }

    private synchronized boolean disconnect(GatewayService failed) {
        if (gateway != failed) {
            return false;
        }
        boolean wasReachable = gatewayReachable;
        gateway = null;
        gatewayReachable = false;
        return wasReachable;
    }

    private static GatewayService lookupGateway(String host, int port) throws RemoteException {
        try {
            return (GatewayService) LocateRegistry.getRegistry(host, port)
                    .lookup(GatewayServer.GATEWAY_NAME);
        } catch (NotBoundException e) {
            throw new RemoteException("O serviço Gateway não está registado no RMI Registry.", e);
        }
    }

    @FunctionalInterface
    interface GatewayLookup {
        GatewayService lookup() throws RemoteException;
    }

    @FunctionalInterface
    private interface RemoteOperation<T> {
        T apply(GatewayService remote) throws RemoteException;
    }
}
