package com.smartdesk.ai.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 幂等数据库结构自动增量迁移器：
 * 确保已有本地 Docker MySQL 数据卷升级时无需手动删库重建即可自动补齐新表与新字段
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchemaAutoMigrator implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS sys_user (
                        id BIGINT PRIMARY KEY AUTO_INCREMENT,
                        username VARCHAR(64) NOT NULL UNIQUE,
                        password_hash VARCHAR(128) NOT NULL,
                        display_name VARCHAR(64) NOT NULL,
                        role VARCHAR(32) NOT NULL DEFAULT 'USER',
                        department VARCHAR(64) NOT NULL DEFAULT 'ALL',
                        created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统用户与RBAC角色表'
                    """);

            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS chat_feedback (
                        id BIGINT PRIMARY KEY AUTO_INCREMENT,
                        trace_id VARCHAR(64) NOT NULL,
                        session_id VARCHAR(64) NULL,
                        user_id VARCHAR(64) NOT NULL DEFAULT 'demo-user',
                        rating TINYINT NOT NULL COMMENT '1=有用 -1=无用(BadCase)',
                        reason VARCHAR(500) NULL,
                        question TEXT NULL,
                        answer MEDIUMTEXT NULL,
                        model_used VARCHAR(64) NULL,
                        created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        INDEX idx_rating_created (rating, created_at DESC),
                        INDEX idx_trace (trace_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对话反馈与BadCase收集表'
                    """);

            addColumnIfAbsent("chat_session", "summary", "TEXT NULL COMMENT '长会话自动压缩摘要'");
            addColumnIfAbsent("document_chunk", "department", "VARCHAR(64) NOT NULL DEFAULT 'ALL' COMMENT '所属部门权限隔离'");
            addColumnIfAbsent("ai_audit_log", "cache_hit", "TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否命中问答缓存'");

            // 预置 3 个演示账号（密码均为 SHA-256 哈希：admin123 / dev123 / finance123）
            jdbcTemplate.execute("""
                    INSERT IGNORE INTO sys_user (username, password_hash, display_name, role, department) VALUES
                    ('admin', '240be518fabd2724ddb6f04eeb1da5967448d7e831c08c8fa822809f74c720a9', '系统管理员', 'ADMIN', 'ALL'),
                    ('dev', '87274af01876341455b32d805946f272871bb42effa6604dccf28bb027afa82b', '张研发', 'USER', 'R&D'),
                    ('finance', '48f7312924d74358e75294e3b3613f2319d99e944184b69550f528577ca082fb', '李财务', 'USER', 'FINANCE')
                    """);
            log.info("数据库增量结构检查与迁移完成");
        } catch (Exception e) {
            log.warn("SchemaAutoMigrator 执行跳过: {}", e.getMessage());
        }
    }

    private void addColumnIfAbsent(String table, String column, String definition) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class, table, column
        );
        if (count != null && count == 0) {
            jdbcTemplate.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
            log.info("已自动新增字段 {}.{}", table, column);
        }
    }
}
