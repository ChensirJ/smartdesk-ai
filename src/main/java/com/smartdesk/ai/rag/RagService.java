package com.smartdesk.ai.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdesk.ai.common.PromptGuardUtil;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.config.RabbitMqConfig;
import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.entity.DocumentChunk;
import com.smartdesk.ai.entity.KnowledgeDocument;
import com.smartdesk.ai.llm.OllamaLlmProvider;
import com.smartdesk.ai.mapper.DocumentChunkMapper;
import com.smartdesk.ai.mapper.KnowledgeDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.*;

/**
 * RAG 知识库核心服务：
 * - 文件上传：SHA-256 幂等去重 + 落盘 + RabbitMQ 异步解耦
 * - 混合检索（Hybrid Search）：Qdrant 语义向量检索 + MySQL ngram 全文检索 + RRF 倒数排名融合
 * - 引用溯源：生成带 [1][2] 编号、页码、相似度得分的 CitationDto
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private final KnowledgeDocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final RabbitTemplate rabbitTemplate;
    private final OllamaLlmProvider ollamaLlmProvider;
    private final QdrantClientService qdrantClientService;
    private final AiProperties aiProperties;

    public KnowledgeDocument uploadDocument(MultipartFile file, String department) throws IOException {
        String originalName = file.getOriginalFilename() == null ? "untitled.txt" : file.getOriginalFilename();
        String fileType = extractExtension(originalName);
        if (!List.of("pdf", "md", "txt").contains(fileType)) {
            throw new IllegalArgumentException("暂仅支持 PDF / Markdown (.md) / TXT 文档");
        }

        byte[] bytes = file.getBytes();
        if ("pdf".equals(fileType) && !hasPdfMagicHeader(bytes)) {
            throw new IllegalArgumentException("非法 PDF 文件：文件头魔数校验失败");
        }
        String fileHash = sha256(bytes);

        // SHA-256 幂等去重校验
        KnowledgeDocument existing = documentMapper.selectOne(
                new LambdaQueryWrapper<KnowledgeDocument>().eq(KnowledgeDocument::getFileHash, fileHash)
        );
        if (existing != null) {
            if ("FAILED".equals(existing.getStatus())) {
                existing.setStatus("PENDING");
                documentMapper.updateById(existing);
                rabbitTemplate.convertAndSend(RabbitMqConfig.DOC_EXCHANGE, RabbitMqConfig.DOC_INGEST_ROUTING_KEY, existing.getDocId());
            }
            return existing;
        }

        String docId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Path dir = Paths.get(aiProperties.getRag().getStorageDir()).toAbsolutePath();
        Files.createDirectories(dir);
        Path target = dir.resolve(docId + "_" + originalName.replaceAll("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]", "_"));
        Files.write(target, bytes);

        KnowledgeDocument doc = KnowledgeDocument.builder()
                .docId(docId)
                .fileName(originalName)
                .fileType(fileType)
                .fileSize((long) bytes.length)
                .fileHash(fileHash)
                .storagePath(target.toString())
                .department(department == null || department.isBlank() ? "ALL" : department)
                .status("PENDING")
                .chunkCount(0)
                .build();
        documentMapper.insert(doc);

        // 发送至 RabbitMQ 异步解析入库，主线程秒级返回
        rabbitTemplate.convertAndSend(RabbitMqConfig.DOC_EXCHANGE, RabbitMqConfig.DOC_INGEST_ROUTING_KEY, docId);
        return doc;
    }

    /**
     * 混合检索（Vector + MySQL ngram Full-Text）+ RRF 融合排序
     */
    public List<CitationDto> hybridSearch(String query, int topK) {
        return hybridSearch(query, topK, "ALL");
    }

    /**
     * 带部门权限隔离的混合检索（仅召回 ALL 公共文档 + 指定部门文档）
     */
    public List<CitationDto> hybridSearch(String query, int topK, String department) {
        int limit = topK > 0 ? topK : aiProperties.getRag().getTopK();
        String dept = (department == null || department.isBlank()) ? "ALL" : department;
        Map<String, RrfCandidate> candidates = new LinkedHashMap<>();

        // 1. Qdrant 语义向量检索（带 department 过滤）
        try {
            List<Double> queryVec = ollamaLlmProvider.embed(query);
            List<QdrantClientService.SearchHit> vectorHits = "ALL".equalsIgnoreCase(dept)
                    ? qdrantClientService.search(queryVec, limit * 2, aiProperties.getRag().getMinScore())
                    : qdrantClientService.search(queryVec, limit * 2, aiProperties.getRag().getMinScore(), dept);
            for (int i = 0; i < vectorHits.size(); i++) {
                QdrantClientService.SearchHit hit = vectorHits.get(i);
                double rrf = 1.0 / (60 + i + 1);
                candidates.compute(hit.getChunkId(), (k, old) -> {
                    if (old == null) {
                        return new RrfCandidate(hit.getDocId(), hit.getFileName(), hit.getPageNumber(),
                                hit.getChunkIndex(), hit.getContent(), rrf, hit.getScore());
                    }
                    old.rrfScore += rrf;
                    return old;
                });
            }
        } catch (Exception e) {
            log.warn("向量检索降级跳过（将使用全文检索兜底）: {}", e.getMessage());
        }

        // 2. MySQL ngram 全文检索（带部门隔离）
        try {
            List<DocumentChunk> ftHits = "ALL".equalsIgnoreCase(dept)
                    ? chunkMapper.fullTextSearch(query, limit * 2)
                    : chunkMapper.fullTextSearchByDepartment(query, dept, limit * 2);
            for (int i = 0; i < ftHits.size(); i++) {
                DocumentChunk c = ftHits.get(i);
                double rrf = 1.0 / (60 + i + 1);
                candidates.compute(c.getChunkId(), (k, old) -> {
                    if (old == null) {
                        return new RrfCandidate(c.getDocId(), c.getFileName(), c.getPageNumber(),
                                c.getChunkIndex(), c.getContent(), rrf, 0.55);
                    }
                    old.rrfScore += rrf;
                    old.displayScore = Math.min(0.99, old.displayScore + 0.12);
                    return old;
                });
            }
        } catch (Exception e) {
            log.debug("MySQL 全文检索跳过: {}", e.getMessage());
        }

        // 3. 按 RRF 综合得分倒序排列，构建引用溯源对象
        List<RrfCandidate> ranked = candidates.values().stream()
                .sorted((a, b) -> Double.compare(b.rrfScore, a.rrfScore))
                .limit(limit)
                .toList();

        List<CitationDto> citations = new ArrayList<>();
        for (int i = 0; i < ranked.size(); i++) {
            RrfCandidate c = ranked.get(i);
            citations.add(CitationDto.builder()
                    .index(i + 1)
                    .docId(c.docId)
                    .fileName(c.fileName)
                    .pageNumber(c.pageNumber)
                    .chunkIndex(c.chunkIndex)
                    .score(Math.round(c.displayScore * 1000.0) / 1000.0)
                    .snippet(c.content)
                    .build());
        }
        return citations;
    }

    public String buildRagContextPrompt(List<CitationDto> citations) {
        if (citations == null || citations.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<knowledge_context>\n");
        for (CitationDto c : citations) {
            sb.append("[").append(c.getIndex()).append("] 来源：《")
                    .append(c.getFileName()).append("》第 ").append(c.getPageNumber()).append(" 页\n")
                    .append(PromptGuardUtil.sanitizeRetrievedSnippet(c.getSnippet())).append("\n\n");
        }
        sb.append("</knowledge_context>");
        return sb.toString();
    }

    public List<KnowledgeDocument> listDocuments() {
        return documentMapper.selectList(
                new LambdaQueryWrapper<KnowledgeDocument>().orderByDesc(KnowledgeDocument::getCreatedAt)
        );
    }

    public List<DocumentChunk> listDocumentChunks(String docId) {
        return chunkMapper.selectList(
                new LambdaQueryWrapper<DocumentChunk>()
                        .eq(DocumentChunk::getDocId, docId)
                        .orderByAsc(DocumentChunk::getChunkIndex)
        );
    }

    public void deleteDocument(String docId) {
        KnowledgeDocument doc = documentMapper.selectOne(
                new LambdaQueryWrapper<KnowledgeDocument>().eq(KnowledgeDocument::getDocId, docId)
        );
        if (doc == null) {
            return;
        }
        qdrantClientService.deleteByDocId(docId);
        chunkMapper.delete(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocId, docId));
        documentMapper.deleteById(doc.getId());
        try {
            Files.deleteIfExists(Paths.get(doc.getStoragePath()));
        } catch (IOException ignored) {
        }
    }

    private boolean hasPdfMagicHeader(byte[] bytes) {
        return bytes != null && bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    private String extractExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot + 1).toLowerCase() : "";
    }

    private String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static class RrfCandidate {
        String docId;
        String fileName;
        int pageNumber;
        int chunkIndex;
        String content;
        double rrfScore;
        double displayScore;

        RrfCandidate(String docId, String fileName, int pageNumber, int chunkIndex,
                     String content, double rrfScore, double displayScore) {
            this.docId = docId;
            this.fileName = fileName;
            this.pageNumber = pageNumber;
            this.chunkIndex = chunkIndex;
            this.content = content;
            this.rrfScore = rrfScore;
            this.displayScore = displayScore;
        }
    }
}
