package pt.uc.sd.googol.web.stats;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import pt.uc.sd.googol.gateway.SystemStats;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class StatsWebSocketHandler extends TextWebSocketHandler {
    private static final Logger logger = LoggerFactory.getLogger(StatsWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    private final AtomicReference<SystemStats> latestStats = new AtomicReference<>();

    public StatsWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public synchronized void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        SystemStats current = latestStats.get();
        if (current != null) {
            send(session, current);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    public synchronized void publish(SystemStats stats) {
        SystemStats previous = latestStats.getAndSet(stats);
        if (stats.equals(previous)) {
            return;
        }

        for (WebSocketSession session : sessions) {
            send(session, stats);
        }
    }

    public SystemStats getLatestStats() {
        return latestStats.get();
    }

    private void send(WebSocketSession session, SystemStats stats) {
        if (!session.isOpen()) {
            sessions.remove(session);
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(stats);
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            }
        } catch (JsonProcessingException e) {
            logger.error("Não foi possível serializar as estatísticas para WebSocket.", e);
        } catch (IOException e) {
            sessions.remove(session);
            logger.warn("Falha ao enviar estatísticas por WebSocket para a sessão {}.",
                    session.getId(), e);
        }
    }
}
