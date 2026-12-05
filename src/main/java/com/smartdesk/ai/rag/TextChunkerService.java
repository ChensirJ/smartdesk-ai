package com.smartdesk.ai.rag;

import com.smartdesk.ai.config.AiProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 段落优先 + 滑动窗口重叠切片器
 * 针对本地 qwen3.5:4b 优化切片粒度（默认 420 字 + 80 字重叠），兼顾语义完整性与检索精度
 */
@Service
@RequiredArgsConstructor
public class TextChunkerService {

    private final AiProperties aiProperties;

    @Data
    @AllArgsConstructor
    public static class TextChunk {
        private int chunkIndex;
        private int pageNumber;
        private String content;
    }

    public List<TextChunk> chunk(List<DocumentParserService.PageContent> pages) {
        int chunkSize = aiProperties.getRag().getChunkSize();
        int overlap = aiProperties.getRag().getChunkOverlap();
        List<TextChunk> chunks = new ArrayList<>();
        int index = 0;

        for (DocumentParserService.PageContent page : pages) {
            String normalized = page.getText().replace("\r\n", "\n").trim();
            if (normalized.isEmpty()) {
                continue;
            }
            String[] paragraphs = normalized.split("\\n{2,}");
            StringBuilder buffer = new StringBuilder();

            for (String rawPara : paragraphs) {
                String para = rawPara.trim();
                if (para.isEmpty()) {
                    continue;
                }
                if (buffer.length() + para.length() + 1 <= chunkSize) {
                    if (!buffer.isEmpty()) {
                        buffer.append("\n");
                    }
                    buffer.append(para);
                } else {
                    if (!buffer.isEmpty()) {
                        chunks.add(new TextChunk(index++, page.getPageNumber(), buffer.toString()));
                        String tail = extractOverlap(buffer.toString(), overlap);
                        buffer = new StringBuilder(tail);
                    }
                    // 若单段落超过 chunkSize，则按滑动窗口切分
                    if (para.length() > chunkSize) {
                        int start = 0;
                        while (start < para.length()) {
                            int end = Math.min(start + chunkSize, para.length());
                            String slice = para.substring(start, end);
                            chunks.add(new TextChunk(index++, page.getPageNumber(), slice));
                            if (end >= para.length()) {
                                break;
                            }
                            start = Math.max(start + 1, end - overlap);
                        }
                        buffer = new StringBuilder();
                    } else {
                        if (!buffer.isEmpty()) {
                            buffer.append("\n");
                        }
                        buffer.append(para);
                    }
                }
            }
            if (!buffer.isEmpty()) {
                chunks.add(new TextChunk(index++, page.getPageNumber(), buffer.toString()));
            }
        }
        return chunks;
    }

    private String extractOverlap(String text, int overlap) {
        if (overlap <= 0 || text.length() <= overlap) {
            return "";
        }
        return text.substring(text.length() - overlap);
    }
}
