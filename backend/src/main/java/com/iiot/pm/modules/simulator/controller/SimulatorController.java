package com.iiot.pm.modules.simulator.controller;

import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.simulator.service.TelemetrySimulatorService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/simulator")
@RequiredArgsConstructor
public class SimulatorController {

    private final TelemetrySimulatorService simulatorService;

    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.ok(Map.of("streamRunning", simulatorService.isStreamRunning()));
    }

    @PostMapping("/stream")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<Map<String, Object>> toggleStream(@RequestParam boolean running) {
        return Result.ok(Map.of("streamRunning", simulatorService.setStreamRunning(running)));
    }

    @PostMapping("/scenario")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<Map<String, Object>> scenario(@RequestBody ScenarioRequest req) {
        return Result.ok(simulatorService.runScenario(req.getScenario(), req.getDeviceId(),
                Boolean.TRUE.equals(req.getSync())));
    }

    @PostMapping("/benchmark")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<Map<String, Object>> benchmark(@RequestBody(required = false) BenchmarkRequest req) {
        int count = req != null && req.getMessageCount() != null ? req.getMessageCount() : 500;
        int concurrency = req != null && req.getConcurrency() != null ? req.getConcurrency() : 8;
        return Result.ok(simulatorService.runBenchmark(count, concurrency));
    }

    @Data
    public static class ScenarioRequest {
        private String scenario;
        private Long deviceId = 1L;
        /** true 时同步入库，便于验收回放拿到真实的 DUPLICATE / OUT_OF_ORDER / INVALID 结果 */
        private Boolean sync = false;
    }

    @Data
    public static class BenchmarkRequest {
        private Integer messageCount = 500;
        private Integer concurrency = 8;
    }
}
