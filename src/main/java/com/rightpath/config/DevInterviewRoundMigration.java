package com.rightpath.config;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Repairs legacy round storage in development, staging, and production; ddl-auto cannot rename stored enum values. */
@Component
@Profile("(dev | stage | prod) & !uat")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DevInterviewRoundMigration implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DevInterviewRoundMigration.class);
    private final JdbcTemplate jdbc;

    public DevInterviewRoundMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Column(String table, String name, int length, String oldValue, String newValue) {}

    private static final List<Column> COLUMNS = List.of(
            new Column("candidate_interview_schedule", "interview_round", 32, "L3_BEHAVIORAL", "L4_MANAGERIAL"),
            new Column("interview_template", "interview_round", 32, "L3_BEHAVIORAL", "L4_MANAGERIAL"),
            new Column("evaluation_category", "interview_round", 32, "L3_BEHAVIORAL", "L4_MANAGERIAL"),
            new Column("role_requirement_set", "round", 32, "L3_BEHAVIORAL", "L4_MANAGERIAL"),
            new Column("job_prompt", "prompt_type", 64, "INTERVIEW_L3_BEHAVIORAL", "INTERVIEW_L4_MANAGERIAL"));

    @Override
    public void run(ApplicationArguments args) {
        // Runs after Hibernate creates the tables, before other application runners.
        // MySQL DDL commits implicitly. Steps are repeatable after an interrupted startup.
        for (Column column : COLUMNS) {
            try {
                migrate(column);
            } catch (RuntimeException ex) {
                // A uniqueness conflict must not silently discard either old or new configuration.
                throw new IllegalStateException("Interview round migration failed for "
                        + column.table() + "." + column.name()
                        + ". Check ALTER/UPDATE privileges and conflicting legacy/L4 rows. See "
                        + "docs/migrations/2026-12-09-l2-l3-l4-interview-rounds.md", ex);
            }
        }
    }

    private void migrate(Column column) {
        List<Map<String, Object>> metadata = jdbc.queryForList(
                "SELECT DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                column.table(), column.name());
        if (metadata.size() != 1) {
            throw new IllegalStateException("Expected one column: " + column.table() + "." + column.name());
        }
        Map<String, Object> info = metadata.get(0);
        Number length = (Number) info.get("CHARACTER_MAXIMUM_LENGTH");
        String table = "`" + column.table() + "`";
        String field = "`" + column.name() + "`";
        if (!"varchar".equalsIgnoreCase(info.get("DATA_TYPE").toString())
                || length == null || length.longValue() < column.length()) {
            // Identifiers are fixed above, not supplied by users. Keep the existing nullability.
            String nullable = "YES".equals(info.get("IS_NULLABLE")) ? " NULL" : " NOT NULL";
            jdbc.execute("ALTER TABLE " + table + " MODIFY " + field + " varchar(" + column.length() + ")" + nullable);
            log.info("Updated round storage: {}.{}", column.table(), column.name());
        }
        int changed = jdbc.update("UPDATE " + table + " SET " + field + " = ? WHERE " + field + " = ?",
                column.newValue(), column.oldValue());
        if (changed > 0) {
            log.info("Migrated {} legacy round rows in {}.{}", changed, column.table(), column.name());
        }
    }
}
