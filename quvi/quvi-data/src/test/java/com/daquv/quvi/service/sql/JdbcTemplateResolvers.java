package com.daquv.quvi.service.sql;

import org.springframework.jdbc.core.JdbcTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * JDBC 풀 대역 — 패키지 밖 테스트가 실행기를 실물 JDBC 위에 조립할 때 쓴다.
 *
 * <p>풀을 내주는 입구는 package-private 이라 패키지 밖에서는 stub 할 수 없다. 그 입구를 다시 공개하는 대신
 * 대역을 여기서 만든다.
 */
public final class JdbcTemplateResolvers {

    private JdbcTemplateResolvers() {
    }

    /** 어느 연결이든 {@code jdbcTemplate} 을 내준다. */
    public static JdbcTemplateResolver over(JdbcTemplate jdbcTemplate) {
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(jdbcTemplate);
        return resolver;
    }
}
