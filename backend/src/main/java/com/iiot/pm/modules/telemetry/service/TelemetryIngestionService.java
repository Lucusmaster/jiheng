package com.iiot.pm.modules.telemetry.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.config.TelemetryWebSocketHandler;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.service.AlertEngineService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceMetric;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.mapper.TelemetryRecordMapper;
import com.iiot.pm.modules.telemetry.store.TelemetryStateStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Service
@RequiredArgsConstructor
public class TelemetryIngestionService {

    private final DeviceService deviceService;
    private final DeviceMapper deviceMapper;
    private final TelemetryRecordMapper telemetryRecordMapper;
    private final TelemetryStateStore stateStore;
    private final AlertEngineService alertEngineService;
    private final TelemetryWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;

    private final AtomicLong totalReceived = new AtomicLong(0);
    private final AtomicLong acceptedCount = new AtomicLong(0);
    private final AtomicLong duplicateCount = new AtomicLong(0);
    private final AtomicLong outOfOrderCount = new AtomicLong(0);
    private final AtomicLong invalidCount = new AtomicLong(0);

    /** 设备最近一次写入 last_seen_at 的时间，热路径按 5s 节流，减少高频遥测下的数据库写放大。 */
    private final Map<Long, Long> lastSeenWriteAt = new ConcurrentHashMap<>();

    public IngestResult ingest(TelemetryMessage msg) {
        totalReceived.incrementAndGet();
        LocalDateTime receivedAt = LocalDateTime.now();

        if (msg == null || !StringUtils.hasText(msg.getMsgId()) || !StringUtils.hasText(msg.getDeviceCode())
                || !StringUtils.hasText(msg.getMetricCode()) || msg.getValue() == null || msg.getCollectedAt() == null) {
            invalidCount.incrementAndGet();
            return IngestResult.builder()
                    .status("INVALID")
                    .msgId(msg == null ? null : msg.getMsgId())
                    .detail("缺少必填遥测字段（msgId/deviceCode/metricCode/value/collectedAt）")
                    .build();
        }

        // 1. Idempotency check (Redis SET NX / InMemory)
        if (!stateStore.markMessageProcessedIfNew(msg.getMsgId(), 3600)) {
            duplicateCount.incrementAndGet();
            return IngestResult.builder()
                    .status("DUPLICATE")
                    .msgId(msg.getMsgId())
                    .detail("重复消息已幂等丢弃: msgId=" + msg.getMsgId())
                    .build();
        }

        // 2. Device & Metric physical range check
        Device device = deviceService.getByCode(msg.getDeviceCode());
        if (device == null || device.getEnabled() == null || device.getEnabled() != 1) {
            invalidCount.incrementAndGet();
            return IngestResult.builder()
                    .status("INVALID")
                    .msgId(msg.getMsgId())
                    .detail("设备未注册或已停用: " + msg.getDeviceCode())
                    .build();
        }

        DeviceMetric metricDef = deviceService.findMetric(device.getId(), msg.getMetricCode());
        if (metricDef != null) {
            if ((metricDef.getMinValid() != null && msg.getValue().compareTo(metricDef.getMinValid()) < 0)
                    || (metricDef.getMaxValid() != null && msg.getValue().compareTo(metricDef.getMaxValid()) > 0)) {
                invalidCount.incrementAndGet();
                return IngestResult.builder()
                        .status("INVALID")
                        .msgId(msg.getMsgId())
                        .detail(String.format("指标[%s]数值 %s 超出物理有效区间 [%s, %s]，已拦截过滤",
                                msg.getMetricCode(), msg.getValue(), metricDef.getMinValid(), metricDef.getMaxValid()))
                        .build();
            }
        }

        // 3. Out-of-order check using collectedAt (business time), never overwriting collectedAt with receivedAt
        LatestMetricVO previousLatest = stateStore.getLatestMetric(device.getId(), msg.getMetricCode());
        boolean outOfOrder = previousLatest != null
                && previousLatest.getCollectedAt() != null
                && msg.getCollectedAt().isBefore(previousLatest.getCollectedAt());
        long ingestDelayMs = Math.max(0, Duration.between(msg.getCollectedAt(), receivedAt).toMillis());

        TelemetryRecord record = new TelemetryRecord();
        record.setMsgId(msg.getMsgId());
        record.setDeviceId(device.getId());
        record.setDeviceCode(device.getDeviceCode());
        record.setMetricCode(msg.getMetricCode());
        record.setMetricValue(msg.getValue());
        record.setUnit(StringUtils.hasText(msg.getUnit()) ? msg.getUnit()
                : (metricDef != null ? metricDef.getUnit() : ""));
        record.setCollectedAt(msg.getCollectedAt());
        record.setReceivedAt(receivedAt);
        record.setIngestDelayMs(ingestDelayMs);
        record.setIsOutOfOrder(outOfOrder ? 1 : 0);
        record.setQualityStatus("VALID");
        try {
            record.setRawPayload(objectMapper.writeValueAsString(msg));
        } catch (Exception ignored) {
            record.setRawPayload("{}");
        }

        try {
            telemetryRecordMapper.insert(record);
        } catch (DuplicateKeyException dup) {
            duplicateCount.incrementAndGet();
            return IngestResult.builder()
                    .status("DUPLICATE")
                    .msgId(msg.getMsgId())
                    .detail("数据库唯一约束兜底拦截重复消息: " + msg.getMsgId())
                    .build();
        }

        acceptedCount.incrementAndGet();
        if (outOfOrder) {
            outOfOrderCount.incrementAndGet();
            return IngestResult.builder()
                    .status("OUT_OF_ORDER")
                    .msgId(msg.getMsgId())
                    .recordId(record.getId())
                    .ingestDelayMs(ingestDelayMs)
                    .outOfOrder(true)
                    .detail(String.format("乱序消息已按采集时间(%s)补录历史库，未覆写最新快照(%s)",
                            msg.getCollectedAt(), previousLatest.getCollectedAt()))
                    .build();
        }

        // 4. Update latest metric snapshot & device heartbeat
        LatestMetricVO latestVO = LatestMetricVO.builder()
                .deviceId(device.getId())
                .deviceCode(device.getDeviceCode())
                .metricCode(record.getMetricCode())
                .metricName(metricDef != null ? metricDef.getMetricName() : record.getMetricCode())
                .value(record.getMetricValue())
                .unit(record.getUnit())
                .collectedAt(record.getCollectedAt())
                .receivedAt(receivedAt)
                .ingestDelayMs(ingestDelayMs)
                .normalLow(metricDef != null ? metricDef.getNormalLow() : null)
                .normalHigh(metricDef != null ? metricDef.getNormalHigh() : null)
                .build();
        stateStore.putLatestMetric(device.getId(), record.getMetricCode(), latestVO);

        if (device.getLastSeenAt() == null || record.getCollectedAt().isAfter(device.getLastSeenAt())) {
            device.setLastSeenAt(record.getCollectedAt());
            long nowMs = System.currentTimeMillis();
            Long lastWrite = lastSeenWriteAt.get(device.getId());
            if (lastWrite == null || nowMs - lastWrite >= 5_000L) {
                device.setUpdatedAt(receivedAt);
                deviceMapper.updateById(device);
                lastSeenWriteAt.put(device.getId(), nowMs);
            }
        }
        if ("OFFLINE".equals(device.getOnlineStatus())) {
            deviceService.updateOnlineStatus(device, "ONLINE", "收到有效遥测数据恢复在线", null);
        }

        // 5. Broadcast live update via WebSocket
        webSocketHandler.broadcast("TELEMETRY", latestVO);

        // 6. Evaluate debounced alert rules
        AlertEvent triggered = alertEngineService.evaluate(device, record);

        return IngestResult.builder()
                .status("ACCEPTED")
                .msgId(msg.getMsgId())
                .recordId(record.getId())
                .ingestDelayMs(ingestDelayMs)
                .outOfOrder(false)
                .alertTriggered(triggered != null)
                .alertEventId(triggered != null ? triggered.getId() : null)
                .alertLatencyMs(triggered != null ? triggered.getAlertLatencyMs() : null)
                .detail(triggered != null ? "遥测入库并触发告警: " + triggered.getAlertNo() : "遥测数据正常接入")
                .build();
    }

    public List<LatestMetricVO> getLatestMetrics(Long deviceId) {
        Device device = deviceService.getByIdOrThrow(deviceId);
        List<DeviceMetric> defs = deviceService.listMetrics(deviceId);
        List<LatestMetricVO> cached = stateStore.getAllLatestMetrics(deviceId);
        Map<String, LatestMetricVO> byCode = new HashMap<>();
        for (LatestMetricVO vo : cached) {
            byCode.put(vo.getMetricCode(), vo);
        }
        List<LatestMetricVO> result = new ArrayList<>();
        for (DeviceMetric def : defs) {
            LatestMetricVO vo = byCode.get(def.getMetricCode());
            if (vo == null) {
                // Fallback to DB latest record
                TelemetryRecord latestRec = telemetryRecordMapper.selectOne(new LambdaQueryWrapper<TelemetryRecord>()
                        .eq(TelemetryRecord::getDeviceId, deviceId)
                        .eq(TelemetryRecord::getMetricCode, def.getMetricCode())
                        .orderByDesc(TelemetryRecord::getCollectedAt)
                        .last("LIMIT 1"));
                vo = LatestMetricVO.builder()
                        .deviceId(device.getId())
                        .deviceCode(device.getDeviceCode())
                        .metricCode(def.getMetricCode())
                        .metricName(def.getMetricName())
                        .value(latestRec != null ? latestRec.getMetricValue() : null)
                        .unit(def.getUnit())
                        .collectedAt(latestRec != null ? latestRec.getCollectedAt() : null)
                        .receivedAt(latestRec != null ? latestRec.getReceivedAt() : null)
                        .ingestDelayMs(latestRec != null ? latestRec.getIngestDelayMs() : null)
                        .normalLow(def.getNormalLow())
                        .normalHigh(def.getNormalHigh())
                        .build();
            }
            result.add(vo);
        }
        return result;
    }

    public List<TelemetryRecord> queryTelemetry(Long deviceId, String metricCode, LocalDateTime start, LocalDateTime end, int limit) {
        deviceService.getByIdOrThrow(deviceId);
        int safeLimit = Math.min(Math.max(limit, 1), 1000);
        LambdaQueryWrapper<TelemetryRecord> qw = new LambdaQueryWrapper<TelemetryRecord>()
                .eq(TelemetryRecord::getDeviceId, deviceId)
                .eq(StringUtils.hasText(metricCode), TelemetryRecord::getMetricCode, metricCode)
                .ge(start != null, TelemetryRecord::getCollectedAt, start)
                .le(end != null, TelemetryRecord::getCollectedAt, end)
                .orderByDesc(TelemetryRecord::getCollectedAt)
                .last("LIMIT " + safeLimit);
        List<TelemetryRecord> desc = telemetryRecordMapper.selectList(qw);
        Collections.reverse(desc);
        return desc;
    }

    public Map<String, Object> getIngestionStats() {
        return Map.of(
                "totalReceived", totalReceived.get(),
                "acceptedCount", acceptedCount.get(),
                "duplicateCount", duplicateCount.get(),
                "outOfOrderCount", outOfOrderCount.get(),
                "invalidCount", invalidCount.get(),
                "activeWsSessions", webSocketHandler.getActiveSessionCount()
        );
    }
}
