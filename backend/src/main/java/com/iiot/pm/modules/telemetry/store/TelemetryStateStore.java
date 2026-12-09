package com.iiot.pm.modules.telemetry.store;

import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

public interface TelemetryStateStore {

    boolean markMessageProcessedIfNew(String msgId, long ttlSeconds);

    void putLatestMetric(Long deviceId, String metricCode, LatestMetricVO vo);

    LatestMetricVO getLatestMetric(Long deviceId, String metricCode);

    List<LatestMetricVO> getAllLatestMetrics(Long deviceId);

    DebounceState incrementDebounce(Long ruleId, Long deviceId, LocalDateTime collectedAt);

    void resetDebounce(Long ruleId, Long deviceId);

    void clearAll();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    class DebounceState {
        private int hitCount;
        private LocalDateTime firstHitAt;
    }
}
