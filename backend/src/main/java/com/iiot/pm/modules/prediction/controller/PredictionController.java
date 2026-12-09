package com.iiot.pm.modules.prediction.controller;

import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.prediction.entity.ModelPrediction;
import com.iiot.pm.modules.prediction.service.PredictiveBenchmarkService;
import com.iiot.pm.modules.prediction.service.PredictiveMaintenanceService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/predictions")
@RequiredArgsConstructor
public class PredictionController {

    private final PredictiveMaintenanceService predictionService;
    private final PredictiveBenchmarkService benchmarkService;

    @GetMapping
    public Result<List<ModelPrediction>> list(@RequestParam(required = false) Long deviceId) {
        return Result.ok(predictionService.listLatestPredictions(deviceId));
    }

    @PostMapping("/benchmark-eval")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER','SUPERVISOR')")
    public Result<Map<String, Object>> benchmarkEval(
            @RequestParam(defaultValue = "20260401") long seed,
            @RequestParam(defaultValue = "75.0") double fixedTempThreshold,
            @RequestParam(defaultValue = "58.0") double riskScoreThreshold) {
        return Result.ok("独立样本对照评测完成", benchmarkService.runIndependentEvaluation(seed, fixedTempThreshold, riskScoreThreshold));
    }

    @PostMapping("/{deviceId}/evaluate")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<ModelPrediction> evaluate(
            @PathVariable Long deviceId,
            @RequestParam(defaultValue = "15") int windowMinutes) {
        return Result.ok("预测评估完成（结果仅供参考，请人工复核）", predictionService.evaluateDevice(deviceId, windowMinutes));
    }

    @PostMapping("/evaluate-all")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<List<ModelPrediction>> evaluateAll(@RequestParam(defaultValue = "15") int windowMinutes) {
        return Result.ok(predictionService.evaluateAllDevices(windowMinutes));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<ModelPrediction> review(@PathVariable Long id, @RequestBody ReviewRequest req) {
        return Result.ok("复核状态已保存", predictionService.reviewPrediction(id, req.getReviewStatus()));
    }

    @Data
    public static class ReviewRequest {
        private String reviewStatus; // CONFIRMED or DISMISSED
    }
}
