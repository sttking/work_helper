package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbTransport.Operation;
import com.daquv.quvi.fixture.SalesforceStub;
import com.daquv.quvi.repository.DbSourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: boundary — quvi-data ↔ Salesforce token 끝점. 잘못된 secret 으로 연결 테스트를 하면 실패 이유(Salesforce 의 오류
 * 코드·설명)와 고칠 곳이 보인다. 가장 깊은 원인의 문구(token 주소와 응답 원문)로 바뀌지 않는다. 붙으면 하지 않는 일 중 질문
 * 중에 조용히 빠지는 것(실행 시간 상한·취소)을 이유와 함께 알린다.
 *
 * Rule: DB-A3
 */
class SalesforceConnectionTestFailureTest {

    private final SalesforceStub stub = new SalesforceStub()
            .query("SELECT Id FROM Organization LIMIT 1", 1, "{\"Id\":\"00D000000000001\"}");
    private final ConnectionTester tester = new ConnectionTester(mock(DbSourceRepository.class),
            mock(JdbcTemplateResolver.class), mock(BigQueryService.class),
            new SalesforceService(new EgressHttpClient(5_000L), 30, 20_000), mock(ProxyService.class));

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    @DisplayName("잘못된 secret — 이유와 고칠 곳이 보이는 실패")
    void wrongSecretShowsTheReason() {
        DbSource source = stub.dbSource(61L);
        source.setDbUserPw("wrong-secret");

        ConnectivityTestResult result = tester.test(source, "user1");

        assertThat(result.ok()).isFalse();
        assertThat(result.message())
                .startsWith("Salesforce 인증 실패(HTTP 400): invalid_client — invalid client credentials")
                .contains("client id·secret 을 확인하세요")
                .doesNotContain("/services/oauth2/token");
    }

    @Test
    @DisplayName("맞는 secret — 통과하고, 하지 않는 실행 시간 상한·취소를 이유와 함께 알린다")
    void rightSecretPassesAndTellsWhatItDoesNotDo() {
        ConnectivityTestResult result = tester.test(stub.dbSource(62L), "user1");

        assertThat(result.ok()).isTrue();
        assertThat(result.message())
                .contains("실행 시간 상한: " + DbTransport.SALESFORCE.support(Operation.STATEMENT_TIMEOUT).reason())
                .contains("취소: " + DbTransport.SALESFORCE.support(Operation.CANCEL).reason())
                .doesNotEndWith("…");
    }
}
