package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.approval.PermitService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.eval.ResultComparison;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 채점은 같은 pred 항목을 힙의 결과로 받든 결과 저장소에서 다시 읽든 같은 칸을 받아, 같은 gold 에
 * 같은 판정을 낸다. 다시 돌릴 수 없는 항목(조립 문장)은 행 전부를 결과 저장소에 남기고, 행이 inline 임계를 넘으면 채점이
 * 그 저장본을 읽는다 — 날짜·시각 칸이 저장 형식의 글자로, 넓은 DECIMAL·REAL 칸이 double 로 돌아오면 힙으로 받았을 때
 * 통과하던 같은 답이 행 수만 늘어 Fail 이 된다. 날짜처럼 보이는 문자열 칸은 문자열 그대로다.
 *
 * Rule: SE-I5, SE-I79
 */
class StoredPredGradesLikeTheCarrierTest extends BaseIntegrationTest {

    private static final int WINDOW = 3;
    private static final String OWNER = "u-stored-pred";
    private static final String SQL = "SELECT d, ts, ts0, ldt, tz, t, ttz, amount, ratio, code FROM t";
    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("d", ColumnType.DATE),
            new ColumnHeader("ts", ColumnType.TIMESTAMP),
            new ColumnHeader("ts0", ColumnType.TIMESTAMP),
            new ColumnHeader("ldt", ColumnType.TIMESTAMP),
            new ColumnHeader("tz", ColumnType.TIMESTAMP_TZ),
            new ColumnHeader("t", ColumnType.TIME),
            new ColumnHeader("ttz", ColumnType.TIME_TZ),
            new ColumnHeader("amount", ColumnType.DECIMAL, 38, 2),
            new ColumnHeader("ratio", ColumnType.REAL),
            new ColumnHeader("code", ColumnType.VARCHAR));

    @Autowired
    private Nl2sqlResultRepository resultRepository;
    @Autowired
    private TextStoreService textStoreService;
    @Autowired
    private TextStoreRepository textStoreRepository;
    @Autowired
    private Nl2sqlResultRowStore rowStore;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private MaskedValueRegistry maskedValueRegistry;
    @Autowired
    private StoredValueCipher storedValueCipher;

    private Nl2sqlResultStorageService storage;
    private Nl2sqlResultRowsService rows;

    @BeforeEach
    void setUp() {
        storage = new Nl2sqlResultStorageService(resultRepository, textStoreService, textStoreRepository, rowStore,
                objectMapper, maskedValueRegistry, storedValueCipher, mock(TurnUniverseResolver.class), mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW);
        DbBrowseService dbBrowse = mock(DbBrowseService.class);
        doAnswer(inv -> {
            throw new AssertionError("다시 돌릴 수 없는 항목을 다시 읽었다");
        }).when(dbBrowse).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());
        rows = new Nl2sqlResultRowsService(storage, mock(UniverseService.class), dbBrowse, mock(PermitService.class));
    }

    @Test
    void anAssemblyPredReadBackFromResultStorageGetsTheVerdictItGotFromTheHeap() throws Exception {
        // 조립 엔진이 돌려주는 값의 타입 그대로 — 저장 형식을 거치면 날짜는 글자, 넓은 소수는 double 이 된다.
        SqlResult carrier = new SqlResult(COLUMNS, cells());
        String workflowId = seedAssembly("wf-stored-pred-cells", carrier);

        SqlResult stored = rows.readAllRows(workflowId, 0, OWNER, null);

        SqlEvalResult fromHeap = compare(new SqlResult(COLUMNS, cells()), carrier);
        SqlEvalResult fromStorage = compare(new SqlResult(COLUMNS, cells()), stored);
        assertThat(fromHeap.getVerdict()).isEqualTo(Verdict.PASS);
        ObjectMapper json = JsonMappers.DATE_AS_STRING;
        assertThat(json.writeValueAsString(fromStorage)).isEqualTo(json.writeValueAsString(fromHeap));
        assertThat(stored.rowCount()).isEqualTo(carrier.rowCount());
        for (int r = 0; r < carrier.rowCount(); r++) {
            for (int c = 0; c < COLUMNS.size(); c++) {
                Object written = carrier.rows().get(r)[c];
                Object read = stored.rows().get(r)[c];
                assertThat(read).as("row %d col %s", r, COLUMNS.get(c).name()).hasSameClassAs(written);
                assertThat(read).as("row %d col %s", r, COLUMNS.get(c).name()).isEqualTo(written);
                assertThat(read.toString()).as("row %d col %s", r, COLUMNS.get(c).name())
                        .isEqualTo(written.toString());
            }
        }
    }

    private static List<Object[]> cells() {
        List<Object[]> out = new ArrayList<>();
        for (int n = 0; n < WINDOW + 2; n++) {
            out.add(new Object[]{
                    LocalDate.of(2024, 1, 1 + n),
                    Timestamp.valueOf(LocalDateTime.of(2024, 1, 1 + n, 10, 30, 15)),
                    Timestamp.valueOf(LocalDateTime.of(2024, 1, 1 + n, 0, 0)),
                    LocalDateTime.of(2024, 3, 1 + n, 0, 0, 0, 123_000_000),
                    OffsetDateTime.of(2024, 1, 1 + n, 1, 30, 0, 0, ZoneOffset.UTC),
                    LocalTime.of(10, 30 + n),
                    OffsetTime.of(10, 30, 0, 0, ZoneOffset.ofHours(9)),
                    new BigDecimal("12345678901234567.8" + n),
                    0.1f + n,
                    "2024-01-0" + (1 + n)});
        }
        return out;
    }

    private String seedAssembly(String workflowId, SqlResult result) {
        QueryResult item = new QueryResult(SQL, List.of(), result);
        item.setExecIndex(0);
        item.setFederationAssembly(true);
        storage.saveItem(workflowId, OWNER, item);
        storage.finalizeTurn(workflowId, OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        return workflowId;
    }

    private static SqlEvalResult compare(SqlResult gold, SqlResult pred) {
        return ResultComparison.compare(SQL, SQL, "postgres", gold, pred, EvalOptions.builder().build(),
                (table, column) -> Optional.empty());
    }
}
