package com.example.money.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

class IconNameMigrationTest {
    @Test void preservesSymbolsAndHistoricalVersionsAndRunsOnlyOnce() throws Exception {
        DriverManagerDataSource db = new DriverManagerDataSource(
                "jdbc:h2:mem:icon-migration-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(db);
        for (String table : new String[]{"account", "budget", "source", "source_version"}) {
            jdbc.execute("CREATE TABLE " + table + " (id BIGINT PRIMARY KEY, icon VARCHAR(255), name VARCHAR(255))");
        }
        jdbc.update("INSERT INTO account VALUES (1, 'money coins', 'Savings'), (2, 'computer', 'Laptop'), (3, NULL, 'No icon')");
        jdbc.update("INSERT INTO budget VALUES (1, 'education graduation', 'Study'), (2, 'rocket', 'Existing canonical')");
        jdbc.update("INSERT INTO source VALUES (1, 'bank', 'Source')");
        jdbc.update("INSERT INTO source_version VALUES (1, 'bank', 'Old version'), (2, 'travel plane', 'Other version')");

        IconNameMigration migration = new IconNameMigration(jdbc);
        migration.run(null);

        assertThat(icon(jdbc, "account", 1)).isEqualTo("hand-coins");
        assertThat(icon(jdbc, "account", 2)).isEqualTo("laptop");
        assertThat(icon(jdbc, "account", 3)).isNull();
        assertThat(icon(jdbc, "budget", 1)).isEqualTo("graduation-cap");
        assertThat(icon(jdbc, "budget", 2)).isEqualTo("rocket");
        assertThat(icon(jdbc, "source", 1)).isEqualTo("landmark");
        assertThat(icon(jdbc, "source_version", 1)).isEqualTo("landmark");
        assertThat(icon(jdbc, "source_version", 2)).isEqualTo("plane");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM icon_name_migration_backup", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT name FROM budget WHERE id = 1", String.class)).isEqualTo("Study");

        // A new Lucide 'computer' is distinct from the legacy laptop alias and must not be rewritten.
        jdbc.update("INSERT INTO account VALUES (4, 'computer', 'New icon')");
        migration.run(null);
        assertThat(icon(jdbc, "account", 4)).isEqualTo("computer");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM icon_name_migration_backup", Integer.class)).isEqualTo(6);
    }

    private String icon(JdbcTemplate jdbc, String table, long id) {
        return jdbc.queryForObject("SELECT icon FROM " + table + " WHERE id = ?", String.class, id);
    }
}
