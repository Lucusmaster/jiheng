package com.iiot.pm.modules.report.controller;

import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.report.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    @GetMapping("/device-health")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER','SUPERVISOR','TECHNICIAN')")
    public Result<Map<String, Object>> deviceHealth(@RequestParam(defaultValue = "7") int windowDays) {
        return Result.ok(reportService.getDeviceHealthReport(windowDays));
    }
}
