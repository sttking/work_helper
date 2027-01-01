package com.daquv.quvi.dto;

import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — #6215 (2026-11-21): 첫 DB Source 요청 record 의 기본 {@code toString()} 이 DB 비밀번호를 그대로 찍어
 * 로그에 평문으로 남을 수 있었다.
 */
class SecretResponseToStringTest {

    private static final String SECRET = "s3cret-value-123";

    @Test
    void dataSourceSetupRequestHidesDbPassword() {
        String text = new DataSourceSetupRequest("Sales", DbType.POSTGRESQL, "db.example.com", 5432, "sales",
                null, null, "user1", SECRET).toString();

        assertThat(text).contains("user1").doesNotContain(SECRET);
    }
}
