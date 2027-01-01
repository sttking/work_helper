package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.universe.UniverseScopeGuard;

import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldCase;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 빈 채팅 화면은 운영자가 고정한 문항 아래에, 마지막 실행을 통과한 gold 를 정한 칸 수만큼 읽을
 * 때마다 새로 뽑아 세운다. 켜지 않으면 뽑지 않는다(제품은 문항을 심지 않는다).
 *
 * <p>함께 잠그는 것: 운영자가 내린 문항은 같은 문구의 gold 로 되살아나지 않는다 · 다시 뽑아도 다른 것이 나올 수
 * 없으면 [다른 질문] 을 세우지 않는다 · gold 를 못 읽어도 고정 문항은 선다 · 보여 줄 목록을 못 읽으면 오류가 아니라 빈
 * 목록이다 · 칸 수의 쓰기는 범위 게이트를 지난다.
 *
 * Rule: SQ-I3, SQ-I17, SQ-I18, SQ-I19
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StarterQuestionGoldDrawTest {

    private static final Long OWN = 3L;

    @Mock private com.daquv.quvi.repository.StarterQuestionRepository repository;
    @Mock private TextStoreService textStoreService;
    @Mock private SettingService settingService;
    @Mock private UniverseScopeGuard scopeGuard;
    @Mock private GoldEvalCaseLookupService goldEvalCaseLookupService;
    @Mock private UniverseRepository universeRepository;
    @Mock private UniverseConfigRepository universeConfigRepository;

    private UniverseConfig storedConfig;

    private UtteranceDrawStore utteranceDrawStore;
    private StarterQuestionService starterQuestionService;
    private StarterQuestionChatViewService chatViewService;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());
        utteranceDrawStore = new UtteranceDrawStore(textStoreService, universeConfigRepository);
        when(universeConfigRepository.findById(OWN)).thenAnswer(inv -> Optional.ofNullable(storedConfig));
        when(universeConfigRepository.save(any())).thenAnswer(inv -> storedConfig = inv.getArgument(0));
        lenient().when(universeConfigRepository.lockById(OWN)).thenAnswer(inv -> Optional.of(
                storedConfig != null ? storedConfig : UniverseConfig.builder().universeId(OWN).build()));
        doCallRealMethod().when(universeConfigRepository).editRow(any(), any());
        starterQuestionService = new StarterQuestionService(repository, textStoreService, settingService,
                scopeGuard, goldEvalCaseLookupService, utteranceDrawStore, universeRepository, universeConfigRepository);
        chatViewService = new StarterQuestionChatViewService(starterQuestionService, settingService,
                goldEvalCaseLookupService, utteranceDrawStore);
        when(settingService.universeIdOf(any())).thenReturn(OWN);
        pinned(question(1L, "너한테 할 수 있는 추천 질문 10개 알려줘", true));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ── 칸 수 ─────────────────────────────────────────────────────────────────

    @Test
    void aUniverseThatNeverTurnedItOnDrawsNothing() {
        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenReturn(List.of(gold(1, "통과한 질문", true)));

        StarterQuestionChatDto view = chatViewService.forCaller();

        assertThat(view.questions()).extracting(StarterQuestionChatDto.Item::question)
                .containsExactly("너한테 할 수 있는 추천 질문 10개 알려줘");
        assertThat(view.redrawable()).isFalse();
        verify(goldEvalCaseLookupService, never()).drawCandidates(any());
    }

    @Test
    void aSlotCountOutsideTheRangeIsReadWithinIt() {
        drawSlots(-1);
        assertThat(starterQuestionService.goldDrawOf(OWN)).isZero();
        drawSlots(99);
        assertThat(starterQuestionService.goldDrawOf(OWN)).isEqualTo(StarterQuestion.MAX_GOLD_DRAW);
    }

    @Test
    void savingTheSlotCountPassesTheUniverseGate() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED)).when(scopeGuard).requireUniverse(OWN);

        assertThatThrownBy(() -> starterQuestionService.saveGoldDraw(OWN, 2)).isInstanceOf(BusinessException.class);
        assertThat(starterQuestionService.goldDrawOf(OWN)).isZero();
    }

    @Test
    void aSlotCountOutsideTheRangeIsRefused() {
        assertThatThrownBy(() -> starterQuestionService.saveGoldDraw(OWN, -1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> starterQuestionService.saveGoldDraw(OWN, StarterQuestion.MAX_GOLD_DRAW + 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> starterQuestionService.saveGoldDraw(OWN, null)).isInstanceOf(BusinessException.class);
    }

    /** 0 은 Gold 칸 수만 비운다 — 끈 것과 처음부터 안 켠 것이 같은 모습이고, 발화 뽑기의 칸 수와 재료는 남는다. */
    @Test
    void zeroClearsTheSlotCountRatherThanStoringIt() {
        starterQuestionService.saveGoldDraw(OWN, 2);
        assertThat(starterQuestionService.goldDrawOf(OWN)).isEqualTo(2);

        starterQuestionService.saveGoldDraw(OWN, 0);
        assertThat(storedConfig.getStarterQuestionDrawCount()).isNull();
        verify(textStoreService, never()).deleteByEntity(any(), any());
        verify(textStoreService, never()).deleteByField(any(), any(), any());
    }

    // ── 뽑기 ──────────────────────────────────────────────────────────────────

    @Test
    void drawnGoldStandsBelowThePinnedQuestions() {
        drawSlots(2);
        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenReturn(List.of(
                gold(1, "2026년 9월 실제 영업일수", true),
                gold(2, "2025년 매장별 매출 대비 판촉비 비율", true)));

        List<String> shown = questionsOf(chatViewService.forCaller());

        assertThat(shown).hasSize(3);
        assertThat(shown.get(0)).isEqualTo("너한테 할 수 있는 추천 질문 10개 알려줘");
        assertThat(shown.subList(1, 3)).containsExactlyInAnyOrder(
                "2026년 9월 실제 영업일수", "2025년 매장별 매출 대비 판촉비 비율");
    }

    /** 운영자가 내린 문장이 뽑기로 되살아나면 내린 일이 무효가 된다. 고정 문항과 같은 문구가 두 줄로 서는 것도 막는다. */
    @Test
    void aGoldWordedAsARegisteredQuestionIsNeverDrawnTakenDownOnesIncluded() {
        StarterQuestion takenDown = question(2L, "내려 둔 질문", false);
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN)).thenReturn(List.of(
                question(1L, "너한테 할 수 있는 추천 질문 10개 알려줘", true), takenDown));
        drawSlots(5);
        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenReturn(List.of(
                gold(1, "너한테 할 수 있는 추천 질문 10개 알려줘", true),
                gold(2, "  내려 둔 질문 ", true),
                gold(3, "새 질문", true)));

        assertThat(questionsOf(chatViewService.forCaller()))
                .containsExactly("너한테 할 수 있는 추천 질문 10개 알려줘", "새 질문");
    }

    @Test
    void noMoreThanTheSlotCountIsDrawnAndRedrawIsOfferedOnlyWhenItCanChangeSomething() {
        drawSlots(2);
        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenReturn(List.of(
                gold(1, "가", true), gold(2, "나", true), gold(3, "다", true), gold(4, "라", true)));

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            StarterQuestionChatDto view = chatViewService.forCaller();
            assertThat(view.questions()).hasSize(3);
            assertThat(view.redrawable()).isTrue();
            seen.addAll(questionsOf(view).subList(1, 3));
        }
        // 매번 새로 뽑는다 — 50번에 네 후보가 다 한 번은 나온다(못 나올 확률은 무시할 만큼 작다).
        assertThat(seen).containsExactlyInAnyOrder("가", "나", "다", "라");

        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenReturn(List.of(gold(1, "가", true), gold(2, "나", true)));
        assertThat(chatViewService.forCaller().redrawable()).isFalse();
    }

    @Test
    void thePinnedQuestionsStillComeWhenGoldCannotBeRead() {
        drawSlots(2);
        when(goldEvalCaseLookupService.drawCandidates(OWN)).thenThrow(new IllegalStateException("text_store 읽기 실패"));

        StarterQuestionChatDto view = chatViewService.forCaller();

        assertThat(questionsOf(view)).containsExactly("너한테 할 수 있는 추천 질문 10개 알려줘");
        assertThat(view.redrawable()).isFalse();
    }

    @Test
    void aShownListThatCannotBeReadIsEmptyNotAnError() {
        when(repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(eq(OWN), eq(Boolean.TRUE)))
                .thenThrow(new IllegalStateException("DB 읽기 실패"));

        StarterQuestionChatDto view = chatViewService.forCaller();

        assertThat(view.questions()).isEmpty();
        assertThat(view.redrawable()).isFalse();
    }

    @Test
    void anAccountWithNoUniverseGetsAnEmptyList() {
        when(settingService.universeIdOf(any())).thenReturn(null);

        StarterQuestionChatDto view = chatViewService.forCaller();

        assertThat(view.questions()).isEmpty();
        assertThat(view.redrawable()).isFalse();
    }

    private void pinned(StarterQuestion... questions) {
        when(repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(eq(OWN), eq(Boolean.TRUE)))
                .thenReturn(List.of(questions));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(OWN)).thenReturn(List.of(questions));
    }

    private void drawSlots(int count) {
        storedConfig = UniverseConfig.builder().universeId(OWN).starterQuestionDrawCount(count).build();
    }

    private static List<String> questionsOf(StarterQuestionChatDto view) {
        return view.questions().stream().map(StarterQuestionChatDto.Item::question).toList();
    }

    private static GoldCase gold(int no, String question, Boolean passed) {
        return new GoldCase(100 + no, no, question, passed);
    }

    private static StarterQuestion question(Long id, String body, boolean active) {
        StarterQuestion q = StarterQuestion.builder().universeId(OWN).question(body).sortOrder(id.intValue()).build();
        q.setActive(active);
        ReflectionTestUtils.setField(q, "starterQuestionId", id);
        return q;
    }
}
