package com.daquv.quvi.service.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — node 목록은 "붙어는 있는데 실물이 없는" 프롬프트를 표시한다. 배포에서 흔한
 * stale 매핑이고, 표시하지 않으면 그 node 는 화면상 정상인 채로 프롬프트 없이 돈다.
 *
 * <p>override 요약도 함께 잠근다 — 아무 항목도 없는 override 를 "있음" 으로 그리면 손대지 않은
 * node 가 손댄 것처럼 보인다.
 */
class NodePromptStaleSignalTest {

    private static final List<String> CATALOG = List.of("살아 있는 설명");

    @Test
    void aDescriptionInTheCatalogShowsAsItself() {
        assertThat(NodeEditorService.promptSummary("respondent", "살아 있는 설명", CATALOG))
                .isEqualTo("살아 있는 설명");
    }

    @Test
    void aDescriptionMissingFromTheCatalogIsMarked() {
        assertThat(NodeEditorService.promptSummary("respondent", "지워진 설명", CATALOG))
                .startsWith("지워진 설명")
                .contains("(!)");
    }

    /** contextName 이 비면 description 이 무엇이든 프롬프트가 안 잡힌다 — 이유가 다르니 표시도 다르다. */
    @Test
    void aMissingContextNameIsMarkedAsItsOwnCause() {
        assertThat(NodeEditorService.promptSummary(null, "살아 있는 설명", CATALOG))
                .contains("no contextName");
    }

    @Test
    void anEmptySlotIsNotAnAnomaly() {
        assertThat(NodeEditorService.promptSummary("respondent", null, CATALOG)).isNull();
    }

    @Test
    void anOverrideWithNoItemSetIsNotShownAsAnOverride() {
        assertThat(NodeEditorService.describeOverride(new NodeOverride())).isNull();
        assertThat(NodeEditorService.describeOverride(null)).isNull();
    }

    @Test
    void anOverrideSummaryNamesTheItemsThatAreSet() {
        NodeOverride override = new NodeOverride();
        override.setModelName("claude-opus-5");
        override.setMaxIterations(3);

        assertThat(NodeEditorService.describeOverride(override))
                .contains("model=claude-opus-5")
                .contains("maxIter=3")
                .doesNotContain("temp=");
    }
}
