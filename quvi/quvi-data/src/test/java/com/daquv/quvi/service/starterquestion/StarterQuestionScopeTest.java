package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.universe.UniverseScopeGuard;

import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Starter Question 은 <b>읽기는 fail-soft, 쓰기는 fail-closed</b> 다. 빈 화면의 장식이라
 * 범위 없는 계정에게 오류를 던지지 않고 빈 목록을 주지만, 반대로 문항을 심고 고치는 일은 남의 범위에
 * 문장을 꽂는 일이라 범위 게이트를 지난다.
 *
 * <p>순서 바꾸기도 여기서 잠근다: 두 행의 저장된 값만 맞바꾸면 옛 배포에서 값이 전부 같아(0) 순서가
 * 그대로다 — 지금 목록에서의 자리로 다시 매겨야 실제로 움직인다.
 *
 * Rule: AR-I17, SQ-A2, SQ-C1, SQ-C2, SQ-I3, SQ-I4, SQ-I6, SQ-I7, SQ-I9
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StarterQuestionScopeTest {

    private static final Long OWN = 3L;
    private static final Long SOMEONE_ELSE = 9L;

    @Mock private StarterQuestionRepository repository;
    @Mock private SettingService settingService;
    @Mock private UniverseScopeGuard scopeGuard;
    @Mock private GoldEvalCaseLookupService goldEvalCaseLookupService;
    @Mock private UniverseRepository universeRepository;
    @InjectMocks private StarterQuestionService starterQuestionService;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());
        when(repository.save(any(StarterQuestion.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ── 읽기 ──────────────────────────────────────────────────────────────────

    @Test
    void anAccountWithNoUniverseGetsAnEmptyListRatherThanAnError() {
        when(settingService.universeIdOf(any())).thenReturn(null);

        assertThat(starterQuestionService.listForCaller()).isEmpty();
    }

    @Test
    void theEmptyScreenOnlyGetsTheQuestionsThatAreTurnedOn() {
        when(settingService.universeIdOf(any())).thenReturn(OWN);
        when(repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(
                eq(OWN), eq(Boolean.TRUE)))
                .thenReturn(List.of(question(1L, "이번 달 장기재고 현황을 알려줘", 0)));

        assertThat(starterQuestionService.listForCaller())
                .extracting(StarterQuestion::getQuestion)
                .containsExactly("이번 달 장기재고 현황을 알려줘");
    }

    // ── 쓰기 ──────────────────────────────────────────────────────────────────

    @Test
    void questionsCannotBePlantedInSomeoneElsesUniverse() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireUniverse(SOMEONE_ELSE);

        assertThatThrownBy(() -> starterQuestionService.add(SOMEONE_ELSE, "남의 범위 질문"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void editingReachesTheGateThroughTheRowsOwnUniverse() {
        when(repository.findById(7L)).thenReturn(Optional.of(question(7L, "질문", 0, SOMEONE_ELSE)));
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireUniverse(SOMEONE_ELSE);

        assertThatThrownBy(() -> starterQuestionService.edit(OWN, 7L, "고친 질문"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aBlankQuestionIsRefused() {
        assertThatThrownBy(() -> starterQuestionService.add(OWN, "   "))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aUniverseHoldsOnlySoManyQuestions() {
        when(repository.countByUniverseId(OWN)).thenReturn((long) StarterQuestion.MAX_PER_UNIVERSE);

        assertThatThrownBy(() -> starterQuestionService.add(OWN, "한 줄 더"))
                .isInstanceOf(BusinessException.class);
    }

    /**
     * 동시에 더해도 상한을 넘지 않는다 — 늦은 쪽이 Universe 를 기다리는 동안 앞선 쪽이 상한의 마지막 칸을 채웠다면, 늦은 쪽은 그 문항까지
     * 세고 거절된다. 기다리기 전에 세어 두면 둘 다 하나 아래로 보고 상한을 넘긴다.
     */
    @Test
    void anAddWaitingOnASimultaneousOneCountsItAndIsRefusedAtTheCap() {
        long[] count = {StarterQuestion.MAX_PER_UNIVERSE - 1};
        when(repository.countByUniverseId(OWN)).thenAnswer(inv -> count[0]);
        when(universeRepository.lockForStarterQuestionWrite(OWN)).thenAnswer(inv -> {
            count[0]++;
            return Optional.empty();
        });

        assertThatThrownBy(() -> starterQuestionService.add(OWN, "한 줄 더"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(StarterQuestion.MAX_PER_UNIVERSE + "개까지");
    }

    /** 같은 문구도 같다 — 기다리는 동안 앞선 쪽이 같은 문구를 넣었다면, 늦은 쪽은 그것을 보고 거절된다. */
    @Test
    void anAddWaitingOnASimultaneousOneWithTheSameWordingIsRefused() {
        List<StarterQuestion> stored = new ArrayList<>();
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN)).thenReturn(stored);
        when(universeRepository.lockForStarterQuestionWrite(OWN)).thenAnswer(inv -> {
            stored.add(question(1L, "같은 질문", 0));
            return Optional.empty();
        });

        assertThatThrownBy(() -> starterQuestionService.add(OWN, "같은 질문"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 등록된");
    }

    /** gold 목록에서 같은 문항을 두 번 가져오는 것이 실제 경로다 — 화면에 같은 줄이 두 번 선다. */
    @Test
    void theSameWordingIsRefusedEvenWhenTheExistingOneIsHidden() {
        StarterQuestion hidden = question(1L, "이미 있는 질문", 0);
        hidden.setActive(false);
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(List.of(hidden));

        assertThatThrownBy(() -> starterQuestionService.add(OWN, "이미 있는 질문"))
                .isInstanceOf(BusinessException.class);
    }

    /**
     * 잠그는 주장: 같은 문구 하나라는 규칙을 <b>더하기와 고치기가 같이</b> 받는다. 한쪽만 막으면
     * 더하기로는 못 만드는 두 줄을 고치기로 만들 수 있고, 그 두 줄은 화면에서만 드러난다.
     */
    @Test
    void editingCannotSneakInTheDuplicateThatAddingRefuses() {
        when(repository.findById(2L)).thenReturn(Optional.of(question(2L, "둘째", 1)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(List.of(question(1L, "첫째", 0), question(2L, "둘째", 1)));

        assertThatThrownBy(() -> starterQuestionService.edit(OWN, 2L, "첫째"))
                .isInstanceOf(BusinessException.class);
    }

    /**
     * 고치기도 같은 락 아래서 본다 — 늦은 쪽이 Universe 를 기다리는 동안 앞선 쪽이 같은 문구를 더했다면(또는 다른 문항을 그 문구로
     * 고쳤다면), 늦은 쪽은 그것을 보고 거절된다. 기다리기 전에 목록을 읽어 두면 둘 다 검사를 지나 두 줄이 된다.
     */
    @Test
    void anEditWaitingOnASimultaneousOneWithTheSameWordingIsRefused() {
        List<StarterQuestion> stored = new ArrayList<>(List.of(question(2L, "둘째", 1)));
        when(repository.findById(2L)).thenReturn(Optional.of(question(2L, "둘째", 1)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenAnswer(inv -> new ArrayList<>(stored));
        when(universeRepository.lockForStarterQuestionWrite(OWN)).thenAnswer(inv -> {
            stored.add(question(3L, "같은 질문", 2));
            return Optional.empty();
        });

        assertThatThrownBy(() -> starterQuestionService.edit(OWN, 2L, "같은 질문"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 등록된");
    }

    /** 자기 문구는 충돌이 아니다 — 앞뒤 공백만 걷는 정상 수정이 자기 자신에 막히면 안 된다. */
    @Test
    void aQuestionKeepingItsOwnWordingIsNotAClash() {
        when(repository.findById(1L)).thenReturn(Optional.of(question(1L, "첫째", 0)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(List.of(question(1L, "첫째", 0)));

        assertThatCode(() -> starterQuestionService.edit(OWN, 1L, "  첫째 ")).doesNotThrowAnyException();
    }

    @Test
    void aNewQuestionLandsAtTheEndOfTheList() {
        when(repository.countByUniverseId(OWN)).thenReturn(2L);
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(List.of(question(1L, "첫째", 0), question(2L, "둘째", 4)));

        assertThat(starterQuestionService.add(OWN, "셋째").getSortOrder()).isEqualTo(5);
    }

    // ── 순서 ──────────────────────────────────────────────────────────────────

    @Test
    void movingUpSwapsWithTheNeighbourEvenWhenEveryStoredOrderIsTheSame() {
        List<StarterQuestion> stored = new ArrayList<>(List.of(
                question(1L, "첫째", 0), question(2L, "둘째", 0), question(3L, "셋째", 0)));
        when(repository.findById(3L)).thenReturn(Optional.of(stored.get(2)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(stored);

        starterQuestionService.moveUp(3L);

        assertThat(stored.get(2).getSortOrder()).isEqualTo(1);
        assertThat(stored.get(1).getSortOrder()).isEqualTo(2);
    }

    @Test
    void movingDownSwapsWithTheNeighbourBelow() {
        List<StarterQuestion> stored = new ArrayList<>(List.of(
                question(1L, "첫째", 0), question(2L, "둘째", 0), question(3L, "셋째", 0)));
        when(repository.findById(1L)).thenReturn(Optional.of(stored.get(0)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(stored);

        starterQuestionService.moveDown(1L);

        assertThat(stored.get(0).getSortOrder()).isEqualTo(1);
        assertThat(stored.get(1).getSortOrder()).isZero();
        assertThat(stored.get(2).getSortOrder()).isEqualTo(2);
    }

    @Test
    void movingPastTheEndLeavesTheListAlone() {
        List<StarterQuestion> stored = new ArrayList<>(List.of(
                question(1L, "첫째", 0), question(2L, "둘째", 1)));
        when(repository.findById(1L)).thenReturn(Optional.of(stored.get(0)));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN))
                .thenReturn(stored);

        assertThatCode(() -> starterQuestionService.moveUp(1L)).doesNotThrowAnyException();

        assertThat(stored.get(0).getSortOrder()).isZero();
        assertThat(stored.get(1).getSortOrder()).isEqualTo(1);
    }

    private static StarterQuestion question(Long id, String body, int sortOrder) {
        return question(id, body, sortOrder, OWN);
    }

    private static StarterQuestion question(Long id, String body, int sortOrder, Long universeId) {
        StarterQuestion q = StarterQuestion.builder()
                .universeId(universeId)
                .question(body)
                .sortOrder(sortOrder)
                .build();
        ReflectionTestUtils.setField(q, "starterQuestionId", id);
        return q;
    }
}
