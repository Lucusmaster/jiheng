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

    /**
     * 防抖计数使用 Hash + Lua 脚本保证「首次命中时间 + 命中次数 + 过期时间」原子更新，
     * 避免高并发下 get -> 反序列化 -> +1 -> set 的读改写丢失计数。
     * KEYS[1] = 防抖 key；ARGV[1] = 首次命中时间(ISO-8601)；ARGV[2] = key 过期秒数。
     * 返回 {firstHitAt, hitCount}。
     */
    private static final String INCREMENT_DEBOUNCE_LUA = """
            local first = redis.call('HSETNX', KEYS[1], 'firstHitAt', ARGV[1])
            redis.call('HINCRBY', KEYS[1], 'hitCount', 1)
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
            local values = redis.call('HMGET', KEYS[1], 'firstHitAt', 'hitCount')
            return {values[1], values[2]}
            """;

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final DefaultRedisScript<List> INCREMENT_DEBOUNCE_SCRIPT =
            new DefaultRedisScript<>(INCREMENT_DEBOUNCE_LUA, List.class);

    private static final long DEBOUNCE_TTL_SECONDS = Duration.ofMinutes(30).toSeconds();
    /** v2 前缀避免与旧版本字符串类型 key 冲突（WRONGTYPE） */
    private static final String DEBOUNCE_KEY_PREFIX = "iiot:debounce:v2:";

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
        String key = debounceKey(ruleId, deviceId);
        try {
            List<?> result = redisTemplate.execute(INCREMENT_DEBOUNCE_SCRIPT, List.of(key),
                    collectedAt.toString(), String.valueOf(DEBOUNCE_TTL_SECONDS));
            if (result == null || result.size() < 2 || result.get(1) == null) {
                return new DebounceState(1, collectedAt);
            }
            String firstHitText = result.get(0) != null ? result.get(0).toString() : null;
            LocalDateTime firstHitAt = firstHitText != null
                    ? LocalDateTime.parse(firstHitText) : collectedAt;
            int hitCount = Integer.parseInt(result.get(1).toString());
            return new DebounceState(hitCount, firstHitAt);
        } catch (Exception ex) {
            log.warn("Failed to increment debounce in Redis atomically, fallback to single hit: {}", ex.getMessage());
            return new DebounceState(1, collectedAt);
        }
    }

    @Override
    public void resetDebounce(Long ruleId, Long deviceId) {
        redisTemplate.delete(debounceKey(ruleId, deviceId));
    }

    @Override
    public void clearAll() {
        // No-op in production Redis to avoid accidental flush
    }

    private String debounceKey(Long ruleId, Long deviceId) {
        return DEBOUNCE_KEY_PREFIX + ruleId + ":" + deviceId;
    }
}
