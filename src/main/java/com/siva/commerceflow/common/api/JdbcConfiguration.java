package com.siva.commerceflow.common.api;

import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;

@Configuration
public class JdbcConfiguration {
    @Bean JdbcTemplate jdbcTemplate(DataSource dataSource) {
        var template = new JdbcTemplate(dataSource);
        // PostgreSQL 55P03 must become a retriable lock conflict, not a generic 500.
        template.setExceptionTranslator(new SQLErrorCodeSQLExceptionTranslator(dataSource));
        return template;
    }
}
