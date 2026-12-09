package com.iiot.pm.modules.telemetry.service;

import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.service.DeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceHeartbeatScheduler {

    private final DeviceService deviceService;

    @Value("${iiot.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    @Scheduled(fixedDelay = 10_000)
    public void scheduledCheck() {
        if (!schedulerEnabled) return;
        checkOfflineDevices();
    }

    public int checkOfflineDevices() {
        List<Device> devices = deviceService.listAllDevices();
        LocalDateTime now = LocalDateTime.now();
        int markedOffline = 0;
        for (Device device : devices) {
            if (device.getEnabled() == null || device.getEnabled() != 1) continue;
            if (!"ONLINE".equals(device.getOnlineStatus()) && !"FAULT".equals(device.getOnlineStatus())) continue;
            if (device.getLastSeenAt() == null) continue;
            int timeoutSec = device.getHeartbeatTimeoutSec() == null ? 30 : device.getHeartbeatTimeoutSec();
            long silentSec = Duration.between(device.getLastSeenAt(), now).getSeconds();
            if (silentSec > timeoutSec) {
                deviceService.updateOnlineStatus(
                        device,
                        "OFFLINE",
                        String.format("心跳超时离线（已超过 %ds 未上报，阈值 %ds）", silentSec, timeoutSec),
                        null
                );
                markedOffline++;
                log.info("Marked device {} OFFLINE after {}s silence", device.getDeviceCode(), silentSec);
            }
        }
        return markedOffline;
    }
}
