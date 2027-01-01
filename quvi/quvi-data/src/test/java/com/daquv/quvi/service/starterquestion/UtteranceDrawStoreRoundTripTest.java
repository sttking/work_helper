package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Kind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-10 수확한 재료를 저장소에 쓰면 시각(LocalDateTime) 직렬화에서 던져, 발화 뽑기가 어느 환경에서도 재료를
 * 한 번도 남기지 못했다(JsonMappers.DEFAULT 는 java.time 을 모른다). 시각이 든 재료는 저장소를 오가도 그대로여야 한다. 평가에서 이유를
 * 뺀 뒤에도 이유가 든 채 저장된 후보와 장부는 읽혀야 한다 — 읽지 못하면 수확이 실패한다.
 */
class UtteranceDrawStoreRoundTripTest {

    @Test
    void candidatesWithTimesSurviveTheTextStore() {
        Map<String, String> memory = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> memory.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), any());
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> memory.get((String) inv.getArgument(2)));
        UtteranceDrawStore store = new UtteranceDrawStore(textStore, UniverseConfigRows.inMemory(new HashMap<>()));
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 12, 30, 15);
        UtteranceDrawStore.Candidate candidate = new UtteranceDrawStore.Candidate("c1", Kind.SIMPLE, "지난달 지점별 매출",
                "2026년 10월 지점별 매출", false, List.of(new UtteranceDrawStore.ConversationTurn("질문", "지점별 매출")), 3,
                List.of("u1", "u2", "u3"), "u1", LocalDate.of(2026, 11, 2),
                LocalDate.of(2026, 11, 8), new UtteranceDrawStore.Judgement(4, null, "a1b2c3d4e5", "model-x", "GENERATION"),
                new UtteranceDrawStore.Run("wf", at, 8200, "답변", "답변", List.of(new UtteranceDrawStore.RunTable("표",
                        List.of("지점"), 9, List.of(List.of("송파")), List.of(List.of("송파")))),
                        "SELECT branch FROM sales"),
                UtteranceDrawStore.State.AWAITING,
                List.of(new UtteranceDrawStore.Decision("kim", at, "APPROVE", Map.of("alone", "pass"), "좋음", 3, 4, at,
                        new UtteranceDrawStore.Judgement(4, null, "a1b2c3d4e5", "model-x", "GENERATION"))), at);

        store.saveCandidates(7L, List.of(candidate));

        assertThat(store.candidatesOf(7L)).containsExactly(candidate);
    }

    @Test
    void ledgerExcludedUsersAndLastCompletedAtSurviveTheTextStore() {
        Map<String, String> memory = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> memory.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), any());
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> memory.get((String) inv.getArgument(2)));
        UtteranceDrawStore store = new UtteranceDrawStore(textStore, UniverseConfigRows.inMemory(new HashMap<>()));
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 12, 30, 15);

        UtteranceDrawStore.Judgement judged = new UtteranceDrawStore.Judgement(3, "지난달 매출", "a1b2c3d4e5", "model-x", "GENERATION");
        UtteranceDrawStore.LedgerEntry entry = new UtteranceDrawStore.LedgerEntry("e1", Kind.COMPOUND, "올해 매출 예상해줘",
                "올해 매출 예상해줘", null, false, List.of(), "sentence:e1", "u1", LocalDate.of(2026, 11, 8),
                List.of(new UtteranceDrawStore.Verdict(at, "LOW_SCORE", judged, 1)),
                List.of(new UtteranceDrawStore.HumanEval("kim", at, "WRONG", "충분히 쓸 만하다")));
        store.saveLedger(7L, List.of(entry));
        assertThat(store.ledgerOf(7L)).containsExactly(entry);

        store.saveExcludedUsers(7L, List.of(" tester1 ", "tester2", "tester1", ""));
        assertThat(store.excludedUsersOf(7L)).containsExactly("tester1", "tester2");

        store.saveWatermark(7L, at);
        assertThat(store.watermarkOf(7L)).isEqualTo(at);

        assertThat(store.lastAttemptOf(7L)).isNull();
        store.saveLastAttempt(7L, at);
        assertThat(store.lastAttemptOf(7L)).isEqualTo(at);
        assertThat(store.watermarkOf(7L)).isEqualTo(at);
    }

    @Test
    void aJudgementStoredWithItsOldReasonStillReads() {
        Map<String, String> memory = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> memory.get((String) inv.getArgument(2)));
        UtteranceDrawStore store = new UtteranceDrawStore(textStore, UniverseConfigRows.inMemory(new HashMap<>()));
        memory.put("utteranceCandidates", "[{\"id\":\"c1\",\"kind\":\"SIMPLE\",\"sentence\":\"지난달 매출\","
                + "\"state\":\"AWAITING\",\"judgement\":{\"score\":4,\"reason\":\"자주 쓰는 조회\","
                + "\"duplicateOf\":null,\"promptVersion\":\"pv1\",\"model\":\"m\"}}]");

        assertThat(store.candidatesOf(7L)).singleElement()
                .satisfies(c -> assertThat(c.judgement()).isEqualTo(new UtteranceDrawStore.Judgement(4, null, "pv1", "m", null)));
    }
}
