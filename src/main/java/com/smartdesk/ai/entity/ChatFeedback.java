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
@TableName("chat_feedback")
public class ChatFeedback {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String traceId;
    private String sessionId;
    private String userId;
    /**
     * 1 = 有用，-1 = 无用（Bad Case）
     */
    private Integer rating;
    private String reason;
    private String question;
    private String answer;
    private String modelUsed;
    private LocalDateTime createdAt;
}
