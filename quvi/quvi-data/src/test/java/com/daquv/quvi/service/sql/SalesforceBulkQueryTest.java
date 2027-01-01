package com.daquv.quvi.service.sql;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.SalesforceStub;
import com.daquv.quvi.util.CancelScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.daquv.quvi.fixture.SalesforceStub.field;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — quvi-data ↔ Salesforce Bulk API 2.0 query. 첫 REST page 가 알린 전체 행 수가 문턱을 넘는 federation 추출은 남은
 * REST page 를 받지 않고 Bulk query job 을 만들어, 끝나기를 기다린 뒤 결과 CSV 를 locator page 로 읽는다 — 값은 describe 의
 * 타입으로, 열은 SELECT 의 경로 이름으로. job 은 흘리기 시작할 때 만들고, 다 읽기 전에 그만두거나 중지되면 abort 한다. 집계처럼
 * Bulk 가 받지 않는 문장과 문턱 아래는 REST 로 읽는다.
 */
class SalesforceBulkQueryTest {

    private static final String SOQL = "SELECT Id, Account.Name, Amount, LastModifiedDate FROM Opportunity";

    private final SalesforceStub stub = new SalesforceStub()
            .describe("Opportunity", field("Id", "id"), field("Amount", "currency", 18, 2, null, null),
                    field("LastModifiedDate", "datetime"), field("AccountId", "reference", 0, 0, "Account", "Account"))
            .describe("Account", field("Id", "id"), field("Name", "string"));
    private final DbSource source = stub.dbSource(61L);

    @AfterEach
    void stop() {
        stub.close();
    }

    private SalesforceService service(long threshold) {
        return new SalesforceService(new EgressHttpClient(5_000L), 30, slot -> new byte[0], Clock.systemUTC(),
                threshold);
    }

    private static String opportunity(String id) {
        return "{\"Id\":\"" + id + "\",\"Account\":{\"Name\":\"Acme\"},\"Amount\":1.00,"
                + "\"LastModifiedDate\":\"2026-11-02T23:30:00.000+0000\"}";
    }

    private static final class Collect implements SqlExecutor.RowBatchHandler {
        final List<Object[]> rows = new ArrayList<>();
        final int enough;
        long skippedTotal = -1;

        Collect(int enough) {
            this.enough = enough;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows.addAll(batch);
        }

        @Override
        public boolean wantsMore() {
            return enough == 0 || rows.size() < enough;
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> lastRows) {
            skippedTotal = totalRows;
        }
    }

    @Test
    @DisplayName("문턱을 넘으면 Bulk job 의 CSV page 를 locator 로 읽고, 값은 describe 의 타입이다")
    void largeExtractionReadsTheBulkJob() throws Exception {
        stub.query(SOQL, 3, opportunity("006A"), opportunity("006X"))
                .bulk(SOQL,
                        "\"Id\",\"Account.Name\",\"Amount\",\"LastModifiedDate\"\n"
                                + "\"006A\",\"Acme, Inc.\",\"1250000.50\",\"2026-11-02T23:30:00.000Z\"\n"
                                + "\"006B\",\"\",\"\",\"\"\n",
                        "\"Id\",\"Account.Name\",\"Amount\",\"LastModifiedDate\"\n"
                                + "\"006C\",\"Say \"\"hi\"\"\",\"3\",\"2026-11-03T00:00:00.000Z\"\n");

        FederationRead read = service(2).openFederationRead(source, SOQL);
        assertThat(stub.calls()).noneMatch(call -> call.contains("/jobs/query"));
        Collect view = new Collect(0);
        read.drainTo(1000, view);

        assertThat(read.totalRows()).isEqualTo(3);
        assertThat(read.columns()).extracting(ColumnHeader::type)
                .containsExactly(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.TIMESTAMP_TZ);
        assertThat(view.rows).hasSize(3);
        assertThat(view.rows.get(0)).containsExactly("006A", "Acme, Inc.", new BigDecimal("1250000.50"),
                OffsetDateTime.of(2026, 11, 2, 23, 30, 0, 0, ZoneOffset.UTC));
        assertThat(view.rows.get(1)).containsExactly("006B", null, null, null);
        assertThat(view.rows.get(2)[1]).isEqualTo("Say \"hi\"");
        assertThat(stub.calls()).contains("POST /services/data/v62.0/jobs/query")
                .noneMatch(call -> call.startsWith("GET " + SalesforceStub.QUERY_PATH + "/"));
        assertThat(stub.abortedJobs()).isEmpty();
    }

    @Test
    @DisplayName("다 읽기 전에 그만 받으면 job 을 abort 한다")
    void stoppingEarlyAbortsTheJob() {
        stub.query(SOQL, 3, opportunity("006A"))
                .bulk(SOQL, "\"Id\",\"Account.Name\",\"Amount\",\"LastModifiedDate\"\n\"006A\",\"a\",\"1\",\"\"\n",
                        "\"Id\",\"Account.Name\",\"Amount\",\"LastModifiedDate\"\n\"006B\",\"b\",\"1\",\"\"\n");

        Collect view = new Collect(1);
        service(2).openFederationRead(source, SOQL).drainTo(1, view);

        assertThat(view.skippedTotal).isEqualTo(3);
        assertThat(stub.abortedJobs()).hasSize(1);
    }

    @Test
    @DisplayName("기다리는 동안 중지되면 job 을 abort 하고 중지로 끝난다")
    void cancelWhileWaitingAbortsTheJob() throws Exception {
        stub.query(SOQL, 3, opportunity("006A")).bulk(SOQL, "\"Id\"\n").holdBulkJobs();
        CancelScope scope = new CancelScope();
        SalesforceService service = service(2);

        CompletableFuture<Void> reading = CompletableFuture.runAsync(() -> {
            try (CancelScope.Registration bound = StatementCancelBinding.bind(scope)) {
                service.openFederationRead(source, SOQL).drainTo(10, new Collect(0));
            }
        });
        while (stub.calls().stream().noneMatch(call -> call.startsWith("GET /services/data/v62.0/jobs/query/"))) {
            Thread.onSpinWait();
        }
        scope.cancel();

        assertThatThrownBy(() -> reading.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(BusinessException.class);
        // abort 는 중지를 부른 쪽의 스레드가 보낸다 — 읽던 스레드가 먼저 끝날 수 있다.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (stub.abortedJobs().isEmpty() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(stub.abortedJobs()).hasSize(1);
    }

    @Test
    @DisplayName("문턱 아래와 집계는 REST 로 읽는다 — job 을 만들지 않는다")
    void belowThresholdOrAggregateStaysOnRest() {
        stub.query(SOQL, 1, opportunity("006A"));
        String aggregate = "SELECT Account.Name, SUM(Amount) FROM Opportunity GROUP BY Account.Name";
        stub.query(aggregate, 5, "{\"Name\":\"Acme\",\"expr0\":5}");

        service(2).openFederationRead(source, SOQL).drainTo(10, new Collect(0));
        service(2).openFederationRead(source, aggregate).drainTo(10, new Collect(0));

        assertThat(stub.calls()).noneMatch(call -> call.contains("/jobs/query"));
    }
}
