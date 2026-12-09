package com.iiot.pm.modules.prediction.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("model_prediction")
public class ModelPrediction {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deviceId;
    private String algorithmVersion;
    private BigDecimal riskScore;
    private String riskLevel; // LOW, MEDIUM, HIGH
    private Integer windowMinutes;
    private String explainableFactors; // JSON
    private String recommendation;
    private String reviewStatus; // UNREVIEWED, CONFIRMED, DISMISSED
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private LocalDateTime predictedAt;
}
