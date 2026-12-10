package pt.uc.sd.googol.web.gateway;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pt.uc.sd.googol.client.SearchPage;
import pt.uc.sd.googol.gateway.GatewayServer;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;

@Component
public class RmiGatewayClient implements GatewayClient {
    private static final Logger logger = LoggerFactory.getLogger(RmiGatewayClient.class);

    private final String host;
    private final int port;
    private final StatsWebSocketHandler statsWebSocketHandler;

    private GatewayService gateway;
    private StatsListener callback;
    private StatsListener callbackStub;

    public RmiGatewayClient(
            @Value("${googol.gateway.host:localhost}") String host,
            @Value("${googol.gateway.port:1099}") int port,
            StatsWebSocketHandler statsWebSocketHandler) {
        this.host = host;
        this.port = port;
        this.statsWebSocketHandler = statsWebSocketHandler;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void connectOnStartup() {
        try {
            connectedGateway();
        } catch (RemoteException e) {
            logger.warn("Gateway RMI indisponível em {}:{}: {}", host, port, e.getMessage());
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
        return gateway != null;
    }

    private <T> T invoke(RemoteOperation<T> operation) throws RemoteException {
        GatewayService remote = connectedGateway();
        try {
            return operation.apply(remote);
        } catch (RemoteException e) {
            disconnect(remote);
            throw e;
        }
    }

    private synchronized GatewayService connectedGateway() throws RemoteException {
        if (gateway != null) {
            return gateway;
        }

        Registry registry = LocateRegistry.getRegistry(host, port);
        GatewayService candidate;
        try {
            candidate = (GatewayService) registry.lookup(GatewayServer.GATEWAY_NAME);
        } catch (NotBoundException e) {
            throw new RemoteException("O serviço Gateway não está registado no RMI Registry.", e);
        }

        StatsListener listener = statsWebSocketHandler::publish;
        StatsListener stub = (StatsListener) UnicastRemoteObject.exportObject(listener, 0);
        try {
            candidate.registerStatsListener(stub);
        } catch (RemoteException e) {
            UnicastRemoteObject.unexportObject(listener, true);
            throw e;
        }

        callback = listener;
        callbackStub = stub;
        gateway = candidate;
        return candidate;
    }

    private synchronized void disconnect(GatewayService failed) {
        if (gateway != failed) {
            return;
        }
        gateway = null;
        unregisterCallback(failed);
    }

    @PreDestroy
    public synchronized void close() {
        if (gateway != null) {
            unregisterCallback(gateway);
            gateway = null;
        }
    }

    private void unregisterCallback(GatewayService remote) {
        if (callback == null) {
            return;
        }
        try {
            remote.unregisterStatsListener(callbackStub);
        } catch (RemoteException e) {
            logger.warn("Não foi possível remover o callback RMI de estatísticas: {}", e.getMessage());
        } finally {
            try {
                UnicastRemoteObject.unexportObject(callback, true);
            } catch (RemoteException e) {
                logger.warn("Não foi possível terminar o callback RMI de estatísticas: {}", e.getMessage());
            }
            callback = null;
            callbackStub = null;
        }
    }

    @FunctionalInterface
    private interface RemoteOperation<T> {
        T apply(GatewayService remote) throws RemoteException;
    }
}
