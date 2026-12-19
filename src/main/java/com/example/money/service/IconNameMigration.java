package com.example.money.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Convert the old picker names once, retaining the original value of every changed row. */
@Slf4j
@Component
@RequiredArgsConstructor
public class IconNameMigration implements ApplicationRunner {
    private static final String MIGRATION = "lucide-icon-names-v1";
    private static final List<String> TABLES = List.of("account", "budget", "source", "source_version");
    private final JdbcTemplate jdbc;

    @Override
    @Transactional(isolation = Isolation.SERIALIZABLE, rollbackFor = Exception.class)
    public void run(ApplicationArguments args) throws IOException {
        List<Map.Entry<String, String>> mappings = loadMappings();
        jdbc.execute("CREATE TABLE IF NOT EXISTS icon_name_migration (migration_key VARCHAR(80) PRIMARY KEY, applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS icon_name_migration_backup (migration_key VARCHAR(80) NOT NULL, entity_type VARCHAR(32) NOT NULL, entity_id BIGINT NOT NULL, old_icon VARCHAR(255) NOT NULL, PRIMARY KEY (migration_key, entity_type, entity_id))");
        int started = jdbc.update("INSERT INTO icon_name_migration (migration_key) VALUES (?) ON CONFLICT DO NOTHING", MIGRATION);
        if (started == 0) return;

        String placeholders = String.join(",", java.util.Collections.nCopies(mappings.size(), "?"));
        int backedUp = 0;
        for (String table : TABLES) {
            List<Object> params = new ArrayList<>();
            params.add(MIGRATION);
            params.add(table);
            mappings.forEach(mapping -> params.add(mapping.getKey()));
            backedUp += jdbc.update("INSERT INTO icon_name_migration_backup (migration_key, entity_type, entity_id, old_icon) " +
                    "SELECT ?, ?, id, icon FROM " + table + " WHERE icon IN (" + placeholders + ")", params.toArray());
            jdbc.batchUpdate("UPDATE " + table + " SET icon = ? WHERE icon = ? AND id IN " +
                    "(SELECT entity_id FROM icon_name_migration_backup WHERE migration_key = ? AND entity_type = ? AND old_icon = ?)", new BatchPreparedStatementSetter() {
                @Override public void setValues(PreparedStatement statement, int index) throws SQLException {
                    statement.setString(1, mappings.get(index).getValue());
                    statement.setString(2, mappings.get(index).getKey());
                    statement.setString(3, MIGRATION);
                    statement.setString(4, table);
                    statement.setString(5, mappings.get(index).getKey());
                }
                @Override public int getBatchSize() { return mappings.size(); }
            });
        }
        if (backedUp > 0) log.info("Migrated {} icons to Lucide names; original values were backed up", backedUp);
    }

    private static List<Map.Entry<String, String>> loadMappings() throws IOException {
        Map<String, String> mappings = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource("icon-name-mapping.csv").getInputStream(), StandardCharsets.UTF_8))) {
            if (!"old_name,new_name".equals(reader.readLine())) throw new IOException("Invalid icon mapping header");
            String line;
            while ((line = reader.readLine()) != null) {
                String[] columns = line.split(",", -1);
                if (columns.length != 2 || columns[0].isBlank() || columns[1].isBlank() ||
                        mappings.putIfAbsent(columns[0], columns[1]) != null)
                    throw new IOException("Invalid icon mapping: " + line);
            }
        }
        if (mappings.isEmpty() || mappings.values().stream().anyMatch(mappings::containsKey))
            throw new IOException("Icon mappings are empty or would cascade");
        return List.copyOf(mappings.entrySet());
    }
}
