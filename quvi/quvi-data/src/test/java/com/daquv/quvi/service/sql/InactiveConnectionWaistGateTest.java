package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 비활성 DbSource 으로는 고객 DB 에 SQL 이 나가지 않는다. 사용자 경계에서 이미
 * 거르지만 그 경계를 <b>거치지 않는</b> 실행 경로가 있다: Setting 에서 DbSource 를 직접 꺼내는 호출부와,
 * 체크포인트가 들고 있던 id 로 연결을 다시 여는 대화 재개다. 그 우회를 재현해, 실제로 커넥션을
 * 여는 지점이 마지막 방어선으로 서 있는지 잠근다.
 *
 * <p>⚠️ DbSource 진단(test connection)은 일부러 이 방어선 바깥이다. 게이트를 진단 경로까지 밀면
 * 운영자가 비활성 DbSource 를 고쳐서 되살릴 방법이 없어진다 — 여기에 진단 케이스를 추가하지 말 것.
 *
 * Rule: DB-I6, UNI-A5
 */
class InactiveConnectionWaistGateTest {

    private static DbSource inactive(DbSource conn) {
        conn.setStatus(DbSource.STATUS_DEACTIVE);
        return conn;
    }

    private static DbSource inactiveProxy() {
        return DbSource.builder()
                .id(77L)
                .dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.PROXY)
                .host("http://gateway.internal:8080")
                .status(DbSource.STATUS_DEACTIVE)
                .build();
    }

    private static DbSource inactiveBigQuery() {
        return DbSource.builder()
                .id(78L)
                .dbType(DbType.BIGQUERY)
                .connectionType(ConnectionType.JDBC)
                .databaseName("some-project")
                .status(DbSource.STATUS_DEACTIVE)
                .build();
    }

    @Test
    @DisplayName("직결: 비활성 연결로 JDBC 풀을 열지 않는다 — 사용자 경계를 우회해 들어와도")
    void jdbcWaistRejectsInactive() {
        DbSource conn = inactive(ConnectionFixtures.createPostgresConnection());

        assertThatThrownBy(() -> new JdbcTemplateResolver().getJdbcTemplateByConnection(conn))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    @DisplayName("위임: 비활성 연결로는 gateway 주소를 조립하지 않는다 — 실행·explain·스키마 공통")
    void customWaistRejectsInactive() {
        ProxyService service = new ProxyService(null, null, 0L);

        assertThatThrownBy(() -> service.fetchSchema(inactiveProxy(), "/schema/tables"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    @DisplayName("BigQuery: 비활성 연결로 client 를 만들지 않는다")
    void bigQueryWaistRejectsInactive() {
        assertThatThrownBy(() -> new BigQueryService().getBigQueryClient(inactiveBigQuery()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    @DisplayName("BigQuery: dataset·테이블 목록 조회도 비활성 거절을 연결 실패로 접지 않고 그대로 올린다")
    void bigQueryCatalogLookupKeepsInactiveRefusal() {
        BigQueryService service = new BigQueryService();

        assertThatThrownBy(() -> service.listDatasets(inactiveBigQuery()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
        assertThatThrownBy(() -> service.listTables(inactiveBigQuery(), "some_dataset"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    @DisplayName("활성 연결은 게이트를 통과한다 — 게이트가 전부를 막는 것이 아님을 대조로 잠근다")
    void activeConnectionPassesTheGate() {
        ProxyService service = new ProxyService(null, null, 0L);
        DbSource active = inactiveProxy();
        active.setStatus(DbSource.STATUS_ACTIVE);

        // 게이트를 지나 실제 전송 단계까지 갔다는 것만 확인한다(협력자가 null 이라 거기서 깨진다).
        // 여기서 진짜 요청을 보내면 테스트가 네트워크에 의존한다.
        assertThatThrownBy(() -> service.fetchSchema(active, "/schema/tables"))
                .isNotInstanceOf(BusinessException.class);
    }
}
