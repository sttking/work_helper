package com.daquv.quvi.service.federation;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.SalesforceStub;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.JdbcSubjectSessions;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.daquv.quvi.fixture.SalesforceStub.field;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Salesforce 추출도 그 source 가 알린 타입(객체 describe)으로 substrate 에 적재되고, 그 타입이 값을 잃지
 * 않는다: 금액은 원래 자릿수의 DECIMAL, 시각은 오프셋을 지닌 TIMESTAMPTZ, 날짜는 DATE 다. 여러 page 의 행이 한 slice 로 적재되고,
 * 관계 경로 컬럼은 쓴 경로 이름으로 조립 SQL 이 읽는다.
 *
 * Rule: FED-I1, FED-I2
 */
class FederationSalesforceMaterializeTest {

    private static final String WORKFLOW = "wf-sf";
    private static final String SOQL = "SELECT Id, Account.Name, Amount, CloseDate, LastModifiedDate FROM Opportunity"
            + " WHERE CloseDate = THIS_FISCAL_QUARTER";

    private final SalesforceStub stub = new SalesforceStub()
            .describe("Opportunity",
                    field("Id", "id"), field("Amount", "currency", 18, 2, null, null), field("CloseDate", "date"),
                    field("LastModifiedDate", "datetime"), field("AccountId", "reference", 0, 0, "Account", "Account"))
            .describe("Account", field("Id", "id"), field("Name", "string"));
    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());

    @AfterEach
    void stop() {
        substrate.shutdown();
        stub.close();
    }

    private static String opportunity(String id, String account, String amount) {
        return "{\"attributes\":{\"type\":\"Opportunity\"},\"Id\":\"" + id + "\",\"Account\":{\"Name\":\"" + account
                + "\"},\"Amount\":" + amount + ",\"CloseDate\":\"2026-11-30\","
                + "\"LastModifiedDate\":\"2026-11-02T23:30:00.000+0000\"}";
    }

    @Test
    @DisplayName("page 들이 한 slice 로 적재되고 금액·시각·날짜가 제 타입으로 남는다")
    void pagesLoadAsOneSliceWithLosslessTypes() {
        stub.query(SOQL, 3,
                opportunity("006A", "Acme", "1234567890123456.78") + "," + opportunity("006B", "Acme", "0.10"),
                opportunity("006C", "Globex", "99.99"));
        DbSource salesforce = stub.dbSource(7L);
        SqlExecutor sqlExecutor = new SqlExecutor(null, null,
                new SalesforceService(new EgressHttpClient(5_000L), 30, 20_000), null, JdbcSubjectSessions.off(), 0);
        FederationQueryExecutor executor = new FederationQueryExecutor(sqlExecutor, substrate,
                null, null, null, null, new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());

        FederationQueryExecutor.LoadedSlice loaded = executor.extractAndLoad(WORKFLOW, "user-1", salesforce,
                new FederationQueryExecutor.Extraction(ExecutableSqlFixtures.of(SOQL), "opportunities", null),
                null, null);

        assertThat(loaded.loaded()).isTrue();
        assertThat(loaded.rowCount()).isEqualTo(3);
        SqlResult types = substrate.query(WORKFLOW, "SELECT typeof(\"Account.Name\") AS name_type,"
                + " typeof(Amount) AS amount_type, typeof(CloseDate) AS date_type,"
                + " typeof(LastModifiedDate) AS modified_type FROM opportunities LIMIT 1");
        assertThat(types.rows().get(0)).containsExactly("VARCHAR", "DECIMAL(18,2)", "DATE",
                "TIMESTAMP WITH TIME ZONE");
        SqlResult values = substrate.query(WORKFLOW, "SELECT \"Account.Name\" AS account, CAST(SUM(Amount) AS VARCHAR) AS total,"
                + " CAST(MIN(epoch(LastModifiedDate)) AS BIGINT) AS modified FROM opportunities GROUP BY 1 ORDER BY 1");
        assertThat(values.rows()).extracting(row -> List.of(row[0], row[1], row[2])).containsExactly(
                List.of("Acme", "1234567890123456.88", 1793662200L),
                List.of("Globex", "99.99", 1793662200L));
    }
}
