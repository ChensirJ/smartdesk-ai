package com.smartdesk.ai.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.rabbitmq.client.Channel;
import com.smartdesk.ai.config.RabbitMqConfig;
import com.smartdesk.ai.entity.DocumentChunk;
import com.smartdesk.ai.entity.KnowledgeDocument;
import com.smartdesk.ai.llm.OllamaLlmProvider;
import com.smartdesk.ai.mapper.DocumentChunkMapper;
import com.smartdesk.ai.mapper.KnowledgeDocumentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * RabbitMQ 文档异步解析消费者：
 * 流程：拉取 docId -> 幂等校验 -> PDF/MD 解析 -> 滑动窗口切片 -> Ollama 向量化 -> 写入 MySQL + Qdrant -> 手动 ACK
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentIngestConsumer {

    private final KnowledgeDocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final DocumentParserService parserService;
    private final TextChunkerService chunkerService;
    private final OllamaLlmProvider ollamaLlmProvider;
    private final QdrantClientService qdrantClientService;

    @RabbitListener(queues = RabbitMqConfig.DOC_INGEST_QUEUE)
    public void onDocumentIngest(String docId, Channel channel, Message message) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        log.info("收到异步文档解析任务: docId={}", docId);

        KnowledgeDocument doc = documentMapper.selectOne(
                new LambdaQueryWrapper<KnowledgeDocument>().eq(KnowledgeDocument::getDocId, docId)
        );
        if (doc == null || "COMPLETED".equals(doc.getStatus())) {
            channel.basicAck(deliveryTag, false);
            return;
        }

        try {
            doc.setStatus("PROCESSING");
            doc.setErrorMessage(null);
            documentMapper.updateById(doc);

            File file = new File(doc.getStoragePath());
            if (!file.exists()) {
                throw new IllegalStateException("本地文档文件不存在: " + doc.getStoragePath());
            }

            // 1. 解析文档（保留页码）
            List<DocumentParserService.PageContent> pages = parserService.parse(file, doc.getFileType());
            // 2. 段落+重叠切片
            List<TextChunkerService.TextChunk> chunks = chunkerService.chunk(pages);
            if (chunks.isEmpty()) {
                throw new IllegalStateException("未从文档中提取到有效文本内容");
            }

            // 清理旧切片（支持幂等重跑）
            chunkMapper.delete(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocId, docId));
            qdrantClientService.deleteByDocId(docId);

            // 3. 向量化并双写 MySQL（支撑全文检索）+ Qdrant（支撑语义向量检索）
            for (TextChunkerService.TextChunk c : chunks) {
                String chunkId = UUID.randomUUID().toString();
                List<Double> vector = ollamaLlmProvider.embed(c.getContent());

                DocumentChunk entity = DocumentChunk.builder()
                        .chunkId(chunkId)
                        .docId(docId)
                        .fileName(doc.getFileName())
                        .department(doc.getDepartment() == null ? "ALL" : doc.getDepartment())
                        .chunkIndex(c.getChunkIndex())
                        .pageNumber(c.getPageNumber())
                        .content(c.getContent())
                        .tokenEstimate(Math.max(1, c.getContent().length() / 2))
                        .build();
                chunkMapper.insert(entity);

                qdrantClientService.upsertPoint(chunkId, vector, Map.of(
                        "docId", docId,
                        "fileName", doc.getFileName(),
                        "pageNumber", c.getPageNumber(),
                        "chunkIndex", c.getChunkIndex(),
                        "department", doc.getDepartment(),
                        "content", c.getContent()
                ));
            }

            doc.setStatus("COMPLETED");
            doc.setChunkCount(chunks.size());
            documentMapper.updateById(doc);
            log.info("文档解析入库完成: docId={}, fileName={}, chunks={}", docId, doc.getFileName(), chunks.size());
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("文档异步入库失败: docId={}", docId, ex);
            doc.setStatus("FAILED");
            String msg = ex.getMessage() == null ? "未知解析异常" : ex.getMessage();
            doc.setErrorMessage(msg.length() > 480 ? msg.substring(0, 480) : msg);
            documentMapper.updateById(doc);
            // 拒绝且不重回队列，转入死信队列 DLQ 便于人工排查
            channel.basicNack(deliveryTag, false, false);
        }
    }
}
