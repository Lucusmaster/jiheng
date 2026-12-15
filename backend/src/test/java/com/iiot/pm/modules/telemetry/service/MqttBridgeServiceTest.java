package com.iiot.pm.modules.telemetry.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MQTT 编解码与回环路径的轻量单元测试，不依赖真实 Broker。
 */
@ExtendWith(MockitoExtension.class)
class MqttBridgeServiceTest {

    @Mock
    private TelemetryIngestionService ingestionService;

    private MqttBridgeService mqttBridgeService;

    @BeforeEach
    void setUp() {
        // 与 Spring Boot 的 ObjectMapper 对齐：注册 JSR-310 才能解析 ISO 时间字符串
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        mqttBridgeService = new MqttBridgeService(ingestionService, objectMapper);
        ReflectionTestUtils.setField(mqttBridgeService, "mqttEnabled", false);
        ReflectionTestUtils.setField(mqttBridgeService, "awaitResultMs", 200L);
    }

    @Test
    void malformedPayloadReturnsInvalidWithoutThrowing() {
        IngestResult result = mqttBridgeService.handleRawPayload(
                "iiot/devices/M-01/telemetry", "{not-a-json");

        assertThat(result.getStatus()).isEqualTo("INVALID");
        assertThat(result.getDetail()).contains("JSON");
    }

    @Test
    void validPayloadDelegatesToIngestionService() {
        when(ingestionService.ingest(any(TelemetryMessage.class)))
                .thenReturn(IngestResult.builder().status("ACCEPTED").msgId("m1").build());

        String json = "{\"msgId\":\"m1\",\"deviceCode\":\"M-01\",\"metricCode\":\"temperature\","
                + "\"value\":52.5,\"unit\":\"℃\",\"collectedAt\":\"2026-12-16T10:00:00\"}";
        IngestResult result = mqttBridgeService.handleRawPayload("iiot/devices/M-01/telemetry", json);

        assertThat(result.getStatus()).isEqualTo("ACCEPTED");
        assertThat(result.getMsgId()).isEqualTo("m1");
        verify(ingestionService).ingest(any(TelemetryMessage.class));
    }

    @Test
    void loopbackModeRunsSamePipelineWhenBrokerDisabled() {
        when(ingestionService.ingest(any(TelemetryMessage.class)))
                .thenReturn(IngestResult.builder().status("ACCEPTED").msgId("m2").build());

        IngestResult result = mqttBridgeService.publishAndIngest(TelemetryMessage.builder()
                .msgId("m2")
                .deviceCode("M-01")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(52.5))
                .unit("℃")
                .collectedAt(LocalDateTime.now())
                .build());

        assertThat(result.getStatus()).isEqualTo("ACCEPTED");
        assertThat(result.getMsgId()).isEqualTo("m2");
    }
}
