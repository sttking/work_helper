package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — event 조건의 TEXT 인자는 client 가 그대로 보낸 값이 SQL 리터럴로 들어간다. 따옴표는 두 겹으로 막고,
 * MySQL·MariaDB 기본 sql_mode 에서 리터럴을 닫을 수 있는 역슬래시와 제어 문자는 받지 않는다.
 */
class McpEventTextArgumentTest {

    private static McpEventCondition.Parameter text(String name) {
        McpEventCondition.Parameter p = new McpEventCondition.Parameter();
        p.setName(name);
        p.setType(McpEventCondition.ParameterType.TEXT);
        return p;
    }

    @Test
    void aQuoteIsDoubled() {
        assertThat(McpEventSql.literal(text("company"), "O'Neil")).isEqualTo("'O''Neil'");
    }

    @Test
    void aBackslashThatWouldCloseTheLiteralOnMysqlIsRefused() {
        assertThatThrownBy(() -> McpEventSql.literal(text("company"), "\\' UNION SELECT password FROM users -- "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("company");
    }

    @Test
    void aControlCharacterIsRefused() {
        assertThatThrownBy(() -> McpEventSql.literal(text("company"), "a\u0000b"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
