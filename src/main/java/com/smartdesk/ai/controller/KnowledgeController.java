package com.smartdesk.ai.controller;

import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.entity.DocumentChunk;
import com.smartdesk.ai.entity.KnowledgeDocument;
import com.smartdesk.ai.rag.RagService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
@Tag(name = "RAG 知识库管理接口")
public class KnowledgeController {

    private final RagService ragService;

    @Operation(summary = "上传文档（SHA-256 幂等去重 + RabbitMQ 异步切片入库）")
    @PostMapping("/upload")
    public ApiResponse<KnowledgeDocument> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "ALL") String department) throws IOException {
        return ApiResponse.ok(ragService.uploadDocument(file, department));
    }

    @Operation(summary = "查询知识库文档列表及异步解析状态")
    @GetMapping("/documents")
    public ApiResponse<List<KnowledgeDocument>> listDocuments() {
        return ApiResponse.ok(ragService.listDocuments());
    }

    @Operation(summary = "查询指定文档的切片详情")
    @GetMapping("/documents/{docId}/chunks")
    public ApiResponse<List<DocumentChunk>> listDocumentChunks(@PathVariable String docId) {
        return ApiResponse.ok(ragService.listDocumentChunks(docId));
    }

    @Operation(summary = "删除文档（同步清理 MySQL 切片、Qdrant 向量与本地文件）")
    @DeleteMapping("/documents/{docId}")
    public ApiResponse<Void> deleteDocument(@PathVariable String docId) {
        ragService.deleteDocument(docId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "混合检索调试接口（Qdrant 向量 + MySQL 全文 + RRF 融合）")
    @GetMapping("/search")
    public ApiResponse<List<CitationDto>> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "4") int topK) {
        return ApiResponse.ok(ragService.hybridSearch(query, topK));
    }
}
