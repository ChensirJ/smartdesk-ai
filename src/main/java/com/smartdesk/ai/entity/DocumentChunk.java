package com.smartdesk.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("document_chunk")
public class DocumentChunk {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String chunkId;
    private String docId;
    private String fileName;
    private String department;
    private Integer chunkIndex;
    private Integer pageNumber;
    private String content;
    private Integer tokenEstimate;
    private LocalDateTime createdAt;
}
