package pt.uc.sd.googol.web.stats;

import org.junit.jupiter.api.Test;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.StatsListener;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.GatewayRmiClient;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayStatsSubscriptionTest {

    @Test
    void exportsListenerSubscribesAndForwardsRemoteUpdates() throws Exception {
        GatewayRmiClient gatewayRmiClient = mock(GatewayRmiClient.class);
        GatewayService gateway = mock(GatewayService.class);
        StatsWebSocketHandler websocketHandler = mock(StatsWebSocketHandler.class);
        when(gatewayRmiClient.lookup()).thenReturn(gateway);
        GatewayStatsSubscription subscription =
                new GatewayStatsSubscription(gatewayRmiClient, websocketHandler);

        subscription.exportListener();
        subscription.subscribe();

        var listener = org.mockito.ArgumentCaptor.forClass(StatsListener.class);
        verify(gateway).registerStatsListener(listener.capture());
        SystemStats stats = new SystemStats(Map.of("distributed", 1),
                Map.of("Barrel_1", 10), Map.of("Barrel_1", 0.1));
        listener.getValue().onStatsChanged(stats);
        verify(websocketHandler).publish(stats);

        subscription.unsubscribe();
        verify(gateway).unregisterStatsListener(any(StatsListener.class));
    }
}
