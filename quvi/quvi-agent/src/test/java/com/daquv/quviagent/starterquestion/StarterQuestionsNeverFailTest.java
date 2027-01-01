package com.daquv.quviagent.starterquestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.contract.StarterQuestionsApi;
import com.daquv.quviagent.identity.PersonKey;

/**
 * invariant — reading the empty conversation's Starter Questions never fails: a source that cannot be read (the apps,
 * the person's Universe) gives nothing and the other still gives its own; with nothing from either the list is empty
 * and cannot be redrawn. The sources join in order — apps, Universe — a wording once, and the list can be redrawn only
 * when the Universe's part says so.
 *
 * Rule: SQ-I3
 */
class StarterQuestionsNeverFailTest {

    private static final PersonKey ADA = new PersonKey("ada");
    private static final StarterQuestions.AppReader NO_APPS = person -> List.of();
    private static final StarterQuestions.UniverseReader NO_UNIVERSE = person -> StarterQuestions.Universe.NONE;

    private static List<String> asked(StarterQuestionsApi.StarterQuestionList list) {
        return list.questions().stream().map(StarterQuestionsApi.StarterQuestion::question).toList();
    }

    @Test
    void appsThatCannotBeReadGiveAnEmptyList() {
        StarterQuestions starter = new StarterQuestions(person -> {
            throw new IllegalStateException("database is down");
        }, NO_UNIVERSE);

        StarterQuestionsApi.StarterQuestionList list = starter.forPerson(ADA);

        assertThat(list.questions()).isEmpty();
        assertThat(list.redrawable()).isFalse();
    }

    @Test
    void noSourceWithQuestionsGivesAnEmptyList() {
        assertThat(new StarterQuestions(NO_APPS, NO_UNIVERSE).forPerson(ADA).questions()).isEmpty();
    }

    @Test
    void aWordingIsOfferedOnce() {
        StarterQuestions starter = new StarterQuestions(person -> List.of("b", "c", "b", "d"), NO_UNIVERSE);

        assertThat(asked(starter.forPerson(ADA))).containsExactly("b", "c", "d");
    }

    @Test
    void theUniversesQuestionsJoinLastAndOnlyThemDecideWhetherAReadCanChange() {
        StarterQuestions starter = new StarterQuestions(person -> List.of("a", "b"),
                person -> new StarterQuestions.Universe(List.of("c", "a", "drawn"), true));

        StarterQuestionsApi.StarterQuestionList list = starter.forPerson(ADA);

        assertThat(asked(list)).containsExactly("a", "b", "c", "drawn");
        assertThat(list.redrawable()).isTrue();
    }

    @Test
    void aUniverseThatCannotBeReadLeavesTheAppsAsTheyAre() {
        StarterQuestions starter = new StarterQuestions(person -> List.of("a", "b"), person -> {
            throw new IllegalStateException("data server is down");
        });

        StarterQuestionsApi.StarterQuestionList list = starter.forPerson(ADA);

        assertThat(asked(list)).containsExactly("a", "b");
        assertThat(list.redrawable()).isFalse();
    }
}
