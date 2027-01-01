package com.daquv.quvi.dto.connectivity;

import org.junit.jupiter.api.Test;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@link ConnectivityTestResult} 팩토리의 입력→출력 계약
 *   (성공/실패 shape, 메시지 truncation, cause-chain 최심부 메시지 추출). 순수 함수라 mock 없음.
 *   연결 테스트 실패 메시지는 이 추출을 거쳐 사용자에게 그대로 노출되므로 회귀 시 진단성이 무너진다.
 */
class ConnectivityTestResultTest {

    @Test
    void ok_hasNoMessageAndPreservesLatency() {
        // When
        ConnectivityTestResult r = ConnectivityTestResult.ok(120L);

        // Then
        assertThat(r.ok()).isTrue();
        assertThat(r.message()).isNull();
        assertThat(r.latencyMs()).isEqualTo(120L);
    }

    @Test
    void fail_keepsMessageAndLatency() {
        // When
        ConnectivityTestResult r = ConnectivityTestResult.fail("Connection refused", 5000L);

        // Then
        assertThat(r.ok()).isFalse();
        assertThat(r.message()).isEqualTo("Connection refused");
        assertThat(r.latencyMs()).isEqualTo(5000L);
    }

    @Test
    void fail_truncatesOverlongMessage() {
        // Given - 500자 초과 메시지
        String longMsg = "x".repeat(700);

        // When
        ConnectivityTestResult r = ConnectivityTestResult.fail(longMsg, 10L);

        // Then - 500자로 잘리고 말줄임표가 붙는다
        assertThat(r.message()).hasSize(501); // 500 + "…"
        assertThat(r.message()).endsWith("…");
    }

    @Test
    void error_extractsDeepestNonBlankCauseMessage() {
        // Given - 최심부 원인이 가장 구체적인 메시지
        Throwable deep = new SQLException("ORA-01017: invalid username/password");
        Throwable mid = new RuntimeException("pool init failed", deep);
        Throwable top = new IllegalStateException("wrapper", mid);

        // When
        ConnectivityTestResult r = ConnectivityTestResult.error(top, 42L);

        // Then
        assertThat(r.ok()).isFalse();
        assertThat(r.message()).isEqualTo("ORA-01017: invalid username/password");
        assertThat(r.latencyMs()).isEqualTo(42L);
    }

    @Test
    void error_fallsBackToClassNameWhenNoMessage() {
        // Given - 메시지 없는 예외 체인
        Throwable t = new NullPointerException();

        // When
        ConnectivityTestResult r = ConnectivityTestResult.error(t, 0L);

        // Then - 최소한 예외 타입명은 노출
        assertThat(r.message()).isEqualTo("NullPointerException");
    }

    @Test
    void error_handlesNullThrowable() {
        // When
        ConnectivityTestResult r = ConnectivityTestResult.error(null, 0L);

        // Then
        assertThat(r.ok()).isFalse();
        assertThat(r.message()).isEqualTo("Unknown error");
    }
}
