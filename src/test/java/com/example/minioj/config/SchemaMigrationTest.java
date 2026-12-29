package com.example.minioj.config;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchemaMigrationTest {

    @Test
    void addsOnlyMissingMigrationsAndToleratesConcurrentDuplicateDdl() {
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.columns.add("submissions.attempt_count");
        jdbc.indexes.add("test_cases.uk_tc_problem_order");
        jdbc.duplicateDdlErrorCode = 1061;
        jdbc.failOnSqlPart = "uk_sc_sub_case";

        new SchemaMigration(jdbc).migrate();

        assertThat(jdbc.attempted).isEqualTo(3);
        assertThat(jdbc.executed).hasSize(2);
        assertThat(jdbc.executed).allSatisfy(sql -> assertThat(sql).doesNotContain("uk_tc_problem_order", "attempt_count", "uk_sc_sub_case"));
    }

    @Test
    void toleratesDuplicateColumnRaceToo() {
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.duplicateDdlErrorCode = 1060;

        assertThatCode(() -> new SchemaMigration(jdbc).migrate()).doesNotThrowAnyException();
    }

    @Test
    void duplicateOrderNoFailsWithActionableMessageBeforeAltering() {
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.duplicateRows = List.of(Map.of("problem_id", 7L, "order_no", 1, "cnt", 2L));

        assertThatThrownBy(() -> new SchemaMigration(jdbc).migrate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("uk_tc_problem_order")
                .hasMessageContaining("problem_id");
        assertThat(jdbc.executed).noneMatch(sql -> sql.contains("uk_tc_problem_order"));
    }

    private static final class FakeJdbc extends JdbcTemplate {
        final Set<String> columns = new HashSet<>();
        final Set<String> indexes = new HashSet<>();
        final List<String> executed = new ArrayList<>();
        List<Map<String, Object>> duplicateRows = List.of();
        int duplicateDdlErrorCode;
        String failOnSqlPart;
        int attempted;

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, @Nullable Object... args) {
            String table = String.valueOf(args[0]);
            String name = String.valueOf(args[1]);
            boolean exists = sql.contains("information_schema.COLUMNS")
                    ? columns.contains(table + "." + name)
                    : indexes.contains(table + "." + name);
            return requiredType.cast(Integer.valueOf(exists ? 1 : 0));
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            return duplicateRows;
        }

        @Override
        public void execute(String sql) {
            attempted++;
            if (duplicateDdlErrorCode > 0 && (failOnSqlPart == null || sql.contains(failOnSqlPart))) {
                int code = duplicateDdlErrorCode;
                throw new BadSqlGrammarException("DDL", sql,
                        new SQLException(code == 1060 ? "Duplicate column name" : "Duplicate key name", "42000", code));
            }
            executed.add(sql);
        }
    }
}
