package com.smartdesk.ai.controller;

import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.dto.MetricsOverviewDto;
import com.smartdesk.ai.service.MetricsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/metrics")
@RequiredArgsConstructor
@Tag(name = "AI 网关可观测与审计监控接口")
public class MetricsController {

    private final MetricsService metricsService;

    @Operation(summary = "获取 AI 网关实时指标（TTFT、成功率、降级率、Token 消耗与审计明细）")
    @GetMapping("/overview")
    public ApiResponse<MetricsOverviewDto> overview() {
        return ApiResponse.ok(metricsService.getOverview());
    }
}
