package com.iiot.pm.modules.telemetry.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IngestResult {
    private String status; // ACCEPTED, DUPLICATE, INVALID, OUT_OF_ORDER
    private String msgId;
    private Long recordId;
    private Long ingestDelayMs;
    private boolean outOfOrder;
    private boolean alertTriggered;
    private Long alertEventId;
    private Long alertLatencyMs;
    private String detail;
}
