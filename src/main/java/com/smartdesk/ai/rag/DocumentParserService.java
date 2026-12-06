package com.smartdesk.ai.rag;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 多格式文档解析器（支持 PDF 按页解析、Markdown、TXT）
 * 保留页码信息以支撑页码级引用溯源
 */
@Slf4j
@Service
public class DocumentParserService {

    private static final int MAX_PDF_PAGES = 200;

    @Data
    @AllArgsConstructor
    public static class PageContent {
        private int pageNumber;
        private String text;
    }

    public List<PageContent> parse(File file, String fileType) throws IOException {
        if ("pdf".equalsIgnoreCase(fileType)) {
            return parsePdf(file);
        }
        String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        return List.of(new PageContent(1, text));
    }

    private List<PageContent> parsePdf(File file) throws IOException {
        List<PageContent> pages = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(file)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int totalPages = document.getNumberOfPages();
            if (totalPages > MAX_PDF_PAGES) {
                log.warn("PDF 页数 ({}) 超过安全上限 ({})，已截断处理以防止资源耗尽: {}", totalPages, MAX_PDF_PAGES, file.getName());
                totalPages = MAX_PDF_PAGES;
            }
            for (int page = 1; page <= totalPages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document);
                if (text != null && !text.isBlank()) {
                    pages.add(new PageContent(page, text.trim()));
                }
            }
        }
        return pages;
    }
}
