package com.smartdesk.ai;

import com.smartdesk.ai.common.DesensitizeUtil;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.llm.*;
import com.smartdesk.ai.mapper.AiAuditLogMapper;
import com.smartdesk.ai.rag.DocumentParserService;
import com.smartdesk.ai.rag.TextChunkerService;
import com.smartdesk.ai.service.RateLimitService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * 核心链路并发与性能基准测试（基于 Java 21 虚拟线程）：
 * 1. 数据脱敏高并发吞吐量（10,000 次并发调用）
 * 2. 大文本滑动窗口切片耗时（50KB 文档并发切片）
 * 3. 多模型 AI 网关路由与熔断器并发线程安全压测（1,000 虚拟线程并发）
 */
class PerformanceBenchmarkTest {

    @Test
    void benchmarkDesensitizeThroughput() throws Exception {
        int totalOps = 10_000;
        String sample = "员工张三手机号13812345678，邮箱zhangsan@company.com，身份证320102199901011234，银行卡6222021234567890123";

        long startNs = System.nanoTime();
        List<Long> latenciesUs = runConcurrent(totalOps, () -> {
            long t0 = System.nanoTime();
            String masked = DesensitizeUtil.mask(sample);
            assertTrue(masked.contains("138****5678"));
            return (System.nanoTime() - t0) / 1_000;
        });
        long elapsedMs = Math.max(1, (System.nanoTime() - startNs) / 1_000_000);
        printReport("DesensitizeUtil.mask", totalOps, elapsedMs, latenciesUs);

        assertTrue(elapsedMs < 5_000, "10,000 次并发脱敏应在 5s 内完成");
    }

    @Test
    void benchmarkTextChunkerLargeDocument() throws Exception {
        AiProperties props = new AiProperties();
        props.getRag().setChunkSize(420);
        props.getRag().setChunkOverlap(80);
        TextChunkerService chunker = new TextChunkerService(props);

        String paragraph = "企业内部知识库规范与操作流程说明：员工出差住宿报销与 VPN 证书排查步骤如下。".repeat(8);
        String largeDoc = (paragraph + "\n\n").repeat(60); // ~50KB 文本
        List<DocumentParserService.PageContent> pages = List.of(
                new DocumentParserService.PageContent(1, largeDoc)
        );

        int iterations = 100;
        long startNs = System.nanoTime();
        List<Long> latenciesUs = runConcurrent(iterations, () -> {
            long t0 = System.nanoTime();
            List<TextChunkerService.TextChunk> chunks = chunker.chunk(pages);
            assertTrue(chunks.size() > 10);
            return (System.nanoTime() - t0) / 1_000;
        });
        long elapsedMs = Math.max(1, (System.nanoTime() - startNs) / 1_000_000);
        printReport("TextChunkerService.chunk (~50KB)", iterations, elapsedMs, latenciesUs);

        assertTrue(elapsedMs < 5_000, "100 次 50KB 文档并发切片应在 5s 内完成");
    }

    @Test
    void benchmarkGatewayConcurrentRoutingAndCircuitBreaker() throws Exception {
        OllamaLlmProvider ollama = Mockito.mock(OllamaLlmProvider.class);
        OpenAiLlmProvider cloud = Mockito.mock(OpenAiLlmProvider.class);
        RateLimitService rateLimit = Mockito.mock(RateLimitService.class);
        AiAuditLogMapper auditMapper = Mockito.mock(AiAuditLogMapper.class);

        when(ollama.modelName()).thenReturn("qwen3.5:4b");
        when(ollama.providerName()).thenReturn("ollama");
        when(ollama.chat(anyList(), any())).thenReturn(LlmResponse.builder()
                .content("ok").provider("ollama").model("qwen3.5:4b").promptTokens(10).completionTokens(5).build());
        when(cloud.isAvailable()).thenReturn(true);
        when(cloud.chat(anyList(), any())).thenThrow(new RuntimeException("simulated cloud outage"));

        AiProperties props = new AiProperties();
        props.setDefaultRoute("cloud");
        props.getCircuitBreaker().setFailureThreshold(3);
        props.getCircuitBreaker().setOpenSeconds(60);

        LlmGatewayService gateway = new LlmGatewayService(ollama, cloud, props, rateLimit, auditMapper);

        int concurrency = 500;
        long startNs = System.nanoTime();
        List<Long> latenciesUs = runConcurrent(concurrency, () -> {
            long t0 = System.nanoTime();
            LlmGatewayService.GatewayResult res = gateway.chatWithTools(
                    "bench-user", "bench-sess", "CLOUD",
                    List.of(LlmMessage.user("并发降级压测请求")),
                    List.of()
            );
            assertEquals("ollama", res.getResponse().getProvider());
            return (System.nanoTime() - t0) / 1_000;
        });
        long elapsedMs = Math.max(1, (System.nanoTime() - startNs) / 1_000_000);
        printReport("LlmGatewayService concurrent fallback", concurrency, elapsedMs, latenciesUs);

        assertTrue(gateway.isCloudCircuitOpen(), "高并发云端异常后熔断器应处于打开状态");
        assertTrue(elapsedMs < 5_000, "500 并发虚拟线程路由与熔断应在 5s 内完成");
    }

    private List<Long> runConcurrent(int count, Callable<Long> task) throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Long>> futures = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                futures.add(executor.submit(task));
            }
            List<Long> latencies = new ArrayList<>(count);
            for (Future<Long> f : futures) {
                latencies.add(f.get());
            }
            return latencies;
        }
    }

    private void printReport(String name, int ops, long elapsedMs, List<Long> latenciesUs) {
        Collections.sort(latenciesUs);
        long p50 = percentile(latenciesUs, 0.50);
        long p95 = percentile(latenciesUs, 0.95);
        long p99 = percentile(latenciesUs, 0.99);
        double qps = (ops * 1000.0) / elapsedMs;
        System.out.printf("[BENCH] %-38s | ops=%6d | elapsed=%4dms | throughput=%10.1f ops/s | P50=%4dus | P95=%4dus | P99=%4dus%n",
                name, ops, elapsedMs, qps, p50, p95, p99);
    }

    private long percentile(List<Long> sorted, double p) {
        int idx = Math.min(sorted.size() - 1, Math.max(0, (int) Math.ceil(sorted.size() * p) - 1));
        return sorted.get(idx);
    }
}
