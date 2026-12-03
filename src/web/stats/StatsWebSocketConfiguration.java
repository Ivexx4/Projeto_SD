package pt.uc.sd.googol.web.stats;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class StatsWebSocketConfiguration implements WebSocketConfigurer {
    private final StatsWebSocketHandler statsWebSocketHandler;

    public StatsWebSocketConfiguration(StatsWebSocketHandler statsWebSocketHandler) {
        this.statsWebSocketHandler = statsWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(statsWebSocketHandler, "/ws/stats");
    }
}
