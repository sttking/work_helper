package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.SalesforceStub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static com.daquv.quvi.fixture.SalesforceStub.field;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — quvi-data ↔ Salesforce REST API. token 은 client credentials 로 받고 만료되면 한 번 다시 받는다. 결과는
 * {@code nextRecordsUrl} 을 따라 page 를 잇고, 컬럼 타입은 응답 JSON 이 아니라 객체 describe 에서 온다. 관계 경로는 중첩 객체에서
 * 쓴 경로 이름의 컬럼으로 펴진다. 문장 거절(400)은 Salesforce 의 문구를 실은 문장 거절로, 인증 실패는 연결 실패로 나뉜다.
 */
class SalesforceServiceTest {

    private static final String CONTACTS = "SELECT Id, LastName, Account.Name, Account.AnnualRevenue, CreatedDate, Birthdate"
            + " FROM Contact";

    private final SalesforceStub stub = new SalesforceStub()
            .describe("Contact",
                    field("Id", "id"), field("LastName", "string"),
                    field("AccountId", "reference", 0, 0, "Account", "Account"),
                    field("CreatedDate", "datetime"), field("Birthdate", "date"))
            .describe("Account",
                    field("Id", "id"), field("Name", "string"), field("AnnualRevenue", "currency", 18, 2, null, null))
            .describe("Opportunity",
                    field("Id", "id"), field("Amount", "currency", 18, 2, null, null),
                    field("AccountId", "reference", 0, 0, "Account", "Account"));
    private final SalesforceService service = new SalesforceService(new EgressHttpClient(5_000L), 30, 20_000);
    private final DbSource source = stub.dbSource(41L);

    @AfterEach
    void stop() {
        stub.close();
    }

    private static String contact(String id, String name, String account) {
        String accountJson = account == null ? "null"
                : "{\"attributes\":{\"type\":\"Account\"},\"Name\":\"" + account + "\",\"AnnualRevenue\":1250000.50}";
        return "{\"attributes\":{\"type\":\"Contact\"},\"Id\":\"" + id + "\",\"LastName\":\"" + name + "\",\"Account\":"
                + accountJson + ",\"CreatedDate\":\"2024-01-15T10:00:00.000+0000\",\"Birthdate\":\"1990-03-01\"}";
    }

    @Test
    @DisplayName("page 를 nextRecordsUrl 로 잇고, 관계 경로를 쓴 이름의 컬럼으로 펴고, 타입은 describe 에서 온다")
    void pagesFlattenAndTypeFromDescribe() {
        stub.query(CONTACTS, 3,
                contact("003A", "Kim", "Acme") + "," + contact("003B", "Lee", null),
                contact("003C", "Park", "Globex"));

        SqlResult result = service.execute(source, CONTACTS);

        assertThat(result.columns()).extracting(ColumnHeader::name)
                .containsExactly("Id", "LastName", "Account.Name", "Account.AnnualRevenue", "CreatedDate", "Birthdate");
        assertThat(result.columns()).extracting(ColumnHeader::type).containsExactly(ColumnType.VARCHAR,
                ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.TIMESTAMP_TZ, ColumnType.DATE);
        assertThat(result.columns().get(3).precision()).isEqualTo(18);
        assertThat(result.columns().get(3).scale()).isEqualTo(2);
        assertThat(result.rows()).hasSize(3);
        assertThat(result.rows().get(0)).containsExactly("003A", "Kim", "Acme", new BigDecimal("1250000.50"),
                OffsetDateTime.of(2024, 1, 15, 10, 0, 0, 0, ZoneOffset.UTC), "1990-03-01");
        // 부모가 없으면 경로의 값은 null 이다.
        assertThat(result.rows().get(1)[2]).isNull();
        assertThat(result.rows().get(2)[2]).isEqualTo("Globex");
        assertThat(stub.calls()).contains("GET " + SalesforceStub.QUERY_PATH + "/01gQ0-1");
    }

    @Test
    @DisplayName("집계 결과는 평평하다 — 별칭, field 의 마지막 조각, expr0 으로 읽는다")
    void aggregateResultsReadFlatKeys() {
        String soql = "SELECT Account.Name, COUNT(Id) cnt, SUM(Amount) FROM Opportunity GROUP BY Account.Name";
        stub.query(soql, 1, "{\"attributes\":{\"type\":\"AggregateResult\"},\"Name\":\"Acme\",\"cnt\":3,\"expr0\":4500.25}");

        SqlResult result = service.execute(source, soql);

        assertThat(result.columns()).extracting(ColumnHeader::name).containsExactly("Account.Name", "cnt", "expr0");
        assertThat(result.columns()).extracting(ColumnHeader::type)
                .containsExactly(ColumnType.VARCHAR, ColumnType.BIGINT, ColumnType.DECIMAL);
        assertThat(result.rows().get(0)).containsExactly("Acme", 3L, new BigDecimal("4500.25"));
    }

    @Test
    @DisplayName("COUNT() 는 행이 아니라 totalSize 로 답한다")
    void countOnlyAnswersWithTotalSize() {
        stub.query("SELECT COUNT() FROM Contact", 42, "");

        SqlResult result = service.execute(source, "SELECT COUNT() FROM Contact");

        assertThat(result.columns()).extracting(ColumnHeader::type).containsExactly(ColumnType.BIGINT);
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().get(0)).containsExactly(42L);
    }

    @Test
    @DisplayName("token 이 만료되면 한 번 다시 받아 같은 호출을 잇는다")
    void expiredTokenIsRefetchedOnce() {
        stub.query(CONTACTS, 1, contact("003A", "Kim", "Acme"));
        service.execute(source, CONTACTS);
        assertThat(stub.tokensIssued()).isEqualTo(1);

        stub.expireToken();
        SqlResult again = service.execute(source, CONTACTS);

        assertThat(again.rows()).hasSize(1);
        assertThat(stub.tokensIssued()).isEqualTo(2);
    }

    @Test
    @DisplayName("describe 는 객체마다 한 번이다 — 같은 객체를 다시 읽어도 API 를 더 쓰지 않는다")
    void describeIsCachedPerObject() {
        stub.query(CONTACTS, 1, contact("003A", "Kim", "Acme"));

        service.execute(source, CONTACTS);
        service.execute(source, CONTACTS);

        assertThat(stub.calls()).filteredOn(call -> call.endsWith("/describe"))
                .containsExactly("GET /services/data/v62.0/sobjects/Contact/describe",
                        "GET /services/data/v62.0/sobjects/Account/describe");
    }

    @Test
    @DisplayName("Salesforce 가 거절한 문장은 그 문구를 실은 문장 거절이다")
    void rejectedStatementCarriesSalesforceMessage() {
        String soql = "SELECT Nope__c FROM Contact";
        stub.fails(soql, 400, "[{\"message\":\"No such column 'Nope__c' on entity 'Contact'.\","
                + "\"errorCode\":\"INVALID_FIELD\"}]");

        assertThatThrownBy(() -> service.execute(source, soql))
                .isInstanceOf(StatementRefusedException.class)
                .hasMessageContaining("INVALID_FIELD")
                .hasMessageContaining("No such column 'Nope__c'");
    }

    @Test
    @DisplayName("오래 돈다고 끊은 400 은 cause 가 시간으로 끊긴 답으로 읽힌다")
    void queryTimeoutAnswerIsReadableFromTheCause() {
        stub.fails(CONTACTS, 400, "[{\"message\":\"Your query request was running for too long.\","
                + "\"errorCode\":\"QUERY_TIMEOUT\"}]");

        assertThatThrownBy(() -> service.execute(source, CONTACTS))
                .hasMessageContaining("QUERY_TIMEOUT")
                .satisfies(e -> assertThat(SalesforceService.cutForTime(e.getCause())).isTrue());
    }

    @Test
    @DisplayName("자격증명이 틀리면 Salesforce 가 준 이유를 실은 연결 실패다 — 문장 거절이 아니다")
    void badCredentialsAreAConnectionFailure() {
        DbSource wrong = stub.dbSource(42L);
        wrong.setDbUserPw("not-the-secret");

        assertThatThrownBy(() -> service.testConnection(wrong))
                .isInstanceOf(BusinessException.class)
                .isNotInstanceOf(StatementRefusedException.class)
                .hasMessageContaining("invalid_client");
    }

    @Test
    @DisplayName("자식 관계 서브쿼리는 보내기 전에 거절한다 — 중첩 결과는 표가 아니다")
    void childSubqueryIsRefusedBeforeSending() {
        assertThatThrownBy(() -> service.execute(source, "SELECT Name, (SELECT LastName FROM Contacts) FROM Account"))
                .isInstanceOf(StatementRefusedException.class)
                .hasMessageContaining("자식 관계 서브쿼리");
        assertThat(stub.calls()).isEmpty();
    }

    @Test
    @DisplayName("읽을 수 있는 객체만 목록에 오른다")
    void listsQueryableObjectsOnly() {
        assertThat(service.listObjects(source)).extracting(SalesforceService.SObjectSummary::name)
                .containsExactly("Contact", "Account", "Opportunity");
    }

    @Test
    @DisplayName("federation 읽기는 첫 page 에서 전체 행 수를 알고, 흘리는 동안 다음 page 를 받는다")
    void federationReadKnowsTotalBeforeStreaming() throws Exception {
        stub.query(CONTACTS, 3, contact("003A", "Kim", "Acme"), contact("003B", "Lee", "Acme") + ","
                + contact("003C", "Park", "Acme"));

        FederationRead read = service.openFederationRead(source, CONTACTS);

        assertThat(read.totalRows()).isEqualTo(3);
        assertThat(stub.calls()).filteredOn(call -> call.contains("/query/")).isEmpty();
        List<Object[]> rows = new ArrayList<>();
        read.drainTo(2, new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
                rows.addAll(batch);
            }
        });
        assertThat(rows).hasSize(3);
    }
}
