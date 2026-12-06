package com.smartdesk.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("ai_audit_log")
public class AiAuditLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String traceId;
    private String sessionId;
    private String userId;
    private String provider;
    private String modelName;
    private String routeReason;
    private Boolean fallbackUsed;
    private Boolean cacheHit;
    private Integer promptTokens;
    private Integer completionTokens;
    private Long ttftMs;
    private Long totalLatencyMs;
    private Boolean success;
    private String errorMessage;
    private LocalDateTime createdAt;
}
