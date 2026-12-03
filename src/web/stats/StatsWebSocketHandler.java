package pt.uc.sd.googol.web.stats;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import pt.uc.sd.googol.gateway.SystemStats;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class StatsWebSocketHandler extends TextWebSocketHandler {
    private static final Logger logger = LoggerFactory.getLogger(StatsWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    private SystemStats latestStats;

    public StatsWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public synchronized void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        if (latestStats != null) {
            send(session, latestStats);
        }
    }

    @Override
    public synchronized void afterConnectionClosed(
            WebSocketSession session, org.springframework.web.socket.CloseStatus status) {
        sessions.remove(session);
    }

    public synchronized void publish(SystemStats stats) {
        latestStats = stats;
        for (WebSocketSession session : sessions) {
            send(session, stats);
        }
    }

    private void send(WebSocketSession session, SystemStats stats) {
        if (!session.isOpen()) {
            sessions.remove(session);
            return;
        }
        try {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(stats)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Não foi possível serializar as estatísticas.", e);
        } catch (IOException e) {
            sessions.remove(session);
            logger.warn("Falha ao enviar estatísticas por WebSocket para a sessão {}.",
                    session.getId(), e);
        }
    }
}
