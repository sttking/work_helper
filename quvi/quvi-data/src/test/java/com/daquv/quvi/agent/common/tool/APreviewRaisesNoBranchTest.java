package com.daquv.quvi.agent.common.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — a read that stands no card (ReviewSuggestion's preview, EditVersions op test) asks for no Branch before
 * it runs, so reading a Suggestion's card or a merge's validation on main neither refuses nor forks a Branch; the same tool
 * without the preview still needs one.
 *
 * Rule: SV-I27
 */
class APreviewRaisesNoBranchTest {

    @Test
    void aSuggestionCardIsStillAWriteOnMain_butItsPreviewIsNot() {
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("ReviewSuggestion", Map.of("id", "s-1"))).isTrue();
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("ReviewSuggestion",
                Map.of("id", "s-1", "preview", "changes"))).isFalse();
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("ReviewSuggestion",
                Map.of("id", "s-1", "preview", "goldSql"))).isFalse();
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("ReviewSuggestion", Map.of("id", "s-1", "preview", " ")))
                .as("a blank preview is no preview").isTrue();
    }

    @Test
    void aVersionActAsksNoBranchAtAll_whichKeepsItsOpTestFree() {
        assertThat(BranchWriteTools.needsBranchBeforeDispatch("EditVersions",
                Map.of("op", "test", "test", "mergeValidation", "versionId", 5))).isFalse();
    }
}
