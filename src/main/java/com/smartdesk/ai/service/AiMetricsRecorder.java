package com.smartdesk.ai.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Micrometer / Prometheus 云原生指标采集器（暴露于 /actuator/prometheus）
 */
@Component
public class AiMetricsRecorder {

    private final Counter totalRequests;
    private final Counter cacheHits;
    private final Counter fallbacks;
    private final Counter promptBlocked;
    private final Counter positiveFeedback;
    private final Counter negativeFeedback;
    private final Timer ttftTimer;

    public AiMetricsRecorder(MeterRegistry registry) {
        this.totalRequests = Counter.builder("smartdesk_ai_requests_total")
                .description("Total AI chat requests").register(registry);
        this.cacheHits = Counter.builder("smartdesk_ai_cache_hits_total")
                .description("Total hot Q&A Redis cache hits").register(registry);
        this.fallbacks = Counter.builder("smartdesk_ai_fallbacks_total")
                .description("Total cloud-to-local fallback executions").register(registry);
        this.promptBlocked = Counter.builder("smartdesk_ai_prompt_blocked_total")
                .description("Total requests blocked by prompt injection guard").register(registry);
        this.positiveFeedback = Counter.builder("smartdesk_ai_feedback_total")
                .tag("rating", "up").description("Positive user feedback").register(registry);
        this.negativeFeedback = Counter.builder("smartdesk_ai_feedback_total")
                .tag("rating", "down").description("Negative user feedback (Bad Cases)").register(registry);
        this.ttftTimer = Timer.builder("smartdesk_ai_ttft_seconds")
                .description("Time to first token latency").register(registry);
    }

    public void recordRequest(long ttftMs, boolean cacheHit, boolean fallback) {
        totalRequests.increment();
        if (cacheHit) {
            cacheHits.increment();
        }
        if (fallback) {
            fallbacks.increment();
        }
        if (ttftMs >= 0) {
            ttftTimer.record(ttftMs, TimeUnit.MILLISECONDS);
        }
    }

    public void recordPromptBlocked() {
        promptBlocked.increment();
    }

    public void recordFeedback(int rating) {
        if (rating >= 0) {
            positiveFeedback.increment();
        } else {
            negativeFeedback.increment();
        }
    }
}
