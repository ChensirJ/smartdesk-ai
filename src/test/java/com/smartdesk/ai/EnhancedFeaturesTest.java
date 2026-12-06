package com.smartdesk.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.agent.AgentOrchestrator;
import com.smartdesk.ai.agent.AgentToolRegistry;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.dto.ChatRequest;
import com.smartdesk.ai.dto.ChatStreamEvent;
import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.entity.ChatMessage;
import com.smartdesk.ai.entity.ChatSession;
import com.smartdesk.ai.entity.DocumentChunk;
import com.smartdesk.ai.llm.LlmGatewayService;
import com.smartdesk.ai.llm.LlmMessage;
import com.smartdesk.ai.llm.OllamaLlmProvider;
import com.smartdesk.ai.mapper.*;
import com.smartdesk.ai.rag.QdrantClientService;
import com.smartdesk.ai.rag.QueryRewriteService;
import com.smartdesk.ai.rag.RagService;
import com.smartdesk.ai.security.AuthUser;
import com.smartdesk.ai.security.JwtTokenUtil;
import com.smartdesk.ai.service.AiMetricsRecorder;
import com.smartdesk.ai.service.ChatMemoryService;
import com.smartdesk.ai.service.RateLimitService;
import com.smartdesk.ai.service.SemanticCacheService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EnhancedFeaturesTest {

    @Mock
    private RateLimitService rateLimitService;
    @Mock
    private ChatMemoryService memoryService;
    @Mock
    private RagService ragService;
    @Mock
    private LlmGatewayService gatewayService;
    @Mock
    private SemanticCacheService semanticCacheService;
    @Mock
    private AiAuditLogMapper auditLogMapper;
    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private DocumentChunkMapper chunkMapper;
    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private OllamaLlmProvider ollamaLlmProvider;
    @Mock
    private QdrantClientService qdrantClientService;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ChatSessionMapper sessionMapper;
    @Mock
    private ChatMessageMapper messageMapper;

    @Test
    void shouldGenerateVerifyAndRejectTamperedJwt() {
        AiProperties props = new AiProperties();
        JwtTokenUtil jwtUtil = new JwtTokenUtil(props, new ObjectMapper());
        AuthUser user = AuthUser.builder()
                .username("dev")
                .displayName("张研发")
                .role("USER")
                .department("R&D")
                .build();

        String token = jwtUtil.generateToken(user);
        Optional<AuthUser> parsed = jwtUtil.parseToken(token);
        assertTrue(parsed.isPresent());
        assertEquals("dev", parsed.get().getUsername());
        assertEquals("R&D", parsed.get().getDepartment());
        assertFalse(parsed.get().isAdmin());

        // 篡改签名应校验失败
        String tampered = token.substring(0, token.length() - 3) + "xxx";
        assertTrue(jwtUtil.parseToken(tampered).isEmpty());
    }

    @Test
    void shouldRewriteFollowUpQueryUsingConversationHistory() {
        QueryRewriteService rewriteService = new QueryRewriteService();
        List<LlmMessage> history = List.of(
                LlmMessage.user("一线城市出差住宿报销标准是多少？"),
                LlmMessage.assistant("一线城市住宿上限 650 元/晚。")
        );

        String rewritten = rewriteService.rewrite("那二线城市呢？", history);
        assertTrue(rewritten.contains("一线城市出差住宿报销标准"));
        assertTrue(rewritten.contains("二线城市"));
    }

    @Test
    void shouldShortCircuitLlmWhenHotQaCacheHits() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AiMetricsRecorder recorder = new AiMetricsRecorder(registry);

        AgentOrchestrator orchestrator = new AgentOrchestrator(
                rateLimitService, memoryService, ragService, new AgentToolRegistry(List.of()),
                gatewayService, new ObjectMapper(), new QueryRewriteService(),
                semanticCacheService, recorder, auditLogMapper
        );

        when(memoryService.ensureSession(any(), anyString(), anyString(), anyString())).thenReturn("s-cache");
        when(memoryService.getRecentHistory("s-cache")).thenReturn(List.of());
        when(semanticCacheService.get(anyString(), anyString(), anyString())).thenReturn(Optional.of(
                SemanticCacheService.CachedAnswer.builder()
                        .answer("一线城市住宿上限 650 元/晚 [1]。")
                        .model("qwen3.5:4b")
                        .citations(List.of(CitationDto.builder().index(1).fileName("handbook.md").pageNumber(1).snippet("650元/晚").build()))
                        .build()
        ));

        ChatRequest req = new ChatRequest();
        req.setUserId("demo-user");
        req.setMode("RAG");
        req.setMessage("一线城市出差住宿标准");

        List<ChatStreamEvent> events = new ArrayList<>();
        orchestrator.handleStreamChat(req, events::add);

        verifyNoInteractions(gatewayService);
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.getType()) && Boolean.TRUE.equals(e.getCacheHit())));
        assertEquals(1.0, registry.counter("smartdesk_ai_cache_hits_total").count());
    }

    @Test
    void shouldEnforceDepartmentIsolationInHybridSearch() {
        RagService service = new RagService(
                documentMapper, chunkMapper, rabbitTemplate, ollamaLlmProvider, qdrantClientService, new AiProperties()
        );
        when(ollamaLlmProvider.embed(anyString())).thenReturn(List.of(0.1, 0.2));
        when(qdrantClientService.search(anyList(), anyInt(), anyDouble(), eq("FINANCE"))).thenReturn(List.of());
        when(chunkMapper.fullTextSearchByDepartment(anyString(), eq("FINANCE"), anyInt())).thenReturn(List.of(
                DocumentChunk.builder().chunkId("c-fin").docId("d-fin").fileName("finance.md")
                        .department("FINANCE").pageNumber(1).chunkIndex(0).content("财务报销规范").build()
        ));

        List<CitationDto> hits = service.hybridSearch("报销", 4, "FINANCE");

        assertEquals(1, hits.size());
        verify(qdrantClientService).search(anyList(), anyInt(), anyDouble(), eq("FINANCE"));
        verify(chunkMapper).fullTextSearchByDepartment(anyString(), eq("FINANCE"), anyInt());
    }

    @Test
    void shouldCompressLongSessionSummaryAutomatically() {
        ChatMemoryService mem = new ChatMemoryService(redisTemplate, sessionMapper, messageMapper, new ObjectMapper());
        List<ChatMessage> twelveMsgs = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelveMsgs.add(ChatMessage.builder()
                    .sessionId("s-long")
                    .role(i % 2 == 1 ? "user" : "assistant")
                    .content("第 " + i + " 条历史对话内容")
                    .build());
        }
        ChatSession session = ChatSession.builder().id(1L).sessionId("s-long").build();

        when(messageMapper.selectCount(any())).thenReturn(12L);
        when(messageMapper.selectList(any())).thenReturn(twelveMsgs);
        when(sessionMapper.selectOne(any())).thenReturn(session);

        mem.compressSummaryIfNeeded("s-long");

        verify(sessionMapper).updateById(argThat((ChatSession s) ->
                s != null && s.getSummary() != null && s.getSummary().contains("第 1 条历史对话内容")
        ));
    }

    @Test
    void shouldRecordPrometheusFeedbackAndRequestCounters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AiMetricsRecorder recorder = new AiMetricsRecorder(registry);

        recorder.recordRequest(120, false, true);
        recorder.recordPromptBlocked();
        recorder.recordFeedback(1);
        recorder.recordFeedback(-1);

        assertEquals(1.0, registry.counter("smartdesk_ai_requests_total").count());
        assertEquals(1.0, registry.counter("smartdesk_ai_fallbacks_total").count());
        assertEquals(1.0, registry.counter("smartdesk_ai_prompt_blocked_total").count());
        assertEquals(1.0, registry.counter("smartdesk_ai_feedback_total", "rating", "up").count());
        assertEquals(1.0, registry.counter("smartdesk_ai_feedback_total", "rating", "down").count());
    }
}
