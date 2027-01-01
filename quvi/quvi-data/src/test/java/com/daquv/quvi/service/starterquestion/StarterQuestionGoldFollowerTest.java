package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — gold 가 뒷받침하는 Starter Question 은 그 gold 를 바꾼 merge 를 따라간다. 발화를 바꾼 merge 는
 * 문구를 새 발화로 바꾸고, gold 를 지운 merge 는 문항을 지운다. 새 발화가 문항이 될 수 없으면(이미 있는 문구·길이 한도 초과)
 * 지운다. gold 를 더한 merge 는 아무 문항도 만들지 않는다 —
 * 운영자는 일 때문에 gold 를 더하기도 한다. 뒷받침하지 않던 문항은 merge 가 건드리지 않는다.
 *
 * Rule: SQ-I16
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StarterQuestionGoldFollowerTest {

    @Mock private StarterQuestionRepository repository;
    @Mock private UniverseRepository universeRepository;
    @InjectMocks private StarterQuestionService starterQuestionService;

    @Test
    void aMergeThatRewordsTheGoldRewordsTheQuestion() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "이번 달 장기재고 알려줘"),
                Map.of("k1", "이번 달 장기재고 현황을 알려줘"),
                List.of(question(1L, "이번 달 장기재고 알려줘")));

        assertThat(plan.reworded()).containsExactly(Map.entry(1L, "이번 달 장기재고 현황을 알려줘"));
        assertThat(plan.deleted()).isEmpty();
    }

    @Test
    void aMergeThatDeletesTheGoldDeletesTheQuestion() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "지점별 매출", "k2", "남는 질문"),
                Map.of("k2", "남는 질문"),
                List.of(question(1L, "지점별 매출"), question(2L, "남는 질문")));

        assertThat(plan.deleted()).containsExactly(1L);
        assertThat(plan.reworded()).isEmpty();
    }

    @Test
    void aMergeThatAddsGoldCreatesNoQuestion() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of(),
                Map.of("k9", "새로 더한 gold 질문"),
                List.of(question(1L, "직접 적은 질문")));

        assertThat(plan.reworded()).isEmpty();
        assertThat(plan.deleted()).isEmpty();
    }

    @Test
    void aQuestionTheGoldNeverBackedIsLeftAlone() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "gold 질문"),
                Map.of(),
                List.of(question(1L, "직접 적은 질문")));

        assertThat(plan.reworded()).isEmpty();
        assertThat(plan.deleted()).isEmpty();
    }

    /** 같은 문구의 gold 가 merge 뒤에도 있으면 여전히 뒷받침된다 — 케이스가 바뀌었어도 지우지 않는다. */
    @Test
    void aQuestionStillBackedAfterTheMergeIsLeftAlone() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "지점별 매출"),
                Map.of("k2", "지점별 매출"),
                List.of(question(1L, "지점별 매출")));

        assertThat(plan.reworded()).isEmpty();
        assertThat(plan.deleted()).isEmpty();
    }

    /** 새 문구가 이미 다른 문항이면 한 줄이 두 번 서게 된다 — 따라가던 쪽을 지운다. */
    @Test
    void aRewordOntoAnExistingQuestionDeletesTheFollowerInstead() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "옛 문구"),
                Map.of("k1", "이미 있는 문구"),
                List.of(question(1L, "옛 문구"), question(2L, "이미 있는 문구")));

        assertThat(plan.deleted()).containsExactly(1L);
        assertThat(plan.reworded()).isEmpty();
    }

    /**
     * 한 merge 가 g2 를 새 발화로, g1 을 g2 의 옛 발화로 바꾸면 두 문항이 저마다 제 케이스를 따라간다 — 옛 문구를 다른 케이스가
     * 가졌다고 남아 있지 않고, 따라서 겹쳐 지워지는 문항도 없다. 목록 순서는 결과를 바꾸지 않는다.
     */
    @Test
    void aChainOfRewordsInOneMergeRewordsEachQuestionWithItsOwnCase() {
        Map<String, String> before = Map.of("g1", "지점별 매출", "g2", "월별 매출");
        Map<String, String> after = Map.of("g1", "월별 매출", "g2", "분기별 매출");

        for (List<StarterQuestion> starters : List.of(
                List.of(question(1L, "지점별 매출"), question(2L, "월별 매출")),
                List.of(question(2L, "월별 매출"), question(1L, "지점별 매출")))) {
            var plan = StarterQuestionGoldFollower.plan(before, after, starters);

            assertThat(plan.reworded()).containsOnly(Map.entry(1L, "월별 매출"), Map.entry(2L, "분기별 매출"));
            assertThat(plan.deleted()).isEmpty();
        }
    }

    /** 두 케이스가 서로의 발화로 바뀌면 두 문항도 서로의 문구로 바뀐다 — 바꾸기를 마친 목록에는 겹침이 없다. */
    @Test
    void aMergeThatSwapsTwoWordingsSwapsBothQuestions() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("g1", "지점별 매출", "g2", "월별 매출"),
                Map.of("g1", "월별 매출", "g2", "지점별 매출"),
                List.of(question(1L, "지점별 매출"), question(2L, "월별 매출")));

        assertThat(plan.reworded()).containsOnly(Map.entry(1L, "월별 매출"), Map.entry(2L, "지점별 매출"));
        assertThat(plan.deleted()).isEmpty();
    }

    /** 문항 길이 한도를 넘는 발화는 문항이 될 수 없다 — gold 를 지운 것과 같이 문항을 지운다. */
    @Test
    void aRewordLongerThanAQuestionCanBeDeletesTheQuestion() {
        var plan = StarterQuestionGoldFollower.plan(
                Map.of("k1", "짧은 문구"),
                Map.of("k1", "가".repeat(StarterQuestion.MAX_LENGTH + 1)),
                List.of(question(1L, "짧은 문구")));

        assertThat(plan.deleted()).containsExactly(1L);
        assertThat(plan.reworded()).isEmpty();
    }

    /**
     * 따라가기도 더하기와 같은 락 아래서 목록을 읽는다 — Universe 를 기다리는 동안 사람이 새 발화와 같은 문구를 더했다면, 따라가던
     * 문항은 바뀌지 않고 지워진다. 기다리기 전에 읽은 목록으로 정하면 한 문구가 두 줄이 된다.
     */
    @Test
    void aFollowWaitingOnAnAddOfTheNewWordingDeletesTheFollowerInstead() {
        List<StarterQuestion> stored = new ArrayList<>(List.of(question(1L, "옛 문구")));
        when(repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(3L))
                .thenAnswer(inv -> new ArrayList<>(stored));
        when(repository.findById(anyLong())).thenAnswer(inv -> stored.stream()
                .filter(q -> q.getStarterQuestionId().equals(inv.getArgument(0))).findFirst());
        when(repository.save(any(StarterQuestion.class))).thenAnswer(inv -> inv.getArgument(0));
        doAnswer(inv -> stored.remove(inv.<StarterQuestion>getArgument(0))).when(repository).delete(any(StarterQuestion.class));
        when(universeRepository.lockForStarterQuestionWrite(3L)).thenAnswer(inv -> {
            stored.add(question(2L, "새 문구"));
            return Optional.empty();
        });

        starterQuestionService.applyGoldFollow(3L, Map.of("k1", "옛 문구"), Map.of("k1", "새 문구"));

        assertThat(stored).extracting(StarterQuestion::getQuestion).containsExactly("새 문구");
    }

    private static StarterQuestion question(Long id, String body) {
        StarterQuestion entity = StarterQuestion.builder().universeId(3L).question(body).sortOrder(0).build();
        ReflectionTestUtils.setField(entity, "starterQuestionId", id);
        return entity;
    }
}
