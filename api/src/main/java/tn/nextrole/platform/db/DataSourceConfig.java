package tn.nextrole.platform.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * The application's pool connects as {@code nr_app} (no BYPASSRLS). Flyway connects separately as
 * the schema owner ({@code spring.flyway.*}).
 */
@Configuration
class DataSourceConfig {

    @Bean
    @Primary
    RlsDataSource dataSource(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password,
            @Value("${nextrole.db.pool-size:10}") int poolSize) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("nextrole");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(poolSize);
        config.setConnectionTimeout(10_000);
        return new RlsDataSource(new HikariDataSource(config));
    }

    static DataSource unwrap(DataSource dataSource) {
        return dataSource instanceof RlsDataSource rls ? rls.getTargetDataSource() : dataSource;
    }
}
