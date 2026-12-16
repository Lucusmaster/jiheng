package com.iiot.pm.modules.simulator.service;

import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.service.TelemetryIngestionService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TelemetrySimulatorBenchmarkTest {
    private final DeviceService devices = mock(DeviceService.class);
    private final TelemetryIngestionService ingestion = mock(TelemetryIngestionService.class);
    private final TelemetrySimulatorService simulator =
            new TelemetrySimulatorService(devices, null, null, ingestion, null, null);

    @Test
    void reportsOnlyConfirmedInsertsAndUsesNearestRankP95() {
        Device disabled = new Device();
        disabled.setDeviceCode("DISABLED");
        disabled.setEnabled(0);
        when(devices.listAllDevices()).thenReturn(List.of(disabled, enabledDevice()));
        when(ingestion.ingest(any(TelemetryMessage.class))).thenAnswer(call -> {
            TelemetryMessage sample = call.getArgument(0);
            assertThat(sample.getDeviceCode()).isEqualTo("M-07");
            int index = Integer.parseInt(sample.getMsgId().substring(sample.getMsgId().lastIndexOf('-') + 1));
            if (index < 20) {
                return IngestResult.builder()
                        .status(index == 0 ? "OUT_OF_ORDER" : "ACCEPTED")
                        .ingestDelayMs(index + 1L)
                        .build();
            }
            if (index < 30) return IngestResult.builder().status("DUPLICATE").build();
            if (index < 40) return IngestResult.builder().status("INVALID").build();
            throw new IllegalStateException("Injected storage failure");
        });

        var report = simulator.runBenchmark(50, 4);

        assertThat(report)
                .containsEntry("totalMessages", 50)
                .containsEntry("acceptedMessages", 20)
                .containsEntry("duplicateRejected", 10)
                .containsEntry("rejectedMessages", 10)
                .containsEntry("failedMessages", 10)
                .containsEntry("timedOutMessages", 0)
                .containsEntry("avgIngestDelayMs", 10.5)
                .containsEntry("p95IngestDelayMs", 19L)
                .containsEntry("avgAlertLatencyMs", null);
        long elapsedMs = (long) report.get("elapsedMs");
        double expectedThroughput = BigDecimal.valueOf(20_000.0 / elapsedMs)
                .setScale(2, RoundingMode.HALF_UP).doubleValue();
        assertThat(report).containsEntry("throughputMsgPerSec", expectedThroughput);
    }

    @Test
    void incompleteTasksProduceTimeoutCountsAndNoLatencySamples() {
        when(devices.listAllDevices()).thenReturn(List.of(enabledDevice()));
        when(ingestion.ingest(any(TelemetryMessage.class))).thenAnswer(call -> {
            Thread.sleep(30_000);
            throw new AssertionError("Ingestion should have been interrupted");
        });

        var report = simulator.runBenchmark(50, 1, Duration.ofMillis(100));

        assertThat(report)
                .containsEntry("totalMessages", 50)
                .containsEntry("acceptedMessages", 0)
                .containsEntry("failedMessages", 0)
                .containsEntry("timedOutMessages", 50)
                .containsEntry("throughputMsgPerSec", 0.0)
                .containsEntry("avgIngestDelayMs", null)
                .containsEntry("p95IngestDelayMs", null)
                .containsEntry("avgAlertLatencyMs", null);
    }

    @Test
    void rejectsBenchmarksWhenNoDeviceIsEnabled() {
        when(devices.listAllDevices()).thenReturn(List.of(new Device()));

        assertThatThrownBy(() -> simulator.runBenchmark(50, 1))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(ingestion);
    }

    private static Device enabledDevice() {
        Device device = new Device();
        device.setDeviceCode("M-07");
        device.setEnabled(1);
        return device;
    }
}
