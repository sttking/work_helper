package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — gold 는 자기 실행 좌표를 들고, 그 좌표는 <b>편집으로 사라지지 않으며 자기
 * Universe 밖을 가리키지 못한다.</b>
 *
 * <p>좌표를 잃은 케이스는 실패하지 않는다 — 실행 시점 유도로 조용히 내려가, 소스가 여럿인 Universe
 * 에서는 그때부터 정답이 다른 DB 에서 나온다. 편집 요청이 좌표를 안 실을 수 있으므로(기대 종류에
 * 따라 gold 칸째로 감춰진다) 그 null 을 그대로 쓰면 케이스 하나 고칠 때마다 좌표가 지워진다.
 *
 * <p>지목은 화면이 보내는 값이라 그대로 믿지 않는다. 남의 Universe 의 binding 이 박히면 DB 제약도
 * 타입도 그것을 잡지 못하고, 그 케이스는 이후로 계속 범위 밖 DB 를 정답의 출처로 삼는다.
 *
 * Rule: TI-I56
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GoldSourceCoordinatePersistenceTest {

    private static final Long UNIVERSE_ID = 5L;
    private static final Long SOLE_BINDING = 41L;
    private static final Long DECLARED_BINDING = 42L;
    private static final Long OTHER_UNIVERSE_ID = 6L;
    private static final Long FOREIGN_BINDING = 43L;   // 다른 Universe 에 묶인 소스
    private static final Long FOLLOW_UP_BINDING = 44L;  // 후속 turn 만 겨누는 같은 Universe 의 소스
    private static final Integer EVAL_CASE_ID = 7;
    private static final Long BRANCH_ID = 70L;

    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private EvalCaseToolLimitRepository toolLimitRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private ExpressionEvalCaseLabelLoader expressionEvalCaseLabelLoader;
    @Mock private UniverseService universeService;
    @Mock private EvalCaseVersionService evalCaseVersionService;

    @InjectMocks private EvalCrudService service;

    @BeforeEach
    void setUp() {
        when(universeService.nameOf(UNIVERSE_ID)).thenReturn("u");
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).thenReturn(SOLE_BINDING);
        when(universeService.universeIdOfBinding(DECLARED_BINDING)).thenReturn(UNIVERSE_ID);
        when(universeService.universeIdOfBinding(FOREIGN_BINDING)).thenReturn(OTHER_UNIVERSE_ID);
        when(evalCaseVersionService.requireWritableVersion(any(), any())).thenReturn(BRANCH_ID);
        when(evalCaseVersionService.nextDisplayNo(BRANCH_ID)).thenReturn(1);
        when(evalCaseVersionService.requireWritableCase(EVAL_CASE_ID)).thenReturn(storedCase());
        when(evalCaseRepository.saveAll(any())).thenAnswer(inv -> {
            List<EvalCase> tests = inv.getArgument(0);
            for (EvalCase t : tests) {
                ReflectionTestUtils.setField(t, "id", EVAL_CASE_ID);
            }
            return tests;
        });
        when(evalCaseRepository.findById(EVAL_CASE_ID)).thenReturn(Optional.of(storedCase()));
        when(evalCaseRepository.save(any(EvalCase.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("좌표를 안 준 등록은 소스가 하나면 유도해 박는다 — 그때는 유도가 정답과 같다")
    void add_withoutCoordinate_derivesFromSoleSource() {
        service.addEvalCases(new AddEvalCasesRequest(UNIVERSE_ID, BRANCH_ID, List.of(caseRequest(null))));

        assertThat(writtenGoldSourceId()).isEqualTo(SOLE_BINDING);
    }

    @Test
    @DisplayName("좌표를 준 등록은 그 값을 그대로 박는다 — 유도가 덮지 않는다")
    void add_withCoordinate_keepsDeclared() {
        service.addEvalCases(new AddEvalCasesRequest(UNIVERSE_ID, BRANCH_ID, List.of(caseRequest(DECLARED_BINDING))));

        assertThat(writtenGoldSourceId()).isEqualTo(DECLARED_BINDING);
    }

    @Test
    @DisplayName("좌표를 안 실은 편집은 저장돼 있던 좌표를 지우지 않는다")
    void update_withoutCoordinate_preservesStored() {
        EvalCase stored = storedCase();
        stored.setTurn0GoldSourceId(DECLARED_BINDING);
        when(evalCaseVersionService.requireWritableCase(EVAL_CASE_ID)).thenReturn(stored);

        service.updateEvalCase(EVAL_CASE_ID, caseRequest(null));

        assertThat(writtenGoldSourceId()).isEqualTo(DECLARED_BINDING);
    }

    @Test
    @DisplayName("좌표를 안 실은 편집은 후속 turn 에 저장돼 있던 좌표도 지우지 않는다 — 지우면 그 turn 의 gold 가 turn-0 소스에서 돈다")
    void update_withoutCoordinate_preservesStoredFollowUpCoordinate() {
        storedFollowUps("[{\"question\":\"그중 상위 3개만\",\"goldSql\":\"SELECT 1\",\"goldSourceId\":" + FOLLOW_UP_BINDING
                + ",\"trajectory\":{\"expectedCalls\":[{\"tool\":\"run_sql\"}]}}]");
        EvalCaseRequest edit = caseRequest(null);
        edit.setFollowUpTurns(List.of(new FollowUpTurn("그중 상위 3개만", "SELECT 1")));

        service.updateEvalCase(EVAL_CASE_ID, edit);

        FollowUpTurn written = writtenFollowUps().get(0);
        assertThat(written.getGoldSourceId()).isEqualTo(FOLLOW_UP_BINDING);
        // 편집 화면은 기대 Trajectory 를 싣는다 — 비워 보낸 것은 지운 것이라 되살리지 않는다.
        assertThat(written.getTrajectory()).isNull();
    }

    @Test
    @DisplayName("편집이 후속 turn 의 좌표를 실으면 저장된 좌표 대신 그 값이 남는다")
    void update_withFollowUpCoordinate_keepsDeclared() {
        storedFollowUps("[{\"question\":\"그중 상위 3개만\",\"goldSql\":\"SELECT 1\",\"goldSourceId\":" + FOLLOW_UP_BINDING + "}]");
        EvalCaseRequest edit = caseRequest(null);
        FollowUpTurn turn = new FollowUpTurn("그중 상위 3개만", "SELECT 1");
        turn.setGoldSourceId(DECLARED_BINDING);
        edit.setFollowUpTurns(List.of(turn));

        service.updateEvalCase(EVAL_CASE_ID, edit);

        assertThat(writtenFollowUps().get(0).getGoldSourceId()).isEqualTo(DECLARED_BINDING);
    }

    @Test
    @DisplayName("남의 Universe 의 좌표를 지목한 등록은 저장 시점에 거부된다 — 실행까지 미루지 않는다")
    void add_withForeignCoordinate_isRefused() {
        assertThatThrownBy(() -> service.addEvalCases(
                new AddEvalCasesRequest(UNIVERSE_ID, BRANCH_ID, List.of(caseRequest(FOREIGN_BINDING)))))
                .isInstanceOf(BusinessException.class);

        verify(evalCaseRepository, never()).save(argThat(t -> FOREIGN_BINDING.equals(t.getTurn0GoldSourceId())));
    }

    @Test
    @DisplayName("남의 Universe 의 좌표를 지목한 편집도 같은 자리에서 거부된다")
    void update_withForeignCoordinate_isRefused() {
        assertThatThrownBy(() -> service.updateEvalCase(EVAL_CASE_ID, caseRequest(FOREIGN_BINDING)))
                .isInstanceOf(BusinessException.class);
    }

    // ===== fixtures =====

    private void storedFollowUps(String json) {
        when(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(EVAL_CASE_ID),
                EvalCrudService.FIELD_FOLLOW_UP_TURNS)).thenReturn(json);
    }

    private List<FollowUpTurn> writtenFollowUps() {
        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(textStoreService, atLeastOnce()).write(eq(TextStoreEntityType.EVAL_CASE),
                eq(String.valueOf(EVAL_CASE_ID)), eq(EvalCrudService.FIELD_FOLLOW_UP_TURNS), value.capture());
        return EvalCrudService.parseFollowUpTurns(EVAL_CASE_ID, value.getValue());
    }

    private Long writtenGoldSourceId() {
        ArgumentCaptor<EvalCase> row = ArgumentCaptor.forClass(EvalCase.class);
        verify(evalCaseRepository, atLeastOnce()).save(row.capture());
        return row.getValue().getTurn0GoldSourceId();
    }

    private static EvalCaseRequest caseRequest(Long goldSourceId) {
        EvalCaseRequest tc = new EvalCaseRequest();
        tc.setInputQuestion("주문 건수는?");
        tc.setGoldSql("SELECT COUNT(*) FROM orders");
        tc.setGoldSourceId(goldSourceId);
        return tc;
    }

    private static EvalCase storedCase() {
        EvalCase t = EvalCase.builder().universeId(UNIVERSE_ID).versionId(BRANCH_ID).displayNo(1).build();
        ReflectionTestUtils.setField(t, "id", EVAL_CASE_ID);
        return t;
    }
}
