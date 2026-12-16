package com.iiot.pm.modules.simulator.service;

import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceMetric;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.prediction.service.PredictiveMaintenanceService;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.service.DeviceHeartbeatScheduler;
import com.iiot.pm.modules.telemetry.service.MqttBridgeService;
import com.iiot.pm.modules.telemetry.service.TelemetryIngestionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
@RequiredArgsConstructor
public class TelemetrySimulatorService implements ApplicationRunner {

    private final DeviceService deviceService;
    private final DeviceMapper deviceMapper;
    private final MqttBridgeService mqttBridgeService;
    private final TelemetryIngestionService ingestionService;
    private final DeviceHeartbeatScheduler heartbeatScheduler;
    private final PredictiveMaintenanceService predictionService;

    @Value("${iiot.scheduler.auto-stream-on-boot:false}")
    private boolean autoStreamOnBoot;

    private final AtomicBoolean streamRunning = new AtomicBoolean(false);

    @Override
    public void run(ApplicationArguments args) {
        if (!autoStreamOnBoot) {
            return;
        }
        try {
            seedInitialHistory();
            streamRunning.set(true);
            log.info("Demo telemetry history seeded and live telemetry stream started.");
        } catch (Exception ex) {
            log.warn("Failed to seed initial demo telemetry: {}", ex.getMessage());
        }
    }

    private void seedInitialHistory() {
        List<Device> devices = deviceService.listAllDevices();
        LocalDateTime now = LocalDateTime.now();
        Random rand = new Random(42);
        for (Device device : devices) {
            List<DeviceMetric> metrics = deviceService.listMetrics(device.getId());
            for (int i = 20; i >= 1; i--) {
                LocalDateTime ts = now.minusSeconds(i * 15L);
                for (DeviceMetric m : metrics) {
                    double low = m.getNormalLow() != null ? m.getNormalLow().doubleValue() : 10.0;
                    double high = m.getNormalHigh() != null ? m.getNormalHigh().doubleValue() : 60.0;
                    double mid = (low + high) / 2.0;
                    double span = (high - low) * 0.25;
                    // Give M-07 a realistic gradual bearing warming/vibration drift matching the 「机衡」 defense story
                    double drift = ("M-07".equals(device.getDeviceCode()) && "temperature".equals(m.getMetricCode()))
                            ? (20 - i) * 0.55
                            : ("M-07".equals(device.getDeviceCode()) && "vibration".equals(m.getMetricCode()))
                            ? (20 - i) * 0.09
                            : 0.0;
                    double val = mid + Math.sin(i * 0.5) * span * 0.6 + (rand.nextDouble() - 0.5) * span + drift;
                    TelemetryMessage msg = TelemetryMessage.builder()
                            .msgId("seed-" + device.getDeviceCode() + "-" + m.getMetricCode() + "-" + i)
                            .deviceCode(device.getDeviceCode())
                            .metricCode(m.getMetricCode())
                            .value(BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP))
                            .unit(m.getUnit())
                            .collectedAt(ts)
                            .build();
                    ingestionService.ingest(msg);
                }
            }
            predictionService.evaluateDevice(device.getId(), 15);
        }
    }

    @Scheduled(fixedDelay = 3000)
    public void streamTick() {
        if (!streamRunning.get()) {
            return;
        }
        List<Device> devices = deviceService.listAllDevices();
        LocalDateTime now = LocalDateTime.now();
        ThreadLocalRandom rand = ThreadLocalRandom.current();
        for (Device device : devices) {
            if (device.getEnabled() == null || device.getEnabled() != 1) continue;
            if ("MAINTENANCE".equals(device.getOnlineStatus())) continue;
            for (DeviceMetric m : deviceService.listMetrics(device.getId())) {
                double low = m.getNormalLow() != null ? m.getNormalLow().doubleValue() : 10.0;
                double high = m.getNormalHigh() != null ? m.getNormalHigh().doubleValue() : 60.0;
                double mid = (low + high) / 2.0;
                double val = mid + (rand.nextDouble() - 0.5) * (high - low) * 0.45;
                mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                        .msgId("live-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode(m.getMetricCode())
                        .value(BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP))
                        .unit(m.getUnit())
                        .collectedAt(now)
                        .build());
            }
        }
    }

    public boolean isStreamRunning() {
        return streamRunning.get();
    }

    public boolean setStreamRunning(boolean running) {
        streamRunning.set(running);
        return streamRunning.get();
    }

    public Map<String, Object> runScenario(String scenario, Long deviceId) {
        Device device = deviceId != null ? deviceService.getByIdOrThrow(deviceId)
                : deviceService.getByIdOrThrow(1L);
        String code = scenario == null ? "NORMAL_BURST" : scenario.toUpperCase();
        List<IngestResult> results = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        switch (code) {
            case "FAULT_SPIKE" -> {
                // Inject 5 escalating overheating & high vibration points ending at now (avoid future timestamps)
                for (int i = 0; i < 5; i++) {
                    LocalDateTime ts = now.minusSeconds((4 - i) * 2L);
                    results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                            .msgId("fault-temp-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("temperature")
                            .value(BigDecimal.valueOf(74.8 + i * 2.0).setScale(2, RoundingMode.HALF_UP))
                            .unit("℃")
                            .collectedAt(ts)
                            .build()));
                    results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                            .msgId("fault-vib-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("vibration")
                            .value(BigDecimal.valueOf(4.6 + i * 0.45).setScale(2, RoundingMode.HALF_UP))
                            .unit("mm/s")
                            .collectedAt(ts)
                            .build()));
                }
                predictionService.evaluateDevice(device.getId(), 15);
            }
            case "RECOVERY_COOLING" -> {
                // Inject cooling sequence dropping below 70℃ recovery threshold after repair
                double[] temps = {71.2, 68.4, 64.9, 61.5};
                double[] vibs = {3.4, 2.9, 2.4, 2.1};
                for (int i = 0; i < temps.length; i++) {
                    LocalDateTime ts = now.minusSeconds((temps.length - 1 - i) * 2L);
                    results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                            .msgId("cool-temp-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("temperature")
                            .value(BigDecimal.valueOf(temps[i]).setScale(2, RoundingMode.HALF_UP))
                            .unit("℃")
                            .collectedAt(ts)
                            .build()));
                    results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                            .msgId("cool-vib-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("vibration")
                            .value(BigDecimal.valueOf(vibs[i]).setScale(2, RoundingMode.HALF_UP))
                            .unit("mm/s")
                            .collectedAt(ts)
                            .build()));
                }
                predictionService.evaluateDevice(device.getId(), 15);
            }
            case "DUPLICATE_MSG" -> {
                String sameMsgId = "dup-demo-" + UUID.randomUUID();
                TelemetryMessage msg = TelemetryMessage.builder()
                        .msgId(sameMsgId)
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(54.20))
                        .unit("℃")
                        .collectedAt(now)
                        .build();
                results.add(mqttBridgeService.publishAndIngest(msg));
                results.add(mqttBridgeService.publishAndIngest(msg));
            }
            case "OUT_OF_ORDER" -> {
                results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                        .msgId("ooo-new-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(58.60))
                        .unit("℃")
                        .collectedAt(now)
                        .build()));
                results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                        .msgId("ooo-late-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(42.10))
                        .unit("℃")
                        .collectedAt(now.minusMinutes(5))
                        .build()));
            }
            case "INVALID_DATA" -> {
                results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                        .msgId("invalid-demo-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(999.99))
                        .unit("℃")
                        .collectedAt(now)
                        .build()));
            }
            case "FORCE_OFFLINE" -> {
                int timeout = device.getHeartbeatTimeoutSec() == null ? 30 : device.getHeartbeatTimeoutSec();
                device.setOnlineStatus("ONLINE");
                device.setLastSeenAt(now.minusSeconds(timeout + 20L));
                deviceMapper.updateById(device);
                int offlined = heartbeatScheduler.checkOfflineDevices();
                return Map.of(
                        "scenario", code,
                        "deviceCode", device.getDeviceCode(),
                        "offlinedCount", offlined,
                        "currentStatus", deviceService.getByIdOrThrow(device.getId()).getOnlineStatus(),
                        "summary", "已模拟心跳超时并触发离线检测，状态变更已写入 device_status_history"
                );
            }
            default -> {
                for (DeviceMetric m : deviceService.listMetrics(device.getId())) {
                    double low = m.getNormalLow() != null ? m.getNormalLow().doubleValue() : 10.0;
                    double high = m.getNormalHigh() != null ? m.getNormalHigh().doubleValue() : 60.0;
                    double val = (low + high) / 2.0 + (ThreadLocalRandom.current().nextDouble() - 0.5) * 4.0;
                    results.add(mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                            .msgId("norm-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode(m.getMetricCode())
                            .value(BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP))
                            .unit(m.getUnit())
                            .collectedAt(now)
                            .build()));
                }
            }
        }

        return Map.of(
                "scenario", code,
                "deviceCode", device.getDeviceCode(),
                "results", results
        );
    }

    public Map<String, Object> runBenchmark(int messageCount, int concurrency) {
        return runBenchmark(messageCount, concurrency, Duration.ofSeconds(15));
    }

    Map<String, Object> runBenchmark(int messageCount, int concurrency, Duration timeout) {
        int safeCount = Math.max(50, Math.min(messageCount, 3000));
        int safeThreads = Math.max(1, Math.min(concurrency, 16));
        List<Device> devices = deviceService.listAllDevices().stream()
                .filter(device -> Integer.valueOf(1).equals(device.getEnabled()))
                .toList();
        if (devices.isEmpty()) {
            throw new BusinessException("没有启用的设备可用于压测");
        }

        String batchId = UUID.randomUUID().toString();
        List<Callable<IngestResult>> tasks = new ArrayList<>(safeCount);
        for (int i = 0; i < safeCount; i++) {
            int index = i;
            Device device = devices.get(i % devices.size());
            tasks.add(() -> sendBenchmarkSample(batchId, index, device));
        }

        ExecutorService pool = Executors.newFixedThreadPool(safeThreads);
        long startNanos = System.nanoTime();
        try {
            List<Future<IngestResult>> outcomes = pool.invokeAll(tasks, timeout.toNanos(), TimeUnit.NANOSECONDS);
            long elapsedMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            return benchmarkReport(outcomes, safeThreads, elapsedMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(503, "压测已中断");
        } finally {
            pool.shutdownNow();
        }
    }

    private IngestResult sendBenchmarkSample(String batchId, int index, Device device) {
        String metric = switch (index % 3) {
            case 0 -> "temperature";
            case 1 -> "vibration";
            default -> "current";
        };
        double value = switch (metric) {
            case "temperature" -> 50.0 + index % 12;
            case "vibration" -> 1.8 + (index % 5) * 0.3;
            default -> 22.0 + index % 8;
        };
        return ingestionService.ingest(TelemetryMessage.builder()
                .msgId("bench-" + batchId + "-" + index)
                .deviceCode(device.getDeviceCode())
                .metricCode(metric)
                .value(BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP))
                .collectedAt(LocalDateTime.now())
                .build());
    }

    private Map<String, Object> benchmarkReport(List<Future<IngestResult>> outcomes, int concurrency,
                                                long elapsedMs) throws InterruptedException {
        int accepted = 0;
        int duplicate = 0;
        int rejected = 0;
        int failed = 0;
        int timedOut = 0;
        List<Long> ingestLatencies = new ArrayList<>();
        List<Long> alertLatencies = new ArrayList<>();
        for (Future<IngestResult> outcome : outcomes) {
            IngestResult result;
            try {
                result = outcome.get();
            } catch (CancellationException ex) {
                timedOut++;
                continue;
            } catch (ExecutionException ex) {
                if (failed == 0) {
                    log.warn("Benchmark ingestion failed: {}", ex.getCause().getClass().getSimpleName());
                }
                failed++;
                continue;
            }
            switch (result.getStatus()) {
                case "ACCEPTED", "OUT_OF_ORDER" -> {
                    accepted++;
                    if (result.getIngestDelayMs() != null) ingestLatencies.add(result.getIngestDelayMs());
                    if (result.getAlertLatencyMs() != null) alertLatencies.add(result.getAlertLatencyMs());
                }
                case "DUPLICATE" -> duplicate++;
                default -> rejected++;
            }
        }

        ingestLatencies.sort(Long::compareTo);
        int p95Rank = (int) Math.ceil(ingestLatencies.size() * 0.95);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totalMessages", outcomes.size());
        report.put("concurrency", concurrency);
        report.put("acceptedMessages", accepted);
        report.put("duplicateRejected", duplicate);
        report.put("rejectedMessages", rejected);
        report.put("failedMessages", failed);
        report.put("timedOutMessages", timedOut);
        report.put("elapsedMs", elapsedMs);
        report.put("throughputMsgPerSec", round(accepted * 1000.0 / elapsedMs));
        report.put("avgIngestDelayMs", averageLatency(ingestLatencies));
        report.put("p95IngestDelayMs", p95Rank == 0 ? null : ingestLatencies.get(p95Rank - 1));
        report.put("avgAlertLatencyMs", averageLatency(alertLatencies));
        return report;
    }

    private static Double averageLatency(List<Long> samples) {
        var average = samples.stream().mapToLong(Long::longValue).average();
        return average.isPresent() ? round(average.getAsDouble()) : null;
    }

    private static double round(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
