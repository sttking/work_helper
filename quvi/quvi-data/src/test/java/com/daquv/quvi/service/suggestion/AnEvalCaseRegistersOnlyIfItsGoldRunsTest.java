package com.daquv.quvi.service.suggestion;

import static org.mockito.Mockito.lenient;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.signal.SignalPolicy;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>새 Eval Case Suggestion 은 그 Branch 에서 Gold SQL 이 모두 돌아갈 때만 등록되고 닫힌다.</b> Gold 를
 * agent 가 썼어도 받지만, 정답·다른 정답·이어지는 turn 의 정답 중 하나라도 돌지 않으면 [반영] 은 아무것도 등록하지 않고
 * 그 사유를 돌려주며 Suggestion 은 열린 채 남는다.
 *
 * Rule: SG-I15
 */
class AnEvalCaseRegistersOnlyIfItsGoldRunsTest {

    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final String ID = "wf-tc:SQL_AGENT:0";
    private static final String BROKEN = "SELECT loan_exec_amt FROM loan";

    private final AtomicReference<Suggestion> stored = new AtomicReference<>();
    private boolean brokenRuns;
    private SuggestionApplyService service;

    @BeforeEach
    void setUp() {
        stored.set(new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, "wf-tc", "asker", "SuggestAddEvalCase",
                Map.of("question", "지점별 3분기 신규 대출 실행 금액",
                        "goldSql", "SELECT branch_cd, SUM(amt) FROM loan GROUP BY branch_cd",
                        "altGoldSqls", List.of(Map.of("sql", BROKEN, "reason", "실행 금액 컬럼으로 센다"))),
                "지점별 3분기 신규 대출 실행 금액", "조건이 정해졌다", null, List.of(), Suggestion.Status.PENDING,
                null, null, null, null, LocalDateTime.now()));
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.find(any(), anyString(), any(), anyInt())).thenAnswer(inv -> Optional.of(stored.get()));
        doAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return null;
        }).when(store).replace(any());
        // 반영 표시를 잡는 데 성공한다 — mock 은 기본으로 false(다른 반영이 잡고 있음)를 돌려준다.
        when(store.tryMarkApplying(any())).thenReturn(true);

        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        when(versions.findVersionById(anyLong())).thenReturn(Optional.empty());
        when(versions.findVersionById(BRANCH)).thenReturn(Optional.of(
                new LayerVersion(UNIVERSE, 2, "b", "op-branch", 3L, LayerVersionStatus.ACTIVE, "op")));

        AgentSqlService db = mock(AgentSqlService.class);
        AgentSqlService.Result ok = new AgentSqlService.Result(new SqlQueryResultDto(List.of(), List.of(), false,
                false, List.of(), List.of(), List.of()), null);
        when(db.read(any(), anyInt(), anyInt(), anyBoolean())).thenReturn(ok);
        when(db.read(argThat(s -> s != null && BROKEN.equals(s.sql())), anyInt(), anyInt(), anyBoolean()))
                .thenAnswer(inv -> {
                    if (brokenRuns) return ok;
                    throw new StatementRefusedException("Query Execution Failed: column \"loan_exec_amt\" does not exist",
                            new SQLException("column does not exist"));
                });
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.defaultDbSourceForTurn(anyString(), any())).thenReturn(Optional.of(mock(DbSource.class)));

        EvalCrudService tests = mock(EvalCrudService.class);
        when(tests.addEvalCases(any())).thenReturn(new AddEvalCasesResponse(true, "ok", 1, 0, null, List.of(), List.of()));

        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> factory = mock(ObjectProvider.class);
        service = new SuggestionApplyService(new SuggestionReviewService(store, mock(SignalEventRepository.class),
                new SignalPolicy()), versions, mock(QuviRuntimeConfigurationProvider.class), factory, tests,
                new GoldSqlRunCheck(db, connections, versions, mock(StatementSourcePlanner.class)), mock(EvalCaseRepository.class), mock(TextStoreService.class),
                mock(VersionWriteGuard.class), editor(),
                mock(PlatformTransactionManager.class));
    }

    @Test
    void anAlternativeGoldThatDoesNotRunLeavesItOpen_withTheReason() {
        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, BRANCH, null, false, "op"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Alternative Gold SQL 1")
                .hasMessageContaining("loan_exec_amt");
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
    }

    @Test
    void whenEveryGoldRuns_itRegistersAndCloses() {
        brokenRuns = true;

        SuggestionApplyService.Applied applied = service.apply(UNIVERSE, ID, BRANCH, null, false, "op");

        assertThat(applied.suggestion().status()).isEqualTo(Suggestion.Status.APPLIED);
        assertThat(stored.get().appliedBranch()).isEqualTo("op-branch");
    }

    // 큐에 항목이 없는 콘솔 카드도 같은 등록 길을 탄다 — 그 카드의 [Apply] 가 Gold 검사를 건너뛰는 둘째 길이 아니다.
    @Test
    void aConsoleCardWithoutQueueEntryIsHeldToTheSameGoldCheck() {
        Map<String, Object> args = stored.get().arguments();

        assertThatThrownBy(() -> service.applyNewEvalCase(UNIVERSE, BRANCH, args, "op"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Alternative Gold SQL 1")
                .hasMessageContaining("loan_exec_amt");

        brokenRuns = true;
        assertThat(service.applyNewEvalCase(UNIVERSE, BRANCH, args, "op").getAddedCount()).isEqualTo(1);
    }

    // 반영하는 사람은 Semantic Layer Editor 다 — 역할이 그 편집 도구를 싣지 않으면 반영은 실행 전에 거절된다.
    private static UserRoleService editor() {
        UserRoleService roles = mock(UserRoleService.class);
        lenient().when(roles.rolesOfUserId(any())).thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR)));
        return roles;
    }
}
