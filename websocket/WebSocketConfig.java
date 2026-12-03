package com.googol.web.websocket;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Regista o canal WebSocket usado para transmitir as estatísticas da Gateway.
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final StatsWebSocketHandler statsWebSocketHandler;

    public WebSocketConfig(StatsWebSocketHandler statsWebSocketHandler) {
        this.statsWebSocketHandler = statsWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(statsWebSocketHandler, "/ws/stats");
    }
}
