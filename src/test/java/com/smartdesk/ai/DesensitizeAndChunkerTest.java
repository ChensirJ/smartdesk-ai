package com.smartdesk.ai;

import com.smartdesk.ai.common.DesensitizeUtil;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.rag.DocumentParserService;
import com.smartdesk.ai.rag.TextChunkerService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DesensitizeAndChunkerTest {

    @Test
    void shouldMaskSensitiveInfoAndDetectPrivacyKeywords() {
        String raw = "我的手机号是13812345678，邮箱是zhangsan@company.com，想查询我的薪资明细";
        String masked = DesensitizeUtil.mask(raw);

        assertTrue(masked.contains("138****5678"));
        assertTrue(masked.contains("zh***@company.com"));
        assertTrue(DesensitizeUtil.containsSensitiveKeywords(raw));
    }

    @Test
    void shouldChunkLongDocumentWithOverlapAndPreservePageNumber() {
        AiProperties props = new AiProperties();
        props.getRag().setChunkSize(100);
        props.getRag().setChunkOverlap(20);

        TextChunkerService chunker = new TextChunkerService(props);
        String longParagraph = "这是一段用于测试滑动窗口切片的企业文档内容。".repeat(12);
        List<TextChunkerService.TextChunk> chunks = chunker.chunk(
                List.of(new DocumentParserService.PageContent(2, longParagraph))
        );

        assertTrue(chunks.size() >= 2);
        assertEquals(2, chunks.get(0).getPageNumber());
        assertEquals(0, chunks.get(0).getChunkIndex());
    }
}
