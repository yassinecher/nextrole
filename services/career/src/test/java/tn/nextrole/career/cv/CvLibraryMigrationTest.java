package tn.nextrole.career.cv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V7 on a database as it was before « Mes CV » (a Testcontainers database of its own): the CV a
 * candidate had becomes their primary CV, named « Mon CV », aimed at the role of the profile, with its
 * versions; then a second primary CV is refused and a version cannot point at another candidate's CV.
 */
class CvLibraryMigrationTest {

    private static PostgreSQLContainer postgres;
    private static JdbcClient jdbc;

    @BeforeAll
    static void start() throws Exception {
        postgres = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("career_migration_test");
        postgres.start();
        try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement s = c.createStatement()) {
            s.execute("create role career_app nobypassrls");
        }
        DriverManagerDataSource ds = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = JdbcClient.create(ds);
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    private static Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration", "classpath:db/platform")
                .placeholders(Map.of("app_role", "career_app"))
                .target(target)
                .load();
    }

    @Test
    void theOldCvBecomesThePrimaryCvWithItsVersions() {
        flyway("6").migrate();
        UUID sarra = UUID.randomUUID();
        UUID amine = UUID.randomUUID();
        jdbc.sql("insert into career.profiles (user_id, doc) values (?, cast(? as jsonb))")
                .params(sarra, "{\"target\":\"  Développeuse Java  \"}").update();
        for (UUID user : List.of(sarra, amine)) {
            jdbc.sql("insert into career.cvs (user_id, tree, version) values (?, cast(? as jsonb), 3)")
                    .params(user, "{\"design\":{\"template\":\"classique\",\"pages\":1}}").update();
        }
        for (int n = 1; n <= 3; n++) {
            jdbc.sql("insert into career.cv_versions (user_id, n, tree, note) values (?, ?, '{}'::jsonb, ?)")
                    .params(sarra, n, "v" + n).update();
        }

        flyway("latest").migrate();

        var row = jdbc.sql("select id, name, target_role, is_primary, version from career.cvs where user_id = ?")
                .param(sarra).query().singleRow();
        assertThat(row.get("name")).isEqualTo("Mon CV");
        assertThat(row.get("target_role")).isEqualTo("Développeuse Java");
        assertThat(row.get("is_primary")).isEqualTo(true);
        assertThat(row.get("version")).isEqualTo(3);
        UUID cvId = (UUID) row.get("id");
        assertThat(jdbc.sql("select n from career.cv_versions where cv_id = ? order by n").param(cvId).query(Integer.class).list())
                .containsExactly(1, 2, 3);
        assertThat(jdbc.sql("select target_role from career.cvs where user_id = ?").param(amine).query(String.class).optional())
                .as("no profile, no target").isEmpty();

        // One primary CV per candidate
        assertThatThrownBy(() -> jdbc.sql("insert into career.cvs (user_id, name, is_primary, tree) values (?, 'Autre', true, '{}'::jsonb)")
                .param(sarra).update()).hasMessageContaining("cvs_primary_key");
        // A version of Sarra cannot point at Amine's CV
        UUID amineCv = jdbc.sql("select id from career.cvs where user_id = ?").param(amine).query(UUID.class).single();
        assertThatThrownBy(() -> jdbc.sql("insert into career.cv_versions (user_id, cv_id, n, tree) values (?, ?, 9, '{}'::jsonb)")
                .params(sarra, amineCv).update()).hasMessageContaining("cv_versions_cv_fkey");
        // Deleting a CV takes its versions
        jdbc.sql("delete from career.cvs where id = ?").param(cvId).update();
        assertThat(jdbc.sql("select count(*) from career.cv_versions where user_id = ?").param(sarra).query(Integer.class).single())
                .isZero();
    }
}
