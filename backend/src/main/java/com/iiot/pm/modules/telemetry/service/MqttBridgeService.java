package com.iiot.pm.modules.telemetry.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * MQTT 接入桥接服务：
 * - docker/prod 模式 (iiot.mqtt.enabled=true)：连接真实 EMQX Broker 订阅并发布遥测报文
 * - demo/test 模式 (iiot.mqtt.enabled=false)：使用相同 Topic/JSON 编解码回环投递至 TelemetryIngestionService
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MqttBridgeService {

    private final TelemetryIngestionService ingestionService;
    private final ObjectMapper objectMapper;

    @Value("${iiot.mqtt.enabled:false}")
    private boolean mqttEnabled;

    @Value("${iiot.mqtt.broker-url:tcp://localhost:1883}")
    private String brokerUrl;

    @Value("${iiot.mqtt.client-id:iiot-pm-server}")
    private String clientId;

    @Value("${iiot.mqtt.username:}")
    private String username;

    @Value("${iiot.mqtt.password:}")
    private String password;

    @Value("${iiot.mqtt.topic-filter:iiot/devices/+/telemetry}")
    private String topicFilter;

    private MqttClient mqttClient;

    /** 发布后等待订阅回调回传真实入库结果的挂起请求（msgId -> future）。 */
    private final Map<String, CompletableFuture<IngestResult>> pendingResults = new ConcurrentHashMap<>();

    @Value("${iiot.mqtt.await-result-ms:1500}")
    private long awaitResultMs;

    @PostConstruct
    public void start() {
        if (!mqttEnabled) {
            log.info("MQTT external broker disabled (demo/test mode); using in-process MQTT JSON loopback pipeline.");
            return;
        }
        try {
            mqttClient = new MqttClient(brokerUrl, clientId + "-" + System.currentTimeMillis(), new MemoryPersistence());
            MqttConnectOptions options = new MqttConnectOptions();
            options.setAutomaticReconnect(true);
            options.setCleanSession(true);
            options.setConnectionTimeout(10);
            if (StringUtils.hasText(username)) {
                options.setUserName(username);
                options.setPassword(password.toCharArray());
            }
            mqttClient.setCallback(new MqttCallbackExtended() {
                @Override
                public void connectComplete(boolean reconnect, String serverURI) {
                    try {
                        mqttClient.subscribe(topicFilter, 1);
                        log.info("Connected to EMQX {} and subscribed to {}", serverURI, topicFilter);
                    } catch (MqttException e) {
                        log.error("Failed to subscribe to MQTT topic {}", topicFilter, e);
                    }
                }

                @Override
                public void connectionLost(Throwable cause) {
                    log.warn("MQTT connection lost: {}", cause != null ? cause.getMessage() : "unknown");
                }

                @Override
                public void messageArrived(String topic, MqttMessage message) {
                    handleRawPayload(topic, new String(message.getPayload(), StandardCharsets.UTF_8));
                }

                @Override
                public void deliveryComplete(IMqttDeliveryToken token) {}
            });
            mqttClient.connect(options);
        } catch (Exception ex) {
            log.error("Unable to connect to EMQX at {}, falling back to loopback mode: {}", brokerUrl, ex.getMessage());
        }
    }

    public IngestResult publishAndIngest(TelemetryMessage msg) {
        String topic = "iiot/devices/" + msg.getDeviceCode() + "/telemetry";
        try {
            String json = objectMapper.writeValueAsString(msg);
            if (mqttEnabled && mqttClient != null && mqttClient.isConnected()) {
                MqttMessage mqttMessage = new MqttMessage(json.getBytes(StandardCharsets.UTF_8));
                mqttMessage.setQos(1);
                CompletableFuture<IngestResult> future = new CompletableFuture<>();
                pendingResults.put(msg.getMsgId(), future);
                try {
                    mqttClient.publish(topic, mqttMessage);
                    // 同步等待订阅回调返回真实入库结果，保证模拟器拿到的不是“已发布”占位状态
                    return future.get(awaitResultMs, TimeUnit.MILLISECONDS);
                } catch (TimeoutException timeout) {
                    return IngestResult.builder()
                            .status("PUBLISHED_MQTT")
                            .msgId(msg.getMsgId())
                            .detail("已发布至 EMQX，但 " + awaitResultMs + "ms 内未收到订阅回传")
                            .build();
                } finally {
                    pendingResults.remove(msg.getMsgId());
                }
            }
            return handleRawPayload(topic, json);
        } catch (Exception ex) {
            return IngestResult.builder()
                    .status("INVALID")
                    .msgId(msg.getMsgId())
                    .detail("MQTT 报文编码失败: " + ex.getMessage())
                    .build();
        }
    }

    public IngestResult handleRawPayload(String topic, String rawJson) {
        try {
            TelemetryMessage msg = objectMapper.readValue(rawJson, TelemetryMessage.class);
            IngestResult result = ingestionService.ingest(msg);
            CompletableFuture<IngestResult> waiter = msg.getMsgId() == null
                    ? null : pendingResults.remove(msg.getMsgId());
            if (waiter != null) {
                waiter.complete(result);
            }
            return result;
        } catch (Exception ex) {
            log.warn("Malformed MQTT payload on topic {}: {}", topic, ex.getMessage());
            return IngestResult.builder()
                    .status("INVALID")
                    .detail("JSON 解析失败: " + ex.getMessage())
                    .build();
        }
    }

    public boolean isExternalBrokerConnected() {
        return mqttEnabled && mqttClient != null && mqttClient.isConnected();
    }

    @PreDestroy
    public void shutdown() {
        if (mqttClient != null && mqttClient.isConnected()) {
            try {
                mqttClient.disconnect();
                mqttClient.close();
            } catch (Exception ignored) {
            }
        }
    }
}
