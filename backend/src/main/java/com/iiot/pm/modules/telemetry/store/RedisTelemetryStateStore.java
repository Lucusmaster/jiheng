package com.iiot.pm.modules.telemetry.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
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

    /**
     * 防抖计数用 Lua 原子执行：HINCRBY 计数 + HSETNX 首次命中时间 + 续期，
     * 避免 get -> 反序列化 -> +1 -> set 的读改写竞态导致高并发下丢计数。
     */
    private static final DefaultRedisScript<List> DEBOUNCE_SCRIPT = new DefaultRedisScript<>(
            "local count = redis.call('HINCRBY', KEYS[1], 'count', 1) "
                    + "local first = redis.call('HGET', KEYS[1], 'first') "
                    + "if not first then redis.call('HSET', KEYS[1], 'first', ARGV[1]); first = ARGV[1] end "
                    + "redis.call('PEXPIRE', KEYS[1], ARGV[2]) "
                    + "return {count, first}",
            List.class);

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
        try {
            List<?> result = redisTemplate.execute(DEBOUNCE_SCRIPT, List.of(key),
                    collectedAt.toString(), String.valueOf(Duration.ofMinutes(30).toMillis()));
            long count = result != null && !result.isEmpty()
                    ? ((Number) result.get(0)).longValue()
                    : 1L;
            LocalDateTime first = result != null && result.size() > 1
                    ? LocalDateTime.parse(String.valueOf(result.get(1)))
                    : collectedAt;
            return new DebounceState((int) count, first);
        } catch (Exception ex) {
            log.warn("Atomic debounce script failed, fallback to single hit: {}", ex.getMessage());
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
