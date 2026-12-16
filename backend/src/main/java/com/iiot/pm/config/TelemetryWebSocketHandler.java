package com.iiot.pm.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.scheduling.annotation.Scheduled;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class TelemetryWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        log.debug("WebSocket connected: {}, active={}", session.getId(), sessions.size());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    public void broadcast(String eventType, Object payload) {
        if (sessions.isEmpty()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(Map.of(
                    "type", eventType,
                    "timestamp", Instant.now().toEpochMilli(),
                    "payload", payload
            ));
            TextMessage message = new TextMessage(json);
            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    synchronized (session) {
                        try {
                            session.sendMessage(message);
                        } catch (IOException ex) {
                            sessions.remove(session);
                        }
                    }
                } else {
                    sessions.remove(session);
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to broadcast WebSocket event {}: {}", eventType, ex.getMessage());
        }
    }

    public int getActiveSessionCount() {
        return sessions.size();
    }

    /**
     * 心跳保活：Nginx 默认 60s 无数据会断开 WebSocket，
     * 服务端每 30s 发一次 ping 帧，避免演示过程中实时推送莫名中断。
     */
    @Scheduled(fixedDelayString = "${iiot.websocket.heartbeat-ms:30000}")
    public void sendHeartbeat() {
        for (WebSocketSession session : sessions) {
            if (!session.isOpen()) {
                sessions.remove(session);
                continue;
            }
            try {
                synchronized (session) {
                    session.sendMessage(new PingMessage());
                }
            } catch (IOException ex) {
                sessions.remove(session);
            }
        }
    }
}
