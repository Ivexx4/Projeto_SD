package pt.uc.sd.googol.web.gateway;

import org.junit.jupiter.api.Test;
import pt.uc.sd.googol.gateway.GatewayService;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;

import java.rmi.RemoteException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RmiGatewayClientTest {

    @Test
    void retriesUnavailableGatewayAndPublishesStatsAfterRestart() throws Exception {
        AtomicReference<GatewayService> availableGateway = new AtomicReference<>();
        RmiGatewayClient.GatewayLookup lookup = () -> {
            GatewayService gateway = availableGateway.get();
            if (gateway == null) {
                throw new RemoteException("Gateway indisponível.");
            }
            return gateway;
        };
        StatsWebSocketHandler statsWebSocketHandler = mock(StatsWebSocketHandler.class);
        RmiGatewayClient client =
                new RmiGatewayClient("localhost", 1099, statsWebSocketHandler, lookup);

        GatewayService firstGateway = mock(GatewayService.class);
        GatewayService restartedGateway = mock(GatewayService.class);
        SystemStats firstStats = stats(1);
        SystemStats restartedStats = stats(2);
        when(firstGateway.getStats())
                .thenReturn(firstStats)
                .thenThrow(new RemoteException("Gateway reiniciada."));
        when(restartedGateway.getStats()).thenReturn(restartedStats);

        client.monitorGateway();
        assertFalse(client.isConnected());

        availableGateway.set(firstGateway);
        client.monitorGateway();
        assertTrue(client.isConnected());
        verify(firstGateway).getStats();
        verify(statsWebSocketHandler).publish(firstStats);

        client.monitorGateway();
        assertFalse(client.isConnected());

        availableGateway.set(restartedGateway);
        client.monitorGateway();
        assertTrue(client.isConnected());
        verify(restartedGateway).getStats();
        verify(statsWebSocketHandler).publish(restartedStats);
    }

    private static SystemStats stats(int barrelCount) {
        return new SystemStats(
                Map.of("java", barrelCount),
                Map.of("Barrel_1", barrelCount),
                Map.of("Barrel_1", 0.1));
    }
}
