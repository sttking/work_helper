package com.daquv.quvi.agent.common.prompt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — `AbstractPromptBuilder` 의 prompt 합성 동작:
 *          (1) pipeline prompt content → PromptTemplate user prompt,
 *          (2) system prompt content → PromptTemplate system prompt (둘 다 있을 때 둘 다 적용),
 *          (3) **pipeline prompt 비어 있으면 throw** — node 에 prompt 가 누락됐을 때 silent
 *              fallback 으로 감추지 않는다.
 *          모든 agent 의 prompt 가 이 base 위에서 만들어지므로 깨지면 nl2sql / agent / report
 *          모두 영향.
 *
 *          <p>(spec 에 이 동작을 덮는 invariant 는 없다. 관련 invariant 는 *node 부재* 를 skip 한다는
 *          — 정반대 방향의 — 계약이라 앵커가 되지 못한다. spec 이 prompt content 부재를
 *          invariant 로 채택하면 그때 `invariant` 로 승격할 것.)
 */
public class AbstractPromptBuilderTest {

    private TestablePromptBuilder builder;

    @BeforeEach
    public void setUp() {
        builder = new TestablePromptBuilder();
    }

    @Test
    public void testGetPrompt_WithAgentPrompt_ReturnsTemplate() {
        builder.setNodePromptContent("pipeline prompt content");

        PromptTemplate result = builder.getPrompt(PromptType.SCHEMA_LINKING);

        assertThat(result).isNotNull();
        assertThat(result.getUserPrompt()).isEqualTo("pipeline prompt content");
    }

    @Test
    public void testGetPrompt_WithAgentAndSystemPrompt_ReturnsBoth() {
        builder.setNodePromptContent("pipeline content");
        builder.setSystemPromptContent("system content");

        PromptTemplate result = builder.getPrompt(PromptType.SCHEMA_LINKING);

        assertThat(result.getUserPrompt()).isEqualTo("pipeline content");
        assertThat(result.getSystemPrompt()).isEqualTo("system content");
    }

    @Test
    public void testGetPrompt_NoAgentPrompt_ThrowsIllegalState() {
        assertThatThrownBy(() -> builder.getPrompt(PromptType.SCHEMA_LINKING))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Agent 에 prompt 가 설정되지 않았습니다");
    }

    @Test
    public void testGetPrompt_EmptyAgentPrompt_ThrowsIllegalState() {
        builder.setNodePromptContent("");

        assertThatThrownBy(() -> builder.getPrompt(PromptType.SQL_AGENT))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    public void testSetNodePromptContent_SetsValue() {
        builder.setNodePromptContent("new content");

        assertThat(builder.getNodePromptContent()).isEqualTo("new content");
    }

    @Test
    public void testSetSystemPromptContent_SetsValue() {
        builder.setSystemPromptContent("system text");

        assertThat(builder.getSystemPromptContent()).isEqualTo("system text");
    }

    private static class TestablePromptBuilder extends AbstractPromptBuilder {

        protected TestablePromptBuilder() {
            super();
        }

        public String getNodePromptContent() {
            return nodePromptContent;
        }

        public String getSystemPromptContent() {
            return systemPromptContent;
        }

        @Override
        public PromptTemplate getPrompt(PromptType promptType) {
            return super.getPrompt(promptType);
        }
    }
}
