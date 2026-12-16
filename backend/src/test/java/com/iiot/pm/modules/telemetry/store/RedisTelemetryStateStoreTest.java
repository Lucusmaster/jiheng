package com.iiot.pm.modules.telemetry.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Redis 防抖计数原子脚本路径的轻量单元测试（不依赖真实 Redis 实例）。
 */
class RedisTelemetryStateStoreTest {

    @Test
    void incrementDebounce_parsesFirstHitAtAndHitCountFromAtomicScriptResult() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisTelemetryStateStore store = new RedisTelemetryStateStore(redis, new ObjectMapper());
        LocalDateTime firstHit = LocalDateTime.of(2026, 12, 16, 0, 0, 0);
        LocalDateTime collectedAt = firstHit.plusSeconds(1);

        when(redis.execute(any(), anyList(), any(), any())).thenReturn(List.of(firstHit.toString(), "3"));

        TelemetryStateStore.DebounceState state = store.incrementDebounce(1L, 2L, collectedAt);

        assertThat(state.getHitCount()).isEqualTo(3);
        assertThat(state.getFirstHitAt()).isEqualTo(firstHit);
    }

    @Test
    void incrementDebounce_fallsBackToSingleHitWhenRedisScriptFails() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisTelemetryStateStore store = new RedisTelemetryStateStore(redis, new ObjectMapper());
        LocalDateTime collectedAt = LocalDateTime.of(2026, 12, 16, 0, 0, 0);

        when(redis.execute(any(), anyList(), any(), any())).thenThrow(new RuntimeException("redis unavailable"));

        TelemetryStateStore.DebounceState state = store.incrementDebounce(1L, 2L, collectedAt);

        assertThat(state.getHitCount()).isEqualTo(1);
        assertThat(state.getFirstHitAt()).isEqualTo(collectedAt);
    }
}
