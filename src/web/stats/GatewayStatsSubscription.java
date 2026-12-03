package pt.uc.sd.googol.web.stats;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.GatewayRmiClient;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;

@Component
public class GatewayStatsSubscription implements StatsListener {
    private static final Logger logger = LoggerFactory.getLogger(GatewayStatsSubscription.class);

    private final GatewayRmiClient gatewayRmiClient;
    private final StatsWebSocketHandler statsWebSocketHandler;
    private StatsListener exportedListener;
    private GatewayService registeredGateway;

    public GatewayStatsSubscription(
            GatewayRmiClient gatewayRmiClient,
            StatsWebSocketHandler statsWebSocketHandler) {
        this.gatewayRmiClient = gatewayRmiClient;
        this.statsWebSocketHandler = statsWebSocketHandler;
    }

    @PostConstruct
    void exportListener() throws RemoteException {
        exportedListener = (StatsListener) UnicastRemoteObject.exportObject(this, 0);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void subscribe() throws RemoteException {
        registeredGateway = gatewayRmiClient.lookup();
        registeredGateway.registerStatsListener(exportedListener);
    }

    @Override
    public void onStatsChanged(SystemStats stats) {
        statsWebSocketHandler.publish(stats);
    }

    @PreDestroy
    void unsubscribe() {
        if (registeredGateway != null) {
            try {
                registeredGateway.unregisterStatsListener(exportedListener);
            } catch (RemoteException e) {
                logger.warn("Não foi possível remover o listener da Gateway no encerramento.", e);
            }
        }
        if (exportedListener != null) {
            try {
                UnicastRemoteObject.unexportObject(this, true);
            } catch (java.rmi.NoSuchObjectException e) {
                logger.debug("O listener RMI já estava desexportado.", e);
            }
        }
    }
}
