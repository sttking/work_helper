package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.config.bootstrap.SchedulerLockSentinelInitializer;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.signal.SignalPolicy;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>Eval Case Suggestion 의 [반영] 이 케이스를 쓰고도 Suggestion 을 반영함으로 닫지 못하면 그 쓰기는
 * 남지 않는다.</b> Suggestion 은 미판정으로 남고, 다시 누른 반영은 케이스를 한 번만 등록한다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 쓰기가 커밋됐는지 물러졌는지는 반영이 자기 트랜잭션을 끝내야 보인다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class AnEvalCaseApplyThatCannotCloseWritesNothingTest extends BaseIntegrationTest {

    private static final String OPERATOR = "tc-close-fails-op";

    @Autowired private SuggestionStore store;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private SchedulerLockSentinelInitializer sentinels;
    @Autowired private SlVersionQueryService versionQueryService;
    @Autowired private SlVersionService slVersionService;
    @Autowired private QuviRuntimeConfigurationProvider configProvider;
    @Autowired private ObjectProvider<ComponentFactory> componentFactory;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private VersionWriteGuard versionWriteGuard;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private final AtomicBoolean closeFails = new AtomicBoolean();
    private Long universeId;
    private Long branchId;
    private SuggestionApplyService applyService;

    @BeforeEach
    void seed() {
        sentinels.run(null);
        universeId = universeRepository.save(Universe.builder().name("닫기 실패 반영 용").build()).getUniverseId();
        branchId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        // 닫기는 제 일을 다 한 뒤 실패한다 — 저장소 쓰기가 끝난 다음 트랜잭션이 깨지는 경우.
        SuggestionReviewService closingFails = new SuggestionReviewService(store, mock(SignalEventRepository.class),
                new SignalPolicy()) {
            @Override
            public Suggestion claim(Long universe, String id) {
                return reviewService.claim(universe, id);
            }

            @Override
            public void release(Long universe, String id) {
                reviewService.release(universe, id);
            }

            @Override
            public Suggestion resolve(Long universe, String id, Status to, String note, String actorId, String branch) {
                Suggestion resolved = reviewService.resolve(universe, id, to, note, actorId, branch);
                if (closeFails.getAndSet(false)) {
                    throw new IllegalStateException("Suggestion 을 쓰지 못했다");
                }
                return resolved;
            }
        };
        applyService = new SuggestionApplyService(closingFails, versionQueryService, configProvider, componentFactory,
                evalCrudService, mock(GoldSqlRunCheck.class), evalCaseRepository, textStoreService, versionWriteGuard,
                operator(), transactionManager);
    }

    private static UserRoleService operator() {
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.rolesOfUserId(OPERATOR)).thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN)));
        return roles;
    }

    @AfterEach
    void clear() {
        store.deleteUniverse(universeId);
    }

    @Test
    void aCloseThatFailsTakesTheRegisteredCaseWithIt_andTheNextPressRegistersOnce() {
        String id = store.append(new Suggestion(Source.SQL_AGENT, 0, universeId, "wf-close-fails", "asker",
                AgentSuggestionService.EVAL_CASE_TOOL,
                Map.of("question", "지난달 신규 계좌 수", "goldSql", "SELECT COUNT(*) FROM ACCT"), "지난달 신규 계좌 수",
                "이유", null, List.of(), Status.PENDING, null, null, null, null, LocalDateTime.now())).id();

        closeFails.set(true);
        assertThatThrownBy(() -> applyService.apply(universeId, id, branchId, null, false, OPERATOR))
                .isInstanceOf(IllegalStateException.class);

        assertThat(evalCaseRepository.findByVersionIdOrderByIdAsc(branchId)).isEmpty();
        assertThat(reviewService.require(universeId, id).status()).isEqualTo(Status.PENDING);

        SuggestionApplyService.Applied applied = applyService.apply(universeId, id, branchId, null, false, OPERATOR);

        assertThat(applied.suggestion().status()).isEqualTo(Status.APPLIED);
        assertThat(reviewService.require(universeId, id).status()).isEqualTo(Status.APPLIED);
        assertThat(evalCaseRepository.findByVersionIdOrderByIdAsc(branchId)).hasSize(1);
    }
}
