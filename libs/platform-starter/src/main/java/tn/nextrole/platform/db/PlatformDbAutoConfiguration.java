package tn.nextrole.platform.db;

import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Row-level security for services with a database: the pool Spring Boot builds is wrapped so every
 * connection says who it works for, and {@link Rls} switches actor for a piece of work.
 * Each service lists {@code classpath:db/platform} in {@code spring.flyway.locations}: its
 * {@code beforeMigrate.sql} creates {@code platform.uid()} and {@code platform.role()}.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration"})
@ConditionalOnClass({DataSource.class, JdbcTemplate.class})
public class PlatformDbAutoConfiguration {

    @Bean
    static BeanPostProcessor rlsDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if ("dataSource".equals(beanName) && bean instanceof DataSource dataSource
                        && !(bean instanceof RlsDataSource)) {
                    return new RlsDataSource(dataSource);
                }
                return bean;
            }
        };
    }

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    Rls rls(JdbcTemplate jdbc) {
        return new Rls(jdbc);
    }
}
