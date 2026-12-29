package com.example.minioj.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Idempotent schema migrations for databases that predate new columns/indexes.
 * Runs after spring.sql.init (schema.sql CREATE TABLE IF NOT EXISTS) and before CommandLineRunner seeders.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigration.class);

    private final JdbcTemplate jdbc;

    public SchemaMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        migrate();
    }

    public void migrate() {
        if (!columnExists("submissions", "attempt_count")) {
            executeDdl("ALTER TABLE submissions ADD COLUMN attempt_count INT NOT NULL DEFAULT 0 AFTER judge_heartbeat_at");
        }
        if (!indexExists("test_cases", "uk_tc_problem_order")) {
            requireNoDuplicates(
                    "SELECT problem_id, order_no, COUNT(*) AS cnt FROM test_cases "
                            + "GROUP BY problem_id, order_no HAVING COUNT(*) > 1 LIMIT 5",
                    "test_cases", "uk_tc_problem_order (problem_id, order_no)");
            executeDdl("ALTER TABLE test_cases ADD UNIQUE KEY uk_tc_problem_order (problem_id, order_no)");
        }
        if (!indexExists("submissions", "idx_sub_user_id")) {
            executeDdl("ALTER TABLE submissions ADD INDEX idx_sub_user_id (user_id, id)");
        }
        if (!indexExists("submissions", "idx_sub_problem_user_id")) {
            executeDdl("ALTER TABLE submissions ADD INDEX idx_sub_problem_user_id (problem_id, user_id, id)");
        }
        if (!indexExists("submission_cases", "uk_sc_sub_case")) {
            requireNoDuplicates(
                    "SELECT submission_id, case_no, COUNT(*) AS cnt FROM submission_cases "
                            + "GROUP BY submission_id, case_no HAVING COUNT(*) > 1 LIMIT 5",
                    "submission_cases", "uk_sc_sub_case (submission_id, case_no)");
            executeDdl("ALTER TABLE submission_cases ADD UNIQUE KEY uk_sc_sub_case (submission_id, case_no)");
        }
    }

    private boolean columnExists(String table, String column) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class, table, column);
        return n != null && n > 0;
    }

    private boolean indexExists(String table, String index) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME = ?",
                Integer.class, table, index);
        return n != null && n > 0;
    }

    private void requireNoDuplicates(String querySql, String tableLabel, String constraintLabel) {
        List<Map<String, Object>> rows = jdbc.queryForList(querySql);
        if (!rows.isEmpty()) {
            throw new IllegalStateException(
                    "老库表 " + tableLabel + " 存在重复记录，无法自动添加唯一索引 " + constraintLabel
                            + "，请先去重后再启动。重复示例：" + rows);
        }
    }

    private void executeDdl(String sql) {
        try {
            jdbc.execute(sql);
            log.info("Applied schema migration: {}", sql);
        } catch (DataAccessException e) {
            if (isConcurrentAlreadyExists(e)) {
                log.info("Schema migration already applied by another instance, skip: {}", sql);
                return;
            }
            throw e;
        }
    }

    private boolean isConcurrentAlreadyExists(Throwable e) {
        Throwable cur = e;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx
                    && (sqlEx.getErrorCode() == 1060 || sqlEx.getErrorCode() == 1061)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }
}
