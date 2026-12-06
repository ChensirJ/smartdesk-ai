SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS smartdesk_ai DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE smartdesk_ai;

-- 1. 对话会话表
CREATE TABLE IF NOT EXISTS chat_session (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    session_id      VARCHAR(64)  NOT NULL UNIQUE COMMENT '会话唯一标识',
    user_id         VARCHAR(64)  NOT NULL DEFAULT 'demo-user' COMMENT '用户ID',
    title           VARCHAR(200) NOT NULL DEFAULT '新对话' COMMENT '会话标题',
    mode            VARCHAR(32)  NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO/RAG/AGENT/DIRECT',
    summary         TEXT         NULL COMMENT '长会话自动压缩摘要',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user_updated (user_id, updated_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI对话会话表';

-- 2. 对话消息明细表
CREATE TABLE IF NOT EXISTS chat_message (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    session_id      VARCHAR(64)  NOT NULL COMMENT '会话ID',
    role            VARCHAR(16)  NOT NULL COMMENT 'user/assistant/tool',
    content         MEDIUMTEXT   NOT NULL COMMENT '脱敏后消息内容',
    citations_json  TEXT         NULL COMMENT 'RAG引用溯源JSON',
    tool_calls_json TEXT         NULL COMMENT 'Agent工具调用记录JSON',
    model_used      VARCHAR(64)  NULL COMMENT '实际响应模型',
    trace_id        VARCHAR(64)  NULL COMMENT '全链路TraceId',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_session_created (session_id, created_at ASC),
    INDEX idx_trace_id (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI对话消息表';

-- 3. 知识库文档表
CREATE TABLE IF NOT EXISTS knowledge_document (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    doc_id          VARCHAR(64)  NOT NULL UNIQUE COMMENT '文档唯一ID',
    file_name       VARCHAR(255) NOT NULL COMMENT '原始文件名',
    file_type       VARCHAR(32)  NOT NULL COMMENT 'pdf/md/txt',
    file_size       BIGINT       NOT NULL DEFAULT 0 COMMENT '字节数',
    file_hash       VARCHAR(64)  NOT NULL COMMENT 'SHA-256幂等去重哈希',
    storage_path    VARCHAR(512) NOT NULL COMMENT '本地存储路径',
    department      VARCHAR(64)  NOT NULL DEFAULT 'ALL' COMMENT '部门权限隔离',
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PROCESSING/COMPLETED/FAILED',
    chunk_count     INT          NOT NULL DEFAULT 0 COMMENT '切片总数',
    error_message   VARCHAR(500) NULL COMMENT '失败原因',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_file_hash (file_hash),
    INDEX idx_status_created (status, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='RAG知识库文档表';

-- 4. 文档切片表（支撑关键词混合检索与引用溯源）
CREATE TABLE IF NOT EXISTS document_chunk (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    chunk_id        VARCHAR(64)  NOT NULL UNIQUE COMMENT '切片UUID（与Qdrant Point ID一致）',
    doc_id          VARCHAR(64)  NOT NULL COMMENT '所属文档ID',
    file_name       VARCHAR(255) NOT NULL COMMENT '冗余文件名便于引用展示',
    department      VARCHAR(64)  NOT NULL DEFAULT 'ALL' COMMENT '部门权限隔离',
    chunk_index     INT          NOT NULL COMMENT '切片序号',
    page_number     INT          NOT NULL DEFAULT 1 COMMENT '所在页码',
    content         TEXT         NOT NULL COMMENT '切片原文',
    token_estimate  INT          NOT NULL DEFAULT 0 COMMENT '预估Token数',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_doc_chunk (doc_id, chunk_index),
    FULLTEXT INDEX ft_content (content) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='RAG文档切片表';

-- 5. 业务工单表（供 Agent Function Calling 实时读写）
CREATE TABLE IF NOT EXISTS support_ticket (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    ticket_no       VARCHAR(32)  NOT NULL UNIQUE COMMENT '工单编号如 TK-20260001',
    user_id         VARCHAR(64)  NOT NULL DEFAULT 'demo-user' COMMENT '提单人',
    title           VARCHAR(200) NOT NULL COMMENT '工单标题',
    description     TEXT         NOT NULL COMMENT '问题描述',
    category        VARCHAR(64)  NOT NULL DEFAULT 'IT_SUPPORT' COMMENT '分类',
    priority        VARCHAR(16)  NOT NULL DEFAULT 'MEDIUM' COMMENT 'LOW/MEDIUM/HIGH/URGENT',
    status          VARCHAR(32)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/IN_PROGRESS/RESOLVED/CLOSED',
    assignee        VARCHAR(64)  NOT NULL DEFAULT 'AI-Dispatch' COMMENT '处理人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user_status (user_id, status),
    INDEX idx_created (created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='企业IT/客服工单表';

-- 6. AI 网关调用审计与可观测日志表
CREATE TABLE IF NOT EXISTS ai_audit_log (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    trace_id        VARCHAR(64)  NOT NULL COMMENT '全链路TraceId',
    session_id      VARCHAR(64)  NULL COMMENT '会话ID',
    user_id         VARCHAR(64)  NOT NULL DEFAULT 'demo-user',
    provider        VARCHAR(32)  NOT NULL COMMENT 'ollama/openai',
    model_name      VARCHAR(64)  NOT NULL COMMENT '模型名称',
    route_reason    VARCHAR(128) NOT NULL COMMENT '路由原因（如LOCAL_PRIVACY/CLOUD_FALLBACK）',
    fallback_used   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否触发降级',
    cache_hit       TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否命中问答缓存',
    prompt_tokens   INT          NOT NULL DEFAULT 0,
    completion_tokens INT        NOT NULL DEFAULT 0,
    ttft_ms         BIGINT       NOT NULL DEFAULT 0 COMMENT '首字延迟(ms)',
    total_latency_ms BIGINT      NOT NULL DEFAULT 0 COMMENT '总耗时(ms)',
    success         TINYINT(1)   NOT NULL DEFAULT 1,
    error_message   VARCHAR(500) NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_created (created_at DESC),
    INDEX idx_trace (trace_id),
    INDEX idx_provider_model (provider, model_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI网关调用审计日志表';

-- 预置演示工单数据，方便开箱测试 Agent Function Calling
INSERT IGNORE INTO support_ticket (ticket_no, user_id, title, description, category, priority, status, assignee) VALUES
('TK-20260001', 'demo-user', 'VPN 无法连接内网 GitLab', 'MacBook 连接公司 SSL VPN 后提示证书校验失败，无法拉取代码。', 'NETWORK', 'HIGH', 'IN_PROGRESS', '张工-运维组'),
('TK-20260002', 'demo-user', '申请开通测试环境 MySQL 只读权限', '研发订单模块排障需要开通 staging-mysql-01 只读账号。', 'ACCESS', 'MEDIUM', 'RESOLVED', '李工-DBA组'),
('TK-20260003', 'demo-user', '报销系统发票识别异常', '上传电子增值税普通发票 PDF 后金额解析为空。', 'FINANCE_SYS', 'LOW', 'OPEN', '王工-财务研发');

-- 7. 系统用户与 RBAC 角色表
CREATE TABLE IF NOT EXISTS sys_user (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    username        VARCHAR(64)  NOT NULL UNIQUE,
    password_hash   VARCHAR(128) NOT NULL,
    display_name    VARCHAR(64)  NOT NULL,
    role            VARCHAR(32)  NOT NULL DEFAULT 'USER',
    department      VARCHAR(64)  NOT NULL DEFAULT 'ALL',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统用户与RBAC角色表';

INSERT IGNORE INTO sys_user (username, password_hash, display_name, role, department) VALUES
('admin', '240be518fabd2724ddb6f04eeb1da5967448d7e831c08c8fa822809f74c720a9', '系统管理员', 'ADMIN', 'ALL'),
('dev', '87274af01876341455b32d805946f272871bb42effa6604dccf28bb027afa82b', '张研发', 'USER', 'R&D'),
('finance', '48f7312924d74358e75294e3b3613f2319d99e944184b69550f528577ca082fb', '李财务', 'USER', 'FINANCE');

-- 8. 对话反馈与 Bad Case 收集表
CREATE TABLE IF NOT EXISTS chat_feedback (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    trace_id        VARCHAR(64)  NOT NULL,
    session_id      VARCHAR(64)  NULL,
    user_id         VARCHAR(64)  NOT NULL DEFAULT 'demo-user',
    rating          TINYINT      NOT NULL COMMENT '1=有用 -1=无用(BadCase)',
    reason          VARCHAR(500) NULL,
    question        TEXT         NULL,
    answer          MEDIUMTEXT   NULL,
    model_used      VARCHAR(64)  NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_rating_created (rating, created_at DESC),
    INDEX idx_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对话反馈与BadCase收集表';
