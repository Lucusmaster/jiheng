package com.iiot.pm.modules.telemetry.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "iiot.redis.enabled", havingValue = "true")
public class RedisTelemetryStateStore implements TelemetryStateStore {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public boolean markMessageProcessedIfNew(String msgId, long ttlSeconds) {
        Boolean ok = redisTemplate.opsForValue()
                .setIfAbsent("iiot:dedup:" + msgId, "1", Duration.ofSeconds(ttlSeconds));
        return Boolean.TRUE.equals(ok);
    }

    @Override
    public void putLatestMetric(Long deviceId, String metricCode, LatestMetricVO vo) {
        try {
            String json = objectMapper.writeValueAsString(vo);
            redisTemplate.opsForHash().put("iiot:latest:" + deviceId, metricCode, json);
        } catch (Exception ex) {
            log.warn("Failed to cache latest metric in Redis: {}", ex.getMessage());
        }
    }

    @Override
    public LatestMetricVO getLatestMetric(Long deviceId, String metricCode) {
        Object val = redisTemplate.opsForHash().get("iiot:latest:" + deviceId, metricCode);
        if (val == null) return null;
        try {
            return objectMapper.readValue(val.toString(), LatestMetricVO.class);
        } catch (Exception ex) {
            return null;
        }
    }

    @Override
    public List<LatestMetricVO> getAllLatestMetrics(Long deviceId) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries("iiot:latest:" + deviceId);
        List<LatestMetricVO> list = new ArrayList<>();
        for (Object val : entries.values()) {
            try {
                list.add(objectMapper.readValue(val.toString(), LatestMetricVO.class));
            } catch (Exception ignored) {
            }
        }
        return list;
    }

    @Override
    public DebounceState incrementDebounce(Long ruleId, Long deviceId, LocalDateTime collectedAt) {
        String key = "iiot:debounce:" + ruleId + ":" + deviceId;
        String existing = redisTemplate.opsForValue().get(key);
        DebounceState state;
        try {
            if (existing == null) {
                state = new DebounceState(1, collectedAt);
            } else {
                state = objectMapper.readValue(existing, DebounceState.class);
                state.setHitCount(state.getHitCount() + 1);
            }
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(state), Duration.ofMinutes(30));
            return state;
        } catch (Exception ex) {
            return new DebounceState(1, collectedAt);
        }
    }

    @Override
    public void resetDebounce(Long ruleId, Long deviceId) {
        redisTemplate.delete("iiot:debounce:" + ruleId + ":" + deviceId);
    }

    @Override
    public void clearAll() {
        // No-op in production Redis to avoid accidental flush
    }
}
