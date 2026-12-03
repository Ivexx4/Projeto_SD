package pt.uc.sd.googol.web.stats;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import pt.uc.sd.googol.gateway.SystemStats;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatsWebSocketHandlerTest {

    @Test
    void newSessionGetsLatestSnapshotAndSubsequentChanges() throws Exception {
        StatsWebSocketHandler handler = new StatsWebSocketHandler(new ObjectMapper());
        SystemStats first = new SystemStats(Map.of("java", 2), Map.of("Barrel_1", 10), Map.of("Barrel_1", 0.2));
        SystemStats second = new SystemStats(Map.of("java", 3), Map.of("Barrel_1", 11), Map.of("Barrel_1", 0.3));
        handler.publish(first);

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(true);
        when(session.getId()).thenReturn("browser-1");

        handler.afterConnectionEstablished(session);
        handler.publish(second);

        verify(session, times(2)).sendMessage(any(TextMessage.class));
        org.mockito.ArgumentCaptor<TextMessage> messages =
                org.mockito.ArgumentCaptor.forClass(TextMessage.class);
        verify(session, times(2)).sendMessage(messages.capture());
        assertTrue(messages.getAllValues().get(0).getPayload().contains("\"java\":2"));
        assertTrue(messages.getAllValues().get(1).getPayload().contains("\"java\":3"));
    }

    @Test
    void duplicateStatsAreNotPublishedAgain() throws Exception {
        StatsWebSocketHandler handler = new StatsWebSocketHandler(new ObjectMapper());
        SystemStats stats = new SystemStats(Map.of("java", 2), Map.of("Barrel_1", 10), Map.of("Barrel_1", 0.2));
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(true);

        handler.afterConnectionEstablished(session);
        handler.publish(stats);
        handler.publish(stats);

        verify(session, times(1)).sendMessage(any(TextMessage.class));
        org.junit.jupiter.api.Assertions.assertEquals(stats, handler.getLatestStats());
    }
}
