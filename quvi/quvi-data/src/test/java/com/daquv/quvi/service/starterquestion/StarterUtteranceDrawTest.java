package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Kind;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Slots;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 발화 뽑기는 Universe 가 칸을 켰을 때만, 승인한 후보가, 고정 문항 뒤에 단순 다음 복합으로 선다. 고정 문항(내린 것 포함)과
 * 같은 문장은 서지 않고, 재료를 못 읽어도 고정 문항은 선다.
 *
 * Rule: SQ-I3, SQ-I20, SQ-I32
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StarterUtteranceDrawTest {

    private static final Long OWN = 3L;

    @Mock private StarterQuestionService starterQuestionService;
    @Mock private SettingService settingService;
    @Mock private GoldEvalCaseLookupService goldEvalCaseLookupService;
    @Mock private UtteranceDrawStore utteranceDrawStore;
    @InjectMocks private StarterQuestionChatViewService chatViewService;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());
        when(settingService.universeIdOf(any())).thenReturn(OWN);
        StarterQuestion pinned = StarterQuestion.builder().universeId(OWN).question("고정 질문").build();
        StarterQuestion hidden = StarterQuestion.builder().universeId(OWN).question("내린 질문").build();
        hidden.setActive(false);
        when(starterQuestionService.listForCaller()).thenReturn(List.of(pinned));
        when(starterQuestionService.listAll(OWN)).thenReturn(List.of(pinned, hidden));
        // 승인한 후보만 뽑힌다(SQ-I32) — 승인한 것 둘(단순·복합)과, 내려 둔 문항과 같은 문장의 승인 하나.
        when(utteranceDrawStore.approvedSentences(OWN, Kind.SIMPLE)).thenReturn(List.of("지난달 지점별 매출", "내린 질문"));
        when(utteranceDrawStore.approvedSentences(OWN, Kind.COMPOUND)).thenReturn(List.of("매출이 떨어진 지점의 이유"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void noSlotsDrawsNothing() {
        when(utteranceDrawStore.slotsOf(OWN)).thenReturn(Slots.NONE);

        assertThat(sentences(chatViewService.forCaller())).containsExactly("고정 질문");
    }

    @Test
    void simpleThenCompoundStandAfterThePinnedOnesAndATakenDownSentenceStaysDown() {
        when(utteranceDrawStore.slotsOf(OWN)).thenReturn(new Slots(5, 1));

        assertThat(sentences(chatViewService.forCaller()))
                .containsExactly("고정 질문", "지난달 지점별 매출", "매출이 떨어진 지점의 이유");
    }

    @Test
    void unreadableMaterialStillShowsThePinnedOnes() {
        when(utteranceDrawStore.slotsOf(OWN)).thenThrow(new IllegalStateException("읽기 실패"));

        assertThat(sentences(chatViewService.forCaller())).containsExactly("고정 질문");
    }

    private static List<String> sentences(StarterQuestionChatDto dto) {
        return dto.questions().stream().map(StarterQuestionChatDto.Item::question).toList();
    }
}
