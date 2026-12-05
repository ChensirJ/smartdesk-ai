package com.smartdesk.ai.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CitationDto {
    private int index;
    private String docId;
    private String fileName;
    private int pageNumber;
    private int chunkIndex;
    private double score;
    private String snippet;
}
