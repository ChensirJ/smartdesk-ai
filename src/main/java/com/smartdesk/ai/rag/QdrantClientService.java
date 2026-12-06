package com.smartdesk.ai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.config.AiProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.*;

/**
 * 轻量级 Qdrant 向量数据库 REST 客户端
 * 特点：根据本地 Embedding 模型维度自动建表（Collection），支持批量 Upsert、余弦相似度检索、按 docId 级联删除
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QdrantClientService {

    private final WebClient webClient;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    @Data
    @Builder
    @AllArgsConstructor
    public static class SearchHit {
        private String chunkId;
        private String docId;
        private String fileName;
        private int pageNumber;
        private int chunkIndex;
        private String content;
        private double score;
    }

    public void ensureCollection(int vectorSize) {
        String baseUrl = aiProperties.getRag().getQdrantUrl();
        String collection = aiProperties.getRag().getCollectionName();
        try {
            webClient.get()
                    .uri(baseUrl + "/collections/" + collection)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(5))
                    .block();
            return;
        } catch (WebClientResponseException.NotFound ignored) {
            // 集合不存在，创建新集合
        } catch (Exception e) {
            log.warn("检查 Qdrant Collection 失败: {}", e.getMessage());
        }

        Map<String, Object> body = Map.of(
                "vectors", Map.of(
                        "size", vectorSize,
                        "distance", "Cosine"
                )
        );
        webClient.put()
                .uri(baseUrl + "/collections/" + collection)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(10))
                .block();
        log.info("已自动创建 Qdrant 向量集合: {} (dim={})", collection, vectorSize);
    }

    public void upsertPoint(String chunkId, List<Double> vector, Map<String, Object> payload) {
        ensureCollection(vector.size());
        String baseUrl = aiProperties.getRag().getQdrantUrl();
        String collection = aiProperties.getRag().getCollectionName();

        Map<String, Object> point = Map.of(
                "id", chunkId,
                "vector", vector,
                "payload", payload
        );
        Map<String, Object> body = Map.of("points", List.of(point));

        webClient.put()
                .uri(baseUrl + "/collections/" + collection + "/points?wait=true")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(15))
                .block();
    }

    public List<SearchHit> search(List<Double> queryVector, int limit, double minScore) {
        return search(queryVector, limit, minScore, "ALL");
    }

    public List<SearchHit> search(List<Double> queryVector, int limit, double minScore, String department) {
        String baseUrl = aiProperties.getRag().getQdrantUrl();
        String collection = aiProperties.getRag().getCollectionName();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("vector", queryVector);
        body.put("limit", limit);
        body.put("with_payload", true);
        body.put("score_threshold", minScore);
        // 部门级权限隔离：非 ALL 部门仅允许召回 ALL 公共文档 + 本部门文档
        if (department != null && !department.isBlank() && !"ALL".equalsIgnoreCase(department)) {
            body.put("filter", Map.of(
                    "should", List.of(
                            Map.of("key", "department", "match", Map.of("value", "ALL")),
                            Map.of("key", "department", "match", Map.of("value", department))
                    )
            ));
        }

        try {
            String raw = webClient.post()
                    .uri(baseUrl + "/collections/" + collection + "/points/search")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(10))
                    .block();

            JsonNode root = objectMapper.readTree(raw);
            JsonNode results = root.path("result");
            List<SearchHit> hits = new ArrayList<>();
            if (results.isArray()) {
                for (JsonNode item : results) {
                    JsonNode p = item.path("payload");
                    hits.add(SearchHit.builder()
                            .chunkId(item.path("id").asText())
                            .docId(p.path("docId").asText(""))
                            .fileName(p.path("fileName").asText(""))
                            .pageNumber(p.path("pageNumber").asInt(1))
                            .chunkIndex(p.path("chunkIndex").asInt(0))
                            .content(p.path("content").asText(""))
                            .score(item.path("score").asDouble(0.0))
                            .build());
                }
            }
            return hits;
        } catch (WebClientResponseException.NotFound e) {
            log.info("Qdrant 集合尚未初始化（暂无入库文档）");
            return Collections.emptyList();
        } catch (Exception e) {
            log.warn("Qdrant 向量检索异常，将自动回退至 MySQL 全文检索: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public void deleteByDocId(String docId) {
        String baseUrl = aiProperties.getRag().getQdrantUrl();
        String collection = aiProperties.getRag().getCollectionName();
        Map<String, Object> body = Map.of(
                "filter", Map.of(
                        "must", List.of(
                                Map.of("key", "docId", "match", Map.of("value", docId))
                        )
                )
        );
        try {
            webClient.post()
                    .uri(baseUrl + "/collections/" + collection + "/points/delete?wait=true")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(10))
                    .block();
        } catch (WebClientResponseException.NotFound ignored) {
            log.debug("Qdrant 集合尚未创建，跳过删除旧向量 docId={}", docId);
        } catch (Exception e) {
            log.warn("删除 Qdrant 文档向量失败 docId={}: {}", docId, e.getMessage());
        }
    }
}
