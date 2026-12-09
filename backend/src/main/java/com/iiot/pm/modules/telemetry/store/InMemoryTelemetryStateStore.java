package com.iiot.pm.modules.telemetry.store;

import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "iiot.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryTelemetryStateStore implements TelemetryStateStore {

    private final Map<String, Long> dedupMap = new ConcurrentHashMap<>();
    private final Map<Long, Map<String, LatestMetricVO>> latestMap = new ConcurrentHashMap<>();
    private final Map<String, DebounceState> debounceMap = new ConcurrentHashMap<>();

    @Override
    public boolean markMessageProcessedIfNew(String msgId, long ttlSeconds) {
        long now = Instant.now().getEpochSecond();
        if (dedupMap.size() > 50_000) {
            dedupMap.entrySet().removeIf(e -> e.getValue() < now);
        }
        Long existing = dedupMap.putIfAbsent(msgId, now + ttlSeconds);
        if (existing == null) {
            return true;
        }
        if (existing < now) {
            dedupMap.put(msgId, now + ttlSeconds);
            return true;
        }
        return false;
    }

    @Override
    public void putLatestMetric(Long deviceId, String metricCode, LatestMetricVO vo) {
        latestMap.computeIfAbsent(deviceId, k -> new ConcurrentHashMap<>()).put(metricCode, vo);
    }

    @Override
    public LatestMetricVO getLatestMetric(Long deviceId, String metricCode) {
        Map<String, LatestMetricVO> map = latestMap.get(deviceId);
        return map == null ? null : map.get(metricCode);
    }

    @Override
    public List<LatestMetricVO> getAllLatestMetrics(Long deviceId) {
        Map<String, LatestMetricVO> map = latestMap.get(deviceId);
        return map == null ? List.of() : new ArrayList<>(map.values());
    }

    @Override
    public DebounceState incrementDebounce(Long ruleId, Long deviceId, LocalDateTime collectedAt) {
        String key = ruleId + ":" + deviceId;
        return debounceMap.compute(key, (k, state) -> {
            if (state == null) {
                return new DebounceState(1, collectedAt);
            }
            state.setHitCount(state.getHitCount() + 1);
            return state;
        });
    }

    @Override
    public void resetDebounce(Long ruleId, Long deviceId) {
        debounceMap.remove(ruleId + ":" + deviceId);
    }

    @Override
    public void clearAll() {
        dedupMap.clear();
        latestMap.clear();
        debounceMap.clear();
    }
}
