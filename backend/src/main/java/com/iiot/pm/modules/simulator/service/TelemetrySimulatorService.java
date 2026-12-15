package com.iiot.pm.modules.simulator.service;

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
                publishTelemetry(TelemetryMessage.builder()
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
        return runScenario(scenario, deviceId, false);
    }

    /**
     * @param sync true 时绕过 MQTT 异步回调、直接同步入库，
     *             保证验收回放返回的 DUPLICATE / OUT_OF_ORDER / INVALID 结果可断言，
     *             也避免预测评估读到尚未落库的数据。
     */
    public Map<String, Object> runScenario(String scenario, Long deviceId, boolean sync) {
        Device device = deviceId != null ? deviceService.getByIdOrThrow(deviceId)
                : deviceService.getByIdOrThrow(1L);
        String code = scenario == null ? "NORMAL_BURST" : scenario.toUpperCase();
        List<IngestResult> results = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        java.util.function.Function<TelemetryMessage, IngestResult> sink = sync
                ? ingestionService::ingest
                : mqttBridgeService::publishAndIngest;

        switch (code) {
            case "FAULT_SPIKE" -> {
                // Inject 5 escalating overheating & high vibration points (crossing 75℃ T-04 threshold)
                for (int i = 0; i < 5; i++) {
                    LocalDateTime ts = now.minusSeconds((4L - i) * 2L);
                    results.add(sink.apply(TelemetryMessage.builder()
                            .msgId("fault-temp-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("temperature")
                            .value(BigDecimal.valueOf(74.8 + i * 2.0).setScale(2, RoundingMode.HALF_UP))
                            .unit("℃")
                            .collectedAt(ts)
                            .build()));
                    results.add(sink.apply(TelemetryMessage.builder()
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
                    LocalDateTime ts = now.minusSeconds((3L - i) * 2L);
                    results.add(sink.apply(TelemetryMessage.builder()
                            .msgId("cool-temp-" + UUID.randomUUID())
                            .deviceCode(device.getDeviceCode())
                            .metricCode("temperature")
                            .value(BigDecimal.valueOf(temps[i]).setScale(2, RoundingMode.HALF_UP))
                            .unit("℃")
                            .collectedAt(ts)
                            .build()));
                    results.add(sink.apply(TelemetryMessage.builder()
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
                results.add(sink.apply(msg));
                results.add(sink.apply(msg));
            }
            case "OUT_OF_ORDER" -> {
                results.add(sink.apply(TelemetryMessage.builder()
                        .msgId("ooo-new-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(58.60))
                        .unit("℃")
                        .collectedAt(now)
                        .build()));
                results.add(sink.apply(TelemetryMessage.builder()
                        .msgId("ooo-late-" + UUID.randomUUID())
                        .deviceCode(device.getDeviceCode())
                        .metricCode("temperature")
                        .value(BigDecimal.valueOf(42.10))
                        .unit("℃")
                        .collectedAt(now.minusMinutes(5))
                        .build()));
            }
            case "INVALID_DATA" -> {
                results.add(sink.apply(TelemetryMessage.builder()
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
                    results.add(sink.apply(TelemetryMessage.builder()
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

    private void publishTelemetry(TelemetryMessage msg) {
        mqttBridgeService.publishAndIngest(msg);
    }

    public Map<String, Object> runBenchmark(int messageCount, int concurrency) {
        int safeCount = Math.max(50, Math.min(messageCount, 3000));
        int safeThreads = Math.max(1, Math.min(concurrency, 16));
        List<Device> devices = deviceService.listAllDevices();
        String[] metrics = {"temperature", "vibration", "current"};

        ExecutorService pool = Executors.newFixedThreadPool(safeThreads);
        List<Long> ingestLatencies = Collections.synchronizedList(new ArrayList<>(safeCount));
        List<Long> alertLatencies = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch latch = new CountDownLatch(safeCount);
        int[] accepted = {0};
        int[] duplicate = {0};

        long startNanos = System.nanoTime();
        for (int i = 0; i < safeCount; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    Device d = devices.get(idx % devices.size());
                    String m = metrics[idx % metrics.length];
                    double val = switch (m) {
                        case "temperature" -> 50.0 + (idx % 12);
                        case "vibration" -> 1.8 + (idx % 5) * 0.3;
                        default -> 22.0 + (idx % 8);
                    };
                    IngestResult res = ingestionService.ingest(TelemetryMessage.builder()
                            .msgId("bench-" + System.nanoTime() + "-" + idx)
                            .deviceCode(d.getDeviceCode())
                            .metricCode(m)
                            .value(BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP))
                            .collectedAt(LocalDateTime.now())
                            .build());
                    synchronized (accepted) {
                        if ("ACCEPTED".equals(res.getStatus()) || "OUT_OF_ORDER".equals(res.getStatus())) {
                            accepted[0]++;
                        } else if ("DUPLICATE".equals(res.getStatus())) {
                            duplicate[0]++;
                        }
                    }
                    if (res.getIngestDelayMs() != null) {
                        ingestLatencies.add(res.getIngestDelayMs());
                    }
                    if (res.getAlertLatencyMs() != null) {
                        alertLatencies.add(res.getAlertLatencyMs());
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdown();
        }

        long elapsedMs = Math.max(1, (System.nanoTime() - startNanos) / 1_000_000L);
        double throughput = BigDecimal.valueOf((safeCount * 1000.0) / elapsedMs)
                .setScale(2, RoundingMode.HALF_UP).doubleValue();

        Collections.sort(ingestLatencies);
        double avgIngestMs = ingestLatencies.stream().mapToLong(Long::longValue).average().orElse(0.0);
        long p95IngestMs = ingestLatencies.isEmpty() ? 0L
                : ingestLatencies.get((int) Math.min(ingestLatencies.size() - 1, Math.floor(ingestLatencies.size() * 0.95)));
        double avgAlertMs = alertLatencies.stream().mapToLong(Long::longValue).average().orElse(avgIngestMs);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totalMessages", safeCount);
        report.put("concurrency", safeThreads);
        report.put("acceptedMessages", accepted[0]);
        report.put("duplicateRejected", duplicate[0]);
        report.put("elapsedMs", elapsedMs);
        report.put("throughputMsgPerSec", throughput);
        report.put("avgIngestDelayMs", BigDecimal.valueOf(avgIngestMs).setScale(2, RoundingMode.HALF_UP).doubleValue());
        report.put("p95IngestDelayMs", p95IngestMs);
        report.put("avgAlertLatencyMs", BigDecimal.valueOf(avgAlertMs).setScale(2, RoundingMode.HALF_UP).doubleValue());
        return report;
    }
}
