package com.smartdesk.ai;

import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.entity.DocumentChunk;
import com.smartdesk.ai.llm.OllamaLlmProvider;
import com.smartdesk.ai.mapper.DocumentChunkMapper;
import com.smartdesk.ai.mapper.KnowledgeDocumentMapper;
import com.smartdesk.ai.rag.QdrantClientService;
import com.smartdesk.ai.rag.RagService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagServiceTest {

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

    private RagService ragService;

    @BeforeEach
    void setUp() {
        AiProperties props = new AiProperties();
        ragService = new RagService(
                documentMapper, chunkMapper, rabbitTemplate, ollamaLlmProvider, qdrantClientService, props
        );
    }

    @Test
    void shouldBoostOverlapChunkToTopViaRrfFusion() {
        when(ollamaLlmProvider.embed(anyString())).thenReturn(List.of(0.1, 0.2, 0.3));
        when(qdrantClientService.search(anyList(), anyInt(), anyDouble())).thenReturn(List.of(
                QdrantClientService.SearchHit.builder()
                        .chunkId("c-vec-only").docId("d1").fileName("handbook.md")
                        .pageNumber(1).chunkIndex(0).content("仅向量命中的片段").score(0.82).build(),
                QdrantClientService.SearchHit.builder()
                        .chunkId("c-both").docId("d1").fileName("handbook.md")
                        .pageNumber(2).chunkIndex(1).content("向量与全文双命中的核心报销标准").score(0.75).build()
        ));
        when(chunkMapper.fullTextSearch(anyString(), anyInt())).thenReturn(List.of(
                DocumentChunk.builder()
                        .chunkId("c-both").docId("d1").fileName("handbook.md")
                        .pageNumber(2).chunkIndex(1).content("向量与全文双命中的核心报销标准").build(),
                DocumentChunk.builder()
                        .chunkId("c-ft-only").docId("d1").fileName("handbook.md")
                        .pageNumber(3).chunkIndex(2).content("仅全文命中的片段").build()
        ));

        List<CitationDto> results = ragService.hybridSearch("报销标准", 3);

        assertEquals(3, results.size());
        // c-both 在两路检索中都命中，RRF 融合得分最高，应排在第一位
        assertEquals(2, results.get(0).getPageNumber());
        assertEquals(1, results.get(0).getIndex());
        assertTrue(results.get(0).getSnippet().contains("核心报销标准"));
    }

    @Test
    void shouldFallbackToFullTextSearchWhenVectorSearchFails() {
        when(ollamaLlmProvider.embed(anyString())).thenThrow(new RuntimeException("ollama offline"));
        when(chunkMapper.fullTextSearch(anyString(), anyInt())).thenReturn(List.of(
                DocumentChunk.builder()
                        .chunkId("c1").docId("d1").fileName("vpn.md")
                        .pageNumber(1).chunkIndex(0).content("VPN 证书信任配置").build()
        ));

        List<CitationDto> results = ragService.hybridSearch("VPN", 4);

        assertEquals(1, results.size());
        assertEquals("vpn.md", results.get(0).getFileName());
    }

    @Test
    void shouldRejectUnsupportedFileExtension() {
        MockMultipartFile exeFile = new MockMultipartFile(
                "file", "malware.exe", "application/octet-stream", "test".getBytes()
        );
        assertThrows(IllegalArgumentException.class, () -> ragService.uploadDocument(exeFile, "ALL"));
    }

    @Test
    void shouldRejectFakePdfWithInvalidMagicBytes() {
        MockMultipartFile fakePdf = new MockMultipartFile(
                "file", "fake.pdf", "application/pdf", "not-a-real-pdf-binary".getBytes()
        );
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> ragService.uploadDocument(fakePdf, "ALL")
        );
        assertTrue(ex.getMessage().contains("魔数校验"));
    }
}
