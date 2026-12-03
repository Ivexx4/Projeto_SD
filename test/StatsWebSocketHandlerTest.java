import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import pt.uc.sd.googol.gateway.SystemStats;
import pt.uc.sd.googol.web.websocket.StatsWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatsWebSocketHandlerTest {

    @Test
    void enviaSnapshotAtualNaLigacaoEIgnoraValoresIguais() throws Exception {
        StatsWebSocketHandler handler = new StatsWebSocketHandler(JsonMapper.builder().build());
        SystemStats stats = stats();
        handler.publish(stats);

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(session);
        handler.publish(stats);

        verify(session).sendMessage(org.mockito.ArgumentMatchers.argThat(message ->
                message instanceof TextMessage textMessage
                        && textMessage.getPayload().contains("\"Barrel_1\":5")));
        verify(session, never()).sendMessage(org.mockito.ArgumentMatchers.argThat(message ->
                message instanceof TextMessage textMessage
                        && textMessage.getPayload().contains("\"Barrel_2\"")));
        assertTrue(handler.getLatestStats().equals(stats));
    }

    @Test
    void removeSessaoFechadaAoPublicar() throws Exception {
        StatsWebSocketHandler handler = new StatsWebSocketHandler(JsonMapper.builder().build());
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(false);
        handler.afterConnectionEstablished(session);
        handler.publish(stats());

        verify(session, never()).sendMessage(org.mockito.ArgumentMatchers.any());
    }

    private static SystemStats stats() {
        return new SystemStats(
                Map.of("java", 3),
                Map.of("Barrel_1", 5),
                Map.of("Barrel_1", 1.2));
    }
}
