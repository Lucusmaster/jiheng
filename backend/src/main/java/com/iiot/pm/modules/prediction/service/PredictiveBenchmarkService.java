package com.iiot.pm.modules.prediction.service;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * 独立样本对照评测服务（对齐「机衡」设计方案）：
 * 使用固定随机种子生成独立的四类标注运行序列（正常波动、短时尖峰、缓慢劣化、突发异常），
 * 对比「固定温度阈值法（基准：≥75℃ 持续20秒）」与「滑动窗口趋势风险评分法（创新：振动偏离+温升斜率）」，
 * 输出可复现的检出率、漏报数、误报率（次/小时）及中位预警提前量（秒）。
 */
@Service
public class PredictiveBenchmarkService {

    public Map<String, Object> runIndependentEvaluation(long seed, double fixedTempThreshold, double riskScoreThreshold) {
        double safeTempTh = fixedTempThreshold > 0 ? fixedTempThreshold : 75.0;
        double safeRiskTh = riskScoreThreshold > 0 ? riskScoreThreshold : 58.0;
        Random rng = new Random(seed);

        List<SegmentSpec> specs = List.of(
                new SegmentSpec("SEG-N01", "NORMAL", "正常运行 · 稳态轻载", 300, -1),
                new SegmentSpec("SEG-N02", "NORMAL", "正常运行 · 班次波动", 300, -1),
                new SegmentSpec("SEG-S01", "SPIKE",  "短时尖峰 · 瞬态干扰(8s)", 300, -1),
                new SegmentSpec("SEG-S02", "SPIKE",  "短时尖峰 · 负载切换(10s)", 300, -1),
                new SegmentSpec("SEG-D01", "SLOW_DEGRADATION", "缓慢劣化 · M-07 润滑失效", 600, 180),
                new SegmentSpec("SEG-D02", "SLOW_DEGRADATION", "缓慢劣化 · 轴承内圈磨损", 600, 200),
                new SegmentSpec("SEG-D03", "SLOW_DEGRADATION", "缓慢劣化 · 冷却风扇积尘", 600, 160),
                new SegmentSpec("SEG-F01", "SUDDEN_FAULT",     "突发异常 · 轴承卡滞温升", 420, 180),
                new SegmentSpec("SEG-F02", "SUDDEN_FAULT",     "突发异常 · 绕组过载急升", 420, 150)
        );

        int totalFaultSegments = 0;
        int baselineDetected = 0;
        int trendDetected = 0;
        int baselineFalsePositives = 0;
        int trendFalsePositives = 0;
        double normalHoursTotal = 0.0;

        List<Integer> bothBaselineLeads = new ArrayList<>();
        List<Integer> bothTrendLeads = new ArrayList<>();
        List<Integer> leadGains = new ArrayList<>();
        List<Map<String, Object>> segmentReports = new ArrayList<>();
        List<Map<String, Object>> showcaseCurve = new ArrayList<>();

        for (SegmentSpec spec : specs) {
            double[] temp = new double[spec.lengthSec];
            double[] vib = new double[spec.lengthSec];
            generateSeries(spec, rng, temp, vib);

            // 1. Baseline: fixed temperature >= safeTempTh for 20 consecutive seconds
            int baselineHit = -1;
            int baselineRun = 0;
            int baselineFpInSeg = 0;
            boolean baselineLatched = false;

            // 2. Trend risk score: 30s sliding window combining vibration Z-deviation + temp slope + proximity
            int trendHit = -1;
            int trendRun = 0;
            int trendFpInSeg = 0;
            boolean trendLatched = false;
            double[] riskSeries = new double[spec.lengthSec];

            for (int t = 0; t < spec.lengthSec; t++) {
                if (temp[t] >= safeTempTh) {
                    baselineRun++;
                } else {
                    baselineRun = 0;
                    if (temp[t] < safeTempTh - 5.0) baselineLatched = false;
                }
                if (baselineRun >= 20 && !baselineLatched) {
                    baselineLatched = true;
                    if (spec.faultOnsetSec < 0) {
                        baselineFpInSeg++;
                    } else if (t >= spec.faultOnsetSec && baselineHit < 0) {
                        baselineHit = t;
                    }
                }

                double risk = computeWindowRisk(temp, vib, t, safeTempTh);
                riskSeries[t] = risk;
                if (risk >= safeRiskTh) {
                    trendRun++;
                } else {
                    trendRun = 0;
                    if (risk < safeRiskTh - 12.0) trendLatched = false;
                }
                if (trendRun >= 15 && !trendLatched) {
                    trendLatched = true;
                    if (spec.faultOnsetSec < 0) {
                        trendFpInSeg++;
                    } else if (t >= spec.faultOnsetSec && trendHit < 0) {
                        trendHit = t;
                    }
                }
            }

            boolean isFault = spec.faultOnsetSec >= 0;
            if (!isFault) {
                normalHoursTotal += spec.lengthSec / 3600.0;
                baselineFalsePositives += baselineFpInSeg;
                trendFalsePositives += trendFpInSeg;
            } else {
                totalFaultSegments++;
                if (baselineHit >= 0) baselineDetected++;
                if (trendHit >= 0) trendDetected++;
                if (baselineHit >= 0 && trendHit >= 0) {
                    int baseDelay = baselineHit - spec.faultOnsetSec;
                    int trendDelay = trendHit - spec.faultOnsetSec;
                    bothBaselineLeads.add(baseDelay);
                    bothTrendLeads.add(trendDelay);
                    leadGains.add(baselineHit - trendHit);
                }
            }

            if ("SEG-D01".equals(spec.id)) {
                for (int t = 0; t < spec.lengthSec; t += 10) {
                    showcaseCurve.add(Map.of(
                            "sec", t,
                            "temperature", round2(temp[t]),
                            "vibration", round2(vib[t]),
                            "riskScore", round2(riskSeries[t])
                    ));
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("segmentId", spec.id);
            row.put("category", spec.category);
            row.put("label", spec.label);
            row.put("durationSec", spec.lengthSec);
            row.put("faultOnsetSec", isFault ? spec.faultOnsetSec : null);
            row.put("baselineTriggerSec", baselineHit >= 0 ? baselineHit : null);
            row.put("trendTriggerSec", trendHit >= 0 ? trendHit : null);
            row.put("leadGainSec", (baselineHit >= 0 && trendHit >= 0) ? (baselineHit - trendHit) : null);
            row.put("baselineFalsePositives", baselineFpInSeg);
            row.put("trendFalsePositives", trendFpInSeg);
            segmentReports.add(row);
        }

        double baselineFpRate = normalHoursTotal > 0 ? round2(baselineFalsePositives / normalHoursTotal) : 0.0;
        double trendFpRate = normalHoursTotal > 0 ? round2(trendFalsePositives / normalHoursTotal) : 0.0;

        Map<String, Object> baselineSummary = new LinkedHashMap<>();
        baselineSummary.put("name", String.format("固定温度阈值法 (≥%.1f℃ 持续20s)", safeTempTh));
        baselineSummary.put("detected", baselineDetected);
        baselineSummary.put("totalFaults", totalFaultSegments);
        baselineSummary.put("missed", totalFaultSegments - baselineDetected);
        baselineSummary.put("detectionRate", round2(baselineDetected * 100.0 / Math.max(1, totalFaultSegments)));
        baselineSummary.put("falsePositives", baselineFalsePositives);
        baselineSummary.put("falsePositivesPerHour", baselineFpRate);
        baselineSummary.put("medianResponseAfterOnsetSec", median(bothBaselineLeads));

        Map<String, Object> trendSummary = new LinkedHashMap<>();
        trendSummary.put("name", String.format("机衡趋势风险评分法 (滑窗斜率+振动偏离 ≥%.1f分 持续15s)", safeRiskTh));
        trendSummary.put("detected", trendDetected);
        trendSummary.put("totalFaults", totalFaultSegments);
        trendSummary.put("missed", totalFaultSegments - trendDetected);
        trendSummary.put("detectionRate", round2(trendDetected * 100.0 / Math.max(1, totalFaultSegments)));
        trendSummary.put("falsePositives", trendFalsePositives);
        trendSummary.put("falsePositivesPerHour", trendFpRate);
        trendSummary.put("medianResponseAfterOnsetSec", median(bothTrendLeads));
        trendSummary.put("medianLeadGainOverBaselineSec", median(leadGains));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("seed", seed);
        result.put("fixedTempThreshold", safeTempTh);
        result.put("riskScoreThreshold", safeRiskTh);
        result.put("totalSamples", specs.stream().mapToInt(s -> s.lengthSec).sum());
        result.put("normalHoursEvaluated", round2(normalHoursTotal));
        result.put("baseline", baselineSummary);
        result.put("trendModel", trendSummary);
        result.put("segments", segmentReports);
        result.put("showcaseCurve", showcaseCurve);
        result.put("methodologyNote", "使用固定随机种子独立生成 9 段标注序列（正常/短时尖峰/缓慢劣化/突发异常），冻结规则参数后在两方案上使用完全相同的误报口径进行重放对比。");
        return result;
    }

    private void generateSeries(SegmentSpec spec, Random rng, double[] temp, double[] vib) {
        for (int t = 0; t < spec.lengthSec; t++) {
            double baseT = 58.0 + Math.sin(t / 24.0) * 1.4 + (rng.nextDouble() - 0.5) * 0.8;
            double baseV = 2.0 + Math.sin(t / 19.0) * 0.18 + (rng.nextDouble() - 0.5) * 0.16;

            switch (spec.category) {
                case "SPIKE" -> {
                    // Brief 8s spike that should be filtered by debounce in both methods
                    if (t >= 140 && t < 148) {
                        baseT += 19.0;
                        baseV += 1.4;
                    }
                }
                case "SLOW_DEGRADATION" -> {
                    if (t >= spec.faultOnsetSec) {
                        int dt = t - spec.faultOnsetSec;
                        baseT += Math.min(26.0, dt * 0.095);
                        baseV += Math.min(4.6, dt * 0.022);
                    }
                }
                case "SUDDEN_FAULT" -> {
                    if (t >= spec.faultOnsetSec) {
                        int dt = t - spec.faultOnsetSec;
                        baseT += Math.min(28.0, dt * 0.38);
                        baseV += Math.min(5.2, dt * 0.075);
                    }
                }
                default -> {}
            }
            temp[t] = baseT;
            vib[t] = Math.max(0.2, baseV);
        }
    }

    private double computeWindowRisk(double[] temp, double[] vib, int t, double fixedTempTh) {
        int start = Math.max(0, t - 29);
        int n = t - start + 1;
        if (n < 6) return 10.0;

        // Temperature linear slope over 30s window
        double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;
        double vibSum = 0;
        for (int i = 0; i < n; i++) {
            double ty = temp[start + i];
            sumX += i;
            sumY += ty;
            sumXY += i * ty;
            sumX2 += (double) i * i;
            vibSum += vib[start + i];
        }
        double denom = n * sumX2 - sumX * sumX;
        double slopePerSec = denom == 0 ? 0 : (n * sumXY - sumX * sumY) / denom;
        double avgVib = vibSum / n;

        // Weighted transparent scoring (0~100):
        // 1. Positive temperature rise slope (0~38)
        double slopeScore = Math.min(38.0, Math.max(0.0, slopePerSec / 0.12) * 38.0);
        // 2. Vibration deviation above healthy baseline 2.2 mm/s (0~37)
        double vibScore = Math.min(37.0, Math.max(0.0, (avgVib - 2.35) / 2.2) * 37.0);
        // 3. Temperature proximity toward threshold (0~25)
        double proxScore = Math.min(25.0, Math.max(0.0, (temp[t] - 60.0) / Math.max(5.0, fixedTempTh - 60.0)) * 25.0);

        return Math.min(100.0, slopeScore + vibScore + proxScore);
    }

    private double median(List<Integer> nums) {
        if (nums.isEmpty()) return 0.0;
        List<Integer> copy = new ArrayList<>(nums);
        Collections.sort(copy);
        int mid = copy.size() / 2;
        if (copy.size() % 2 == 1) return copy.get(mid);
        return round2((copy.get(mid - 1) + copy.get(mid)) / 2.0);
    }

    private double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private record SegmentSpec(String id, String category, String label, int lengthSec, int faultOnsetSec) {}
}
