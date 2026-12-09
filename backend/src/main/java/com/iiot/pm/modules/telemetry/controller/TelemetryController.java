package com.iiot.pm.modules.telemetry.controller;

import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.LatestMetricVO;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.service.MqttBridgeService;
import com.iiot.pm.modules.telemetry.service.TelemetryIngestionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class TelemetryController {

    private final TelemetryIngestionService telemetryIngestionService;
    private final MqttBridgeService mqttBridgeService;

    @GetMapping("/devices/{id}/latest-metrics")
    public Result<List<LatestMetricVO>> latestMetrics(@PathVariable Long id) {
        return Result.ok(telemetryIngestionService.getLatestMetrics(id));
    }

    @GetMapping("/devices/{id}/telemetry")
    public Result<List<TelemetryRecord>> queryTelemetry(
            @PathVariable Long id,
            @RequestParam(required = false) String metricCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime end,
            @RequestParam(defaultValue = "120") int limit) {
        return Result.ok(telemetryIngestionService.queryTelemetry(id, metricCode, start, end, limit));
    }

    @PostMapping("/telemetry/ingest")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<IngestResult> ingestManual(@Valid @RequestBody TelemetryMessage message) {
        return Result.ok(mqttBridgeService.publishAndIngest(message));
    }

    @GetMapping("/telemetry/stats")
    public Result<Map<String, Object>> stats() {
        Map<String, Object> stats = new HashMap<>(telemetryIngestionService.getIngestionStats());
        stats.put("mqttExternalConnected", mqttBridgeService.isExternalBrokerConnected());
        return Result.ok(stats);
    }
}
