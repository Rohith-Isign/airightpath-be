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

/**
 * Widens assessment_type storage to varchar(32) on existing MySQL databases so
 * adding {@code CODING_EXPERT} never fails on a legacy ENUM('APTITUDE','CODING') column.
 * Safe and idempotent across restarts.
 */
@Component
@Profile("(dev | stage | prod) & !uat")
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AssessmentTypeMigration implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AssessmentTypeMigration.class);
    private final JdbcTemplate jdbc;

    public AssessmentTypeMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Column(String table, String name, int length) {}

    private static final List<Column> COLUMNS = List.of(
            new Column("assessment", "assessment_type", 32),
            new Column("result", "assessment_type", 32),
            new Column("question_bank_item", "assessment_type", 32));

    @Override
    public void run(ApplicationArguments args) {
        for (Column column : COLUMNS) {
            try {
                widenIfNeeded(column);
            } catch (RuntimeException ex) {
                log.warn("Could not verify/widen {}.{}: {}", column.table(), column.name(), ex.getMessage());
            }
        }
    }

    private void widenIfNeeded(Column column) {
        List<Map<String, Object>> metadata = jdbc.queryForList(
                "SELECT DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                column.table(), column.name());
        if (metadata.size() != 1) {
            return;
        }
        Map<String, Object> info = metadata.get(0);
        String dataType = info.get("DATA_TYPE") == null ? "" : info.get("DATA_TYPE").toString();
        Number length = (Number) info.get("CHARACTER_MAXIMUM_LENGTH");
        if (!"varchar".equalsIgnoreCase(dataType) || length == null || length.longValue() < column.length()) {
            String nullable = "YES".equals(info.get("IS_NULLABLE")) ? " NULL" : " NOT NULL";
            jdbc.execute("ALTER TABLE `" + column.table() + "` MODIFY `" + column.name()
                    + "` varchar(" + column.length() + ")" + nullable);
            log.info("Widened {}.{} to varchar({})", column.table(), column.name(), column.length());
        }
    }
}
