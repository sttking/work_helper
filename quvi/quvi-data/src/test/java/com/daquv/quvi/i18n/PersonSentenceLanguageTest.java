package com.daquv.quvi.i18n;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.exception.agent.OutputLimitException;
import com.daquv.quvi.repository.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the sentences quvi-data writes for a person on a failed or stopped turn come out in the turn's
 * language (the person's choice, else the deployment language), and a sentence written in either language is still
 * recognised, so the response keeps its errorId and errorCode whichever language the turn ran in.
 *
 * Rule: WI-I12
 */
class PersonSentenceLanguageTest {

    private static final String WORKFLOW_ID = "wf-1";

    @Test
    void everySentenceHasBothLanguagesAndTheEnglishOneHasNoHangul() {
        for (PersonSentence sentence : PersonSentence.values()) {
            assertThat(sentence.in(UiLanguage.KO)).as(sentence.name()).isNotBlank();
            assertThat(sentence.in(UiLanguage.EN)).as(sentence.name()).isNotBlank()
                    .doesNotContainPattern("[\\uAC00-\\uD7A3\\u3131-\\u318E]");
        }
    }

    @Test
    void anUnexpectedFailureIsEnglishOnAnEnglishTurnAndStillRecognised() {
        String english = AgentExceptions.userMessage(new IllegalStateException("ORA-00942 raw"), WORKFLOW_ID,
                UiLanguage.EN);

        assertThat(english).isEqualTo(PersonSentence.UNEXPECTED_FAILURE.in(UiLanguage.EN) + " (Error ID: wf-1)");
        assertThat(AgentExceptions.isUnexpectedFailure(english)).isTrue();
        assertThat(AgentExceptions.isUnexpectedFailure(AgentExceptions.queryFailure(WORKFLOW_ID, UiLanguage.EN)))
                .isTrue();
        assertThat(AgentExceptions.isUnexpectedFailure(AgentExceptions.unexpectedFailure(WORKFLOW_ID, UiLanguage.KO)))
                .isTrue();
    }

    @Test
    void fixedIncidentsAreEnglishOnAnEnglishTurnAndKeepTheirCodeInBothLanguages() {
        for (UiLanguage language : UiLanguage.values()) {
            String outputLimit = AgentExceptions.userMessage(new OutputLimitException(false), WORKFLOW_ID, language);
            assertThat(outputLimit).isEqualTo(PersonSentence.OUTPUT_LIMIT.in(language));
            assertThat(OutputLimitException.codeOfNotice(outputLimit)).isEqualTo(OutputLimitException.CODE);

            for (String code : new String[] {ToolResponse.DB_CONNECTION_FAILED, ToolResponse.DB_CONNECTION_INACTIVE}) {
                assertThat(DbSourceFailure.codeOfNotice(DbSourceFailure.notice(code, language))).isEqualTo(code);
            }
        }
        assertThat(DbSourceFailure.notice(ToolResponse.DB_CONNECTION_FAILED, UiLanguage.EN))
                .isEqualTo(PersonSentence.DB_CONNECTION_FAILED.in(UiLanguage.EN));
    }

    @Test
    void aTurnWithoutALanguageKeepsTheKoreanSentence() {
        assertThat(PersonSentence.STOPPED_BY_USER.in(null)).isEqualTo(PersonSentence.STOPPED_BY_USER.in(UiLanguage.KO));
        assertThat(AgentExceptions.unexpectedFailure(WORKFLOW_ID, null))
                .isEqualTo(AgentExceptions.unexpectedFailure(WORKFLOW_ID, UiLanguage.KO));
    }

    @Test
    void thePersonsChoiceWinsAndNoPersonFallsBackToTheDeployment() {
        UserRepository users = mock(UserRepository.class);
        User chose = User.builder().userId("user1").build();
        chose.chooseUiLanguage("ko");
        User didNotChoose = User.builder().userId("user2").build();
        when(users.findLive("user1")).thenReturn(Optional.of(chose));
        when(users.findLive("user2")).thenReturn(Optional.of(didNotChoose));
        when(users.findLive("virtual")).thenReturn(Optional.empty());
        when(users.findLive("broken")).thenThrow(new IllegalStateException("db down"));

        PersonUiLanguage english = new PersonUiLanguage(users, new DeploymentUiLanguage("en"));

        assertThat(english.of("user1")).isEqualTo(UiLanguage.KO);
        assertThat(english.of("user2")).isEqualTo(UiLanguage.EN);
        assertThat(english.of("virtual")).isEqualTo(UiLanguage.EN);
        assertThat(english.of(null)).isEqualTo(UiLanguage.EN);
        assertThat(english.of("broken")).isEqualTo(UiLanguage.EN);
    }
}
