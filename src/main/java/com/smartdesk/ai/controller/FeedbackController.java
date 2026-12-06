package com.smartdesk.ai.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.entity.ChatFeedback;
import com.smartdesk.ai.mapper.ChatFeedbackMapper;
import com.smartdesk.ai.security.AuthContext;
import com.smartdesk.ai.service.AiMetricsRecorder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/feedback")
@RequiredArgsConstructor
@Tag(name = "对话反馈与 Bad Case 收集接口")
public class FeedbackController {

    private final ChatFeedbackMapper feedbackMapper;
    private final AiMetricsRecorder metricsRecorder;

    @Data
    public static class FeedbackRequest {
        @NotBlank(message = "traceId 不能为空")
        private String traceId;
        private String sessionId;
        @NotNull(message = "rating 不能为空")
        private Integer rating; // 1 = 有用, -1 = 无用
        private String reason;
        private String question;
        private String answer;
        private String modelUsed;
    }

    @Operation(summary = "提交回答点赞或点踩（Bad Case）反馈")
    @PostMapping
    public ApiResponse<ChatFeedback> submit(@RequestBody FeedbackRequest req) {
        int rating = req.getRating() != null && req.getRating() < 0 ? -1 : 1;
        ChatFeedback entity = ChatFeedback.builder()
                .traceId(req.getTraceId())
                .sessionId(req.getSessionId())
                .userId(AuthContext.username())
                .rating(rating)
                .reason(req.getReason())
                .question(req.getQuestion())
                .answer(req.getAnswer())
                .modelUsed(req.getModelUsed())
                .build();
        feedbackMapper.insert(entity);
        metricsRecorder.recordFeedback(rating);
        return ApiResponse.ok(entity);
    }

    @Operation(summary = "查询近期点踩 Bad Case 列表，用于 RAG 与 Prompt 持续调优")
    @GetMapping("/bad-cases")
    public ApiResponse<List<ChatFeedback>> listBadCases() {
        List<ChatFeedback> list = feedbackMapper.selectList(
                new LambdaQueryWrapper<ChatFeedback>()
                        .eq(ChatFeedback::getRating, -1)
                        .orderByDesc(ChatFeedback::getCreatedAt)
                        .last("LIMIT 30")
        );
        return ApiResponse.ok(list);
    }
}
