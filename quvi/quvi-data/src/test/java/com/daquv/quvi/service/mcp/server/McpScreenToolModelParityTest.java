package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * 화면에서 사람이 쓰는 것은 대화에서도 된다 — 새 쓰기 화면 도구는 모델에게 내거나, 못 내는 이유를 여기 적어야 한다.
 *
 * Rule: MSF-SC22
 */
class McpScreenToolModelParityTest {

    private static final Map<String, String> APP_ONLY_WRITES = Map.of(
            McpReleaseRequestTools.REQUEST, "pending — the question does not show the reason the model would write",
            McpInquiryPurposeTools.DECLARE, "pending — the question does not show the reason the model would write",
            McpInquiryPurposeTools.CHOOSE, "the choice is carried by the person's sign-in session",
            McpReportTools.DELETE, "pending — not yet offered to the model",
            McpQuestionTools.ANSWER, "the Inbox answer screen's own (MSF-SC21)",
            McpQuestionTools.FORWARD, "the Inbox answer screen's own (MSF-SC21)",
            McpQuestionTools.CLOSE, "the Inbox answer screen's own (MSF-SC21)");

    @Test
    void everyScreenWriteIsOfferedToTheModelOrSaysWhyNot() {
        assertThat(McpScreenToolCatalog.writes())
                .filteredOn(name -> !McpScreenToolCatalog.forModel().contains(name))
                .containsExactlyInAnyOrderElementsOf(APP_ONLY_WRITES.keySet());
    }
}
