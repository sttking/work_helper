package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.ResultRowCapExceededException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.approval.PermitService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 결과 저장소 창 안의 page 는 저장된 행을 그대로 주고, 창을 넘는 page 는 그 항목의 문장을
 *          <b>page 를 요청한 사람의 신원으로</b> 다시 읽어 주며 다시 읽었다는 표시(requeriedAt)를 든다. 다시 돌릴 수
 *          없는 항목은 창을 넘어도 저장된 행을 준다. 전체 행 수는 어느 page 에서나 turn 의 값이다. 사람이 여는
 *          page 는 version 을 지목하지 않고(지금의 main), 채점·재개가 쓰는 전량 읽기는 turn 이 돈 version 을 넘긴다.
 *          앞 행을 한 번에 읽으면 page 상한에 깎이지 않고, 창을 넘으면 문장을 처음부터 <b>한 번만</b> 다시 읽는다.
 *          다시 읽은 page 는 그 요청자에게 새로 건 셰이핑의 고지를 든다.
 *
 * <p>다시 읽기의 관문(셰이핑·Masking)은 SQL 편집기와 한 벌이라 그쪽 test 가 잠근다 — 여기서는 그 경계에서 받은
 * 행을 흉내 낸다.
 *
 * <p>결과 파일 링크로 여는 행 전부는 여는 사람의 권한이다: 물은 사람은 자기 행을, 그 답의 Universe 의 다른 사람은 창 안이라도
 * 그 사람의 신원으로 다시 읽은 행을 받는다. 다른 Universe 사람과, 다시 돌릴 수 없는 항목을 여는 남은 받지 못한다. 그 답의
 * Universe 를 떠난 물은 사람도 받지 못하고, 받지 못할 사람에게는 링크를 열 수 있다고 말하지 않는다.
 *
 * <p>data 표면의 page 도 같은 규칙이다: 남의 답 항목은 창 안의 첫 page 라도, 그 사람이 운영자여도 저장 행(물은 사람의 Access
 * Rule 로 거른 행)이 아니라 그 사람의 신원으로 다시 읽은 행이고, 물은 사람의 행 수를 싣지 않는다. 그 답의 Universe 밖 사람과 다시
 * 돌릴 수 없는 항목을 여는 남은 거절되며, 거절된 읽기는 문장을 돌리지 않는다.
 *
 * <p>창은 그 항목이 저장할 때 남긴 행 수다 — inline 임계를 올린 뒤에도 옛 항목의 창 밖 구간은 다시 읽어, page 가 짧거나
 * 내려받기가 옛 창에서 끊기지 않는다.
 *
 * <p>소스가 앞 행만 주고 더 있다고 밝힌 항목은 받은 행이 창이다: 받은 행 끝의 page 도 뒤에 더 있다고 말하고, 그 뒤 page 는
 * 문장을 다시 읽으며, 다시 읽기가 끊겼는지가 그 page 의 "더 있음" 이다.
 *
 * <p>다시 읽기를 소스가 앞 행만 주고 끊었으면 그 행을 전체로 쓰는 전량 읽기(채점)는 거부한다 — 앞 행으로 낸 판정은 오류 없이 틀리다.
 *
 * <p>다시 읽어 내려받는 행 전부가 DB Source 의 결과 행 상한을 넘으면 그 거부는 행을 흘릴 것을 돌려주기 전에 온다 — 흘리기
 * 시작한 뒤의 거부는 상한과 좁히는 법을 사람에게 전하지 못한다.
 * 내려받기의 관문(조회 목적)은 그 셈보다 먼저다 — 관문이 거절할 내려받기는 물은 사람의 것이든 링크를 연 남의 것이든 원격 DB 에서
 * 문장을 돌리지 않는다.
 *
 * <p>창이 첫 page 보다 짧은 항목(소스가 앞 행만 줬거나 임계를 올리기 전에 저장했다)도 첫 page 는 답 시점의 행이다: 창
 * 끝까지 저장된 행을 주고 뒤에 더 있다고 말한다. 첫 page 가 아니면서 창을 한 행이라도 넘는 page 는 짧게 끊지 않고 그
 * 구간을 통째로 다시 읽는다.
 *
 * Rule: CW-C7, MSF-DC2, NR-C17, NR-C18, NR-I17, SX-C8
 */
class Nl2sqlResultRowsServiceTest extends BaseIntegrationTest {

    private static final int WINDOW = 3;
    private static final long SOURCE = 7L;
    private static final String OWNER = "u-rows-owner";
    private static final Long BRANCH = 42L;
    private static final List<ColumnHeader> N_COLS = List.of(new ColumnHeader("n", ColumnType.INTEGER));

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
    private TurnUniverseResolver turnUniverse;
    private DbBrowseService dbBrowse;
    private Nl2sqlResultRowsService rows;
    private final Map<String, DbBrowseService.StoredStatement> statements = new HashMap<>();

    @BeforeEach
    void setUp() {
        turnUniverse = mock(TurnUniverseResolver.class);
        storage = new Nl2sqlResultStorageService(resultRepository, textStoreService, textStoreRepository, rowStore,
                objectMapper, maskedValueRegistry, storedValueCipher, turnUniverse, mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW);
        UniverseService universes = mock(UniverseService.class);
        DbSource connection = mock(DbSource.class);
        when(connection.isActive()).thenReturn(true);
        when(universes.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(connection));
        dbBrowse = mock(DbBrowseService.class);
        rows = new Nl2sqlResultRowsService(storage, universes, dbBrowse, mock(PermitService.class));
        // 미리 세운다 — doAnswer(..).when(storedAs(..)) 안에서 처음 세우면 그 stubbing 이 끝나기 전에 다른 stubbing 이 끼어든다.
        storedAs(OWNER);
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void pageInsideTheWindowIsTheStoredRows() {
        String workflowId = seed("wf-rows-inside", SOURCE, 10);

        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 0, WINDOW);

        assertThat(values(page)).containsExactly(0, 1, 2);
        assertThat(page.getRequeriedAt()).isNull();
        assertThat(page.getRowCount()).isEqualTo(10);
    }

    @Test
    void pageBeyondTheWindowIsReadAgainAsTheRequester() {
        String workflowId = seed("wf-rows-beyond", SOURCE, 10);
        // 요청한 사람의 신원·그 구간으로 불렸을 때만 행이 온다 — 다른 신원이면 빈 page 가 된다.
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{103}, new Object[]{104}, new Object[]{105}));
            return false;
        }).when(storedAs(OWNER)).read(eq(3), eq(3), any());
        List<String> notices = AccessNotices.build(true, Set.of());
        when(storedAs(OWNER).accessNotices()).thenReturn(notices);

        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 3, WINDOW);

        assertThat(values(page)).containsExactly(103, 104, 105);
        assertThat(page.getRequeriedAt()).isNotNull();
        assertThat(page.getRowCount()).isEqualTo(10);
        // 다시 읽은 행은 이 요청자에게 지금 건 셰이핑의 고지를 든다 — 그 turn 의 답에 실린 고지로 대신하지 않는다.
        assertThat(page.getAccessNotices()).isEqualTo(notices);
    }

    @Test
    void pageStartingInsideTheWindowAndEndingPastItIsReadAgainWholeNotCutShort() {
        String workflowId = seed("wf-rows-crossing", SOURCE, 10);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{102}, new Object[]{103}, new Object[]{104}));
            return true;
        }).when(storedAs(OWNER)).read(eq(2), eq(3), any());

        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 2, WINDOW);

        assertThat(values(page)).containsExactly(102, 103, 104);
        assertThat(page.getRequeriedAt()).isNotNull();
        assertThat(page.isHasMore()).isTrue();
    }

    @Test
    void itemThatCannotRunAgainServesStoredRowsBeyondTheWindow() {
        String workflowId = seed("wf-rows-note", null, 10);
        doAnswer(inv -> {
            throw new AssertionError("다시 돌릴 수 없는 항목을 다시 읽었다");
        }).when(dbBrowse).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());

        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 3, WINDOW);

        assertThat(values(page)).containsExactly(3, 4, 5);
        assertThat(page.getRequeriedAt()).isNull();
    }

    @Test
    void leadingRowsBeyondTheWindowAreReadAgainOnceFromTheFirstRow() {
        String workflowId = seed("wf-rows-leading-beyond", SOURCE, 10);
        // 한 번의 다시 읽기가 처음부터 요청한 행 수만큼 — page 상한(WINDOW)으로 쪼개 여러 번 돌면 두 번째 호출이 실패한다.
        List<Integer> calls = new ArrayList<>();
        doAnswer(inv -> {
            calls.add(inv.getArgument(0));
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            List<Object[]> batch = new ArrayList<>();
            for (int n = 0; n < 8; n++) {
                batch.add(new Object[]{100 + n});
            }
            sink.onBatch(batch);
            return true;
        }).when(storedAs(OWNER)).read(eq(0), eq(8), any());

        Nl2sqlResultPageDto page = rows.leadingRows(workflowId, 0, 8);

        assertThat(calls).containsExactly(0);
        assertThat(values(page)).containsExactly(100, 101, 102, 103, 104, 105, 106, 107);
        assertThat(page.getRequeriedAt()).isNotNull();
        assertThat(page.getRowCount()).isEqualTo(10);
    }

    @Test
    void leadingRowsOfAnItemThatCannotRunAgainAreTheStoredRowsPastThePageCap() {
        String workflowId = seed("wf-rows-leading-note", null, 10);
        doAnswer(inv -> {
            throw new AssertionError("다시 돌릴 수 없는 항목을 다시 읽었다");
        }).when(dbBrowse).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());

        Nl2sqlResultPageDto page = rows.leadingRows(workflowId, 0, 8);

        assertThat(values(page)).containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
        assertThat(page.getRequeriedAt()).isNull();
        assertThat(page.isHasMore()).isTrue();
    }

    @Test
    void leadingRowsPastThePageCapThatReachTheEndSayNothingFollows() {
        // 첫 page 의 "더 있음" 을 그대로 내면 끝까지 읽은 표가 소스에서 끊긴 표로 읽힌다 — 파일 도구가 그 표를 덜 받았다고 알린다.
        String workflowId = seed("wf-rows-leading-end", null, 5);

        Nl2sqlResultPageDto page = rows.leadingRows(workflowId, 0, 8);

        assertThat(values(page)).containsExactly(0, 1, 2, 3, 4);
        assertThat(page.isHasMore()).isFalse();
    }

    @Test
    void leadingRowsInsideTheWindowAreTheStoredRows() {
        String workflowId = seed("wf-rows-leading-inside", SOURCE, WINDOW);

        Nl2sqlResultPageDto page = rows.leadingRows(workflowId, 0, 100);

        assertThat(values(page)).containsExactly(0, 1, 2);
        assertThat(page.getRequeriedAt()).isNull();
    }

    @Test
    void everyRowForATurnIsReadAgainWithThatTurnsVersion() {
        String workflowId = seed("wf-rows-all-version", SOURCE, 10);
        // 채점·재개는 turn 이 돈 version 을 넘긴다 — 그 version 으로 불렸을 때만 행이 온다.
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(7);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{0}, new Object[]{9}));
            return false;
        }).when(dbBrowse).readStoredStatement(any(), eq(OWNER), anyString(), eq(BRANCH), eq(0), anyInt(),
                eq(false), any());

        SqlResult all = rows.readAllRows(workflowId, 0, OWNER, BRANCH);

        assertThat(all.rows()).extracting(r -> r[0]).containsExactly(0, 9);
    }

    @Test
    void everyRowIsRefusedWhenTheSourceCutTheRereadToItsLeadingRows() {
        String workflowId = seed("wf-rows-all-cut", SOURCE, 10);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(7);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{0}, new Object[]{1}));
            return true;
        }).when(dbBrowse).readStoredStatement(any(), eq(OWNER), anyString(), isNull(), eq(0), anyInt(),
                eq(false), any());

        assertThatThrownBy(() -> rows.readAllRows(workflowId, 0, OWNER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("앞 행만");
    }

    @Test
    void aPageBeyondWhatAnOlderItemKeptIsReadAgainAfterTheThresholdIsRaised() {
        String workflowId = seed("wf-rows-raised-page", SOURCE, 10);
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW * 2);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{103}, new Object[]{104}, new Object[]{105}));
            return false;
        }).when(storedAs(OWNER)).read(eq(3), eq(3), any());

        Nl2sqlResultPageDto page = rows.page(workflowId, 0, 3, WINDOW);

        assertThat(values(page)).containsExactly(103, 104, 105);
        assertThat(page.getRequeriedAt()).isNotNull();
    }

    @Test
    void everyRowOfAnOlderItemIsReadAgainWhenTheRaisedThresholdCoversItsRowCount() {
        String workflowId = seed("wf-rows-raised-all", SOURCE, WINDOW + 2);
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW * 2);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(7);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{0}, new Object[]{1}, new Object[]{2}, new Object[]{3},
                    new Object[]{4}));
            return false;
        }).when(dbBrowse).readStoredStatement(any(), eq(OWNER), anyString(), isNull(), eq(0), anyInt(),
                eq(false), any());

        SqlResult all = rows.readAllRows(workflowId, 0, OWNER, null);

        assertThat(all.rows()).extracting(r -> r[0]).containsExactly(0, 1, 2, 3, 4);
    }

    @Test
    void theAskerOpeningTheLinkGetsTheirOwnStoredRows() {
        String workflowId = seed("wf-link-asker", SOURCE, WINDOW);
        when(turnUniverse.answeredWhere(workflowId, OWNER)).thenReturn(true);

        assertThat(streamed(rows.allRowsAsViewer(workflowId, 0))).containsExactly(0, 1, 2);
        assertThat(rows.openableAsViewer(workflowId, 0)).isTrue();
    }

    @Test
    void theAskerWhoLeftTheAnswersUniverseGetsNothingFromTheLink() {
        String workflowId = seed("wf-link-asker-moved", SOURCE, WINDOW + 2);
        when(turnUniverse.answeredWhere(workflowId, OWNER)).thenReturn(false);

        assertThat(rows.openableAsViewer(workflowId, 0)).isFalse();
        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aColleagueOpeningTheLinkGetsRowsReadAgainAsThemEvenInsideTheWindow() {
        String workflowId = seed("wf-link-colleague", SOURCE, WINDOW);
        UserFixtures.setAuthentication(UserFixtures.createUser("u-rows-colleague"));
        when(turnUniverse.answeredWhere(workflowId, "u-rows-colleague")).thenReturn(true);
        // 여는 사람의 신원으로 문장을 준비하는지만 본다 — 그 자리에서 멈추게 해, 저장된 행(물은 사람의 권한)을 흘리지 않았음을 확인한다.
        when(dbBrowse.prepareStoredStatement(any(), eq("u-rows-colleague"), anyString(), isNull(), eq(true)))
                .thenThrow(new IllegalStateException("prepared as u-rows-colleague"));

        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0)).hasMessage("prepared as u-rows-colleague");
        assertThat(rows.openableAsViewer(workflowId, 0)).isTrue();
    }

    @Test
    void someoneOfAnotherUniverseGetsNothing() {
        String workflowId = seed("wf-link-outsider", SOURCE, WINDOW);
        UserFixtures.setAuthentication(UserFixtures.createUser("u-rows-outsider"));

        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    void anItemThatCannotRunAgainGoesOnlyToTheAsker() {
        String workflowId = seed("wf-link-note", null, WINDOW);
        UserFixtures.setAuthentication(UserFixtures.createUser("u-rows-colleague"));
        when(turnUniverse.answeredWhere(workflowId, "u-rows-colleague")).thenReturn(true);

        assertThat(rows.openableAsViewer(workflowId, 0)).isFalse();
        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    void everyRowOverTheResultRowCapIsRefusedBeforeTheDownloadOpens() {
        String workflowId = seed("wf-rows-over-cap", SOURCE, 10);
        doAnswer(inv -> {
            throw new ResultRowCapExceededException(5);
        }).when(storedAs(OWNER)).requireUnderRowCap();

        assertThatThrownBy(() -> rows.allRows(workflowId, 0)).isInstanceOf(ResultRowCapExceededException.class);
    }

    @Test
    void aDownloadTheGateRefusesRunsNothingOnTheSourceForTheAskerOrAColleague() {
        String workflowId = seed("wf-rows-gate-refused", SOURCE, 10);
        String colleague = "u-rows-gate-colleague";
        when(turnUniverse.answeredWhere(workflowId, colleague)).thenReturn(true);
        // 결과 행 상한의 셈은 문장을 원격 DB 에서 끝까지 돌린다 — 관문이 거절할 내려받기에서 여기 닿으면 안 된다.
        for (String person : List.of(OWNER, colleague)) {
            DbBrowseService.StoredStatement statement = storedAs(person);
            doAnswer(inv -> {
                throw new AssertionError("관문이 거절한 내려받기의 문장을 " + person + " 의 신원으로 돌렸다");
            }).when(statement).requireUnderRowCap();
        }
        BusinessException refusal = new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED);
        Runnable gate = () -> {
            throw refusal;
        };

        assertThatThrownBy(() -> rows.allRowsForAsker(workflowId, 0, gate)).isSameAs(refusal);
        UserFixtures.setAuthentication(UserFixtures.createUser(colleague));
        assertThatThrownBy(() -> rows.allRowsAsViewer(workflowId, 0, gate)).isSameAs(refusal);
    }

    @Test
    void aColleaguePagingTheDataSurfaceGetsRowsReadAgainAsThemEvenOnTheStoredFirstPage() {
        String workflowId = seed("wf-surface-colleague", SOURCE, 10);
        String colleague = "u-surface-colleague";
        UserFixtures.setAuthentication(UserFixtures.createUser(colleague));
        when(turnUniverse.answeredWhere(workflowId, colleague)).thenReturn(true);
        // 그 사람의 Access Rule 이 남긴 행 — 저장 행(0, 1, 2)과 값으로 갈린다.
        readsAs(colleague, 0, WINDOW, false, 900, 901);

        Nl2sqlResultPageDto page = rows.pageAsViewer(workflowId, 0, 0, WINDOW);

        assertThat(values(page)).containsExactly(900, 901);
        assertThat(page.getRequeriedAt()).isNotNull();
        assertThat(page.getRowCount()).isNull();
    }

    @Test
    void anOperatorPagingTheDataSurfaceGetsTheFirstPageReadAgainAsThemNotTheAskersStoredRows() {
        String workflowId = seed("wf-surface-operator", SOURCE, 10);
        String operator = "u-surface-operator";
        UserFixtures.setAuthentication(UserFixtures.createUser(operator), Set.of(QuviRole.UNIVERSE_ADMIN));
        when(turnUniverse.answeredWhere(workflowId, operator)).thenReturn(true);
        readsAs(operator, 0, WINDOW, true, 700, 701, 702);

        Nl2sqlResultPageDto page = rows.pageAsViewer(workflowId, 0, 0, WINDOW);

        assertThat(values(page)).containsExactly(700, 701, 702);
        assertThat(page.isHasMore()).isTrue();
        // 행 경로(REST)는 운영 화면의 규칙 그대로 — 운영자에게 저장 행을 준다.
        assertThat(values(rows.page(workflowId, 0, 0, WINDOW))).containsExactly(0, 1, 2);
    }

    @Test
    void theAskerPagingTheDataSurfaceGetsTheirOwnStoredRows() {
        String workflowId = seed("wf-surface-asker", SOURCE, 10);

        Nl2sqlResultPageDto page = rows.pageAsViewer(workflowId, 0, 0, WINDOW);

        assertThat(values(page)).containsExactly(0, 1, 2);
        assertThat(page.getRequeriedAt()).isNull();
        assertThat(page.getRowCount()).isEqualTo(10);
    }

    @Test
    void theDataSurfaceRefusesSomeoneOutsideTheAnswersUniverseAndAnItemThatCannotRunAgainWithoutRunningIt() {
        String outside = seed("wf-surface-outsider", SOURCE, 10);
        String note = seed("wf-surface-note", null, 10);
        String colleague = "u-surface-refused";
        UserFixtures.setAuthentication(UserFixtures.createUser(colleague), Set.of(QuviRole.SYSTEM_ADMIN));
        when(turnUniverse.answeredWhere(note, colleague)).thenReturn(true);
        DbBrowseService.StoredStatement statement = storedAs(colleague);
        doAnswer(inv -> {
            throw new AssertionError("거절할 읽기의 문장을 돌렸다");
        }).when(statement).read(anyInt(), anyInt(), any());

        assertThatThrownBy(() -> rows.pageAsViewer(outside, 0, 0, WINDOW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        assertThatThrownBy(() -> rows.pageAsViewer(note, 0, 0, WINDOW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
        assertThatThrownBy(() -> rows.leadingRowsAsViewer(note, 0, 2, () -> { }))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aColleaguesOneReadIsReadAgainAsThemAfterTheGate() {
        String workflowId = seed("wf-surface-one-read", SOURCE, 10);
        String colleague = "u-surface-one-read";
        UserFixtures.setAuthentication(UserFixtures.createUser(colleague));
        when(turnUniverse.answeredWhere(workflowId, colleague)).thenReturn(true);
        readsAs(colleague, 0, 2, true, 800, 801);
        List<String> order = new ArrayList<>();
        doAnswer(inv -> {
            order.add("prepare");
            return storedAs(colleague);
        }).when(dbBrowse).prepareStoredStatement(any(), eq(colleague), anyString(), isNull(), eq(true));

        Nl2sqlResultPageDto page = rows.leadingRowsAsViewer(workflowId, 0, 2, () -> order.add("gate"));

        assertThat(values(page)).containsExactly(800, 801);
        assertThat(page.getRowCount()).isNull();
        assertThat(order).containsExactly("gate", "prepare");
    }

    // 그 사람의 신원·그 구간으로 불렸을 때만 그 행이 온다.
    private void readsAs(String userId, int offset, int limit, boolean more, int... values) {
        DbBrowseService.StoredStatement statement = storedAs(userId);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            List<Object[]> batch = new ArrayList<>();
            for (int v : values) {
                batch.add(new Object[]{v});
            }
            sink.onBatch(batch);
            return more;
        }).when(statement).read(eq(offset), eq(limit), any());
    }

    private static List<Integer> streamed(Nl2sqlResultRowsService.RowStream stream) {
        List<Integer> out = new ArrayList<>();
        stream.stream(columns -> { }, page -> page.forEach(row -> out.add(((Number) row[0]).intValue())));
        return out;
    }

    @Test
    void itemTheSourceCutSaysMoreAtItsLastReceivedRowAndReadsAgainPastIt() {
        String workflowId = seed("wf-rows-cut", SOURCE, 2, true);
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{2}, new Object[]{3}));
            return true;
        }).when(storedAs(OWNER)).read(eq(2), eq(2), any());
        doAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(N_COLS);
            sink.onBatch(List.<Object[]>of(new Object[]{4}));
            return false;
        }).when(storedAs(OWNER)).read(eq(4), eq(2), any());

        Nl2sqlResultPageDto received = rows.page(workflowId, 0, 0, 2);
        Nl2sqlResultPageDto next = rows.page(workflowId, 0, 2, 2);
        Nl2sqlResultPageDto last = rows.page(workflowId, 0, 4, 2);

        assertThat(values(received)).containsExactly(0, 1);
        assertThat(received.isHasMore()).as("받은 행 끝이어도 소스가 더 있다고 했다").isTrue();
        assertThat(received.getRequeriedAt()).isNull();
        assertThat(received.getRowCount()).isEqualTo(2);
        assertThat(values(next)).containsExactly(2, 3);
        assertThat(next.isHasMore()).isTrue();
        assertThat(next.getRequeriedAt()).isNotNull();
        assertThat(values(last)).containsExactly(4);
        assertThat(last.isHasMore()).isFalse();
    }

    @Test
    void firstPageOfAnItemTheSourceCutShortOfThePageIsTheStoredRows() {
        String workflowId = seed("wf-rows-cut-short", SOURCE, 2, true);
        failOnReread();

        Nl2sqlResultPageDto first = rows.page(workflowId, 0, 0, WINDOW);

        assertThat(values(first)).containsExactly(0, 1);
        assertThat(first.getRequeriedAt()).isNull();
        assertThat(first.isHasMore()).isTrue();
    }

    @Test
    void firstPageOfAnOlderItemIsTheStoredRowsAfterTheThresholdIsRaised() {
        String workflowId = seed("wf-rows-raised-first", SOURCE, 10);
        ReflectionTestUtils.setField(storage, "inlineThresholdRows", WINDOW * 2);
        failOnReread();

        Nl2sqlResultPageDto first = rows.page(workflowId, 0, 0, WINDOW * 2);

        assertThat(values(first)).containsExactly(0, 1, 2);
        assertThat(first.getRequeriedAt()).isNull();
        assertThat(first.isHasMore()).isTrue();
    }

    private void failOnReread() {
        doAnswer(inv -> {
            throw new AssertionError("창 안의 첫 page 를 다시 읽었다");
        }).when(dbBrowse).prepareStoredStatement(any(), anyString(), anyString(), any(), anyBoolean());
    }

    @Test
    void wholeItemSaysMoreOnlyBeforeItsLastRow() {
        String workflowId = seed("wf-rows-whole", SOURCE, 3);

        assertThat(rows.page(workflowId, 0, 0, 2).isHasMore()).isTrue();
        assertThat(rows.page(workflowId, 0, 2, 1).isHasMore()).isFalse();
    }

    // 그 사람의 신원·지금의 main 으로 가린 채 준비한 문장 — 다른 신원·version 으로 준비하면 이 문장이 아니라 null 이 온다.
    private DbBrowseService.StoredStatement storedAs(String userId) {
        return statements.computeIfAbsent(userId, id -> {
            DbBrowseService.StoredStatement statement = mock(DbBrowseService.StoredStatement.class);
            when(statement.accessNotices()).thenReturn(List.of());
            when(dbBrowse.prepareStoredStatement(any(), eq(id), anyString(), isNull(), eq(true))).thenReturn(statement);
            return statement;
        });
    }

    private String seed(String workflowId, Long universeSourceId, int rowCount) {
        return seed(workflowId, universeSourceId, rowCount, false);
    }

    private String seed(String workflowId, Long universeSourceId, int rowCount, boolean sourceTruncated) {
        List<Object[]> data = new ArrayList<>();
        for (int n = 0; n < rowCount; n++) {
            data.add(new Object[]{n});
        }
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(), new SqlResult(N_COLS, data, sourceTruncated));
        item.setExecIndex(0);
        item.setUniverseSourceId(universeSourceId);
        item.setSourceTruncated(sourceTruncated);
        storage.saveItem(workflowId, OWNER, item);
        storage.finalizeTurn(workflowId, OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        return workflowId;
    }

    private static List<Integer> values(Nl2sqlResultPageDto page) {
        List<Integer> out = new ArrayList<>();
        for (Object[] row : page.getRows()) {
            out.add(((Number) row[0]).intValue());
        }
        return out;
    }
}
