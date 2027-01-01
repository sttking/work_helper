package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551): 판정 카드의 context "Now" 가 GetContext 의 모든 실패를 없음으로 읽어,
 * 조회가 실패했을 뿐인 항목을 "not found" 라 하고, 같은 이름의 prompt 가 여럿이면 AddContext 의 "already exists" 를 빠뜨렸다.
 */
class SuggestionCardTellsMissingFromUnreadTest {

    private static final Long BRANCH = 7L;
    private static final String SECRET = "could not execute statement; SQL [select secret_col from quvi_prompt]";

    private final PromptMainRepository prompts = mock(PromptMainRepository.class);
    private SuggestionTargetReader reader;
    private AgentState state;

    @BeforeEach
    void setUp() {
        ContextVersionResolver versions = mock(ContextVersionResolver.class);
        when(versions.resolve(BRANCH)).thenReturn(BRANCH);
        GetContextHandler getContext = new GetContextHandler(prompts, null, null, null, null, versions,
                new SeedOwnership());
        reader = new SuggestionTargetReader(null, null, null, null, null, getContext);
        state = new AgentState();
        state.setVersionId(BRANCH);
    }

    @Test
    void addingANameThatHasSeveralPromptsSaysItAlreadyExists() {
        when(prompts.findByVersionIdAndPromptNameAndStatus(BRANCH, "respondent", PromptStatus.ACTIVE))
                .thenReturn(List.of(prompt("default"), prompt("finance")));

        SuggestionTargetReader.Snapshot now = reader.read(state, "AddContext",
                Map.of("type", "prompt", "name", "respondent", "description", "hr", "content", "x"));

        assertThat(now.note()).isEqualTo("'respondent' already exists.");
    }

    @Test
    void aFailedLookupIsNotReportedAsMissingAndKeepsTheRawTextOffTheCard() {
        when(prompts.findByVersionIdAndPromptNameAndStatus(BRANCH, "respondent", PromptStatus.ACTIVE))
                .thenThrow(new IllegalStateException(SECRET));

        SuggestionTargetReader.Snapshot now = reader.read(state, "EditContext",
                Map.of("type", "prompt", "name", "respondent", "content", "x"));

        assertThat(now.note()).startsWith("Could not read the current value").doesNotContain("secret_col");
    }

    @Test
    void anAmbiguousEditSaysWhyItCouldNotReadInsteadOfMissing() {
        when(prompts.findByVersionIdAndPromptNameAndStatus(BRANCH, "respondent", PromptStatus.ACTIVE))
                .thenReturn(List.of(prompt("default"), prompt("finance")));

        SuggestionTargetReader.Snapshot now = reader.read(state, "DeleteContext",
                Map.of("type", "prompt", "name", "respondent"));

        assertThat(now.note()).startsWith("Could not read the current value: AMBIGUOUS_MATCH");
    }

    @Test
    void onlyANotFoundAnswerIsReportedAsMissing() {
        when(prompts.findByVersionIdAndPromptNameAndStatus(BRANCH, "respondent", PromptStatus.ACTIVE))
                .thenReturn(List.of());

        assertThat(reader.read(state, "EditContext",
                Map.of("type", "prompt", "name", "respondent", "content", "x")).note())
                .isEqualTo("'respondent' is not found.");
        assertThat(reader.read(state, "AddContext",
                Map.of("type", "prompt", "name", "respondent", "content", "x")).note())
                .isNull();
    }

    private static PromptMain prompt(String description) {
        return PromptMain.builder().id(1L).versionId(BRANCH).promptName("respondent").description(description).build();
    }
}
