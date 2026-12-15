package com.iiot.pm.config;

import com.iiot.pm.modules.auth.security.JwtTokenProvider;
import com.iiot.pm.modules.auth.security.LoginUser;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtHandshakeInterceptorTest {

    private final JwtTokenProvider tokenProvider =
            new JwtTokenProvider("unit-test-secret-key-please-32-bytes!!", 12);
    private final JwtHandshakeInterceptor interceptor = new JwtHandshakeInterceptor(tokenProvider);
    private final WebSocketHandler handler = mock(WebSocketHandler.class);

    private ServerHttpRequest requestWith(String query) {
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getURI()).thenReturn(URI.create("ws://localhost/ws/telemetry" + query));
        return request;
    }

    @Test
    void acceptsValidJwt() {
        String token = tokenProvider.createToken(
                new LoginUser(1L, "admin", "管理员", List.of("ADMIN")));
        assertThat(interceptor.beforeHandshake(requestWith("?token=" + token), null, handler, Map.of()))
                .isTrue();
    }

    @Test
    void rejectsMissingToken() {
        assertThat(interceptor.beforeHandshake(requestWith(""), null, handler, Map.of()))
                .isFalse();
    }

    @Test
    void rejectsTamperedToken() {
        assertThat(interceptor.beforeHandshake(requestWith("?token=not-a-jwt"), null, handler, Map.of()))
                .isFalse();
    }
}
