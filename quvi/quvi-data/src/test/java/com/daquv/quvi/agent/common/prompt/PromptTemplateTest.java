package com.daquv.quvi.agent.common.prompt;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — `PromptTemplate` data class 의 user / system prompt + builder
 *          chaining. 모든 agent 의 prompt 생성에서 사용하는 base value object — getter /
 *          builder rename / null 처리 변경 시 즉시 회귀 감지.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class PromptTemplateTest {

    @Test
    public void testConstructor_UserPromptOnly() {
        // When
        PromptTemplate template = new PromptTemplate("user prompt text");

        // Then
        assertThat(template.getUserPrompt()).isEqualTo("user prompt text");
        assertThat(template.getSystemPrompt()).isEmpty();
    }

    @Test
    public void testFrom_FactoryMethod() {
        // When
        PromptTemplate template = PromptTemplate.from("factory prompt");

        // Then
        assertThat(template.getUserPrompt()).isEqualTo("factory prompt");
    }

    @Test
    public void testWithSystemPrompt_ChainingSupported() {
        // When
        PromptTemplate template = new PromptTemplate("user")
                .withSystemPrompt("system");

        // Then
        assertThat(template.getSystemPrompt()).isEqualTo("system");
        assertThat(template.getUserPrompt()).isEqualTo("user");
    }

    @Test
    public void testReplace_SinglePlaceholder() {
        // Given
        PromptTemplate template = new PromptTemplate("Hello {name}!");

        // When
        String result = template.replace("{name}", "World");

        // Then
        assertThat(result).isEqualTo("Hello World!");
    }

    @Test
    public void testSubstituteAll_MultiplePlaceholders() {
        // Given
        PromptTemplate template = new PromptTemplate("{greeting} {target}")
                .withSystemPrompt("System: {greeting}");

        // When
        template.substituteAll("{greeting}", "Hello", "{target}", "World");

        // Then
        assertThat(template.getUserPrompt()).isEqualTo("Hello World");
        assertThat(template.getSystemPrompt()).isEqualTo("System: Hello");
    }

    @Test
    public void testSubstituteAll_NullValue_ReplacedWithEmpty() {
        // Given
        PromptTemplate template = new PromptTemplate("Value: {val}");

        // When
        template.substituteAll("{val}", null);

        // Then
        assertThat(template.getUserPrompt()).isEqualTo("Value: ");
    }

    @Test
    public void testBuild_WithSystemPrompt_CombinesBoth() {
        // Given
        PromptTemplate template = new PromptTemplate("user part")
                .withSystemPrompt("system part");

        // When
        String result = template.build();

        // Then
        assertThat(result).isEqualTo("system part\n\nuser part");
    }

    @Test
    public void testBuild_WithoutSystemPrompt_UserPromptOnly() {
        // Given
        PromptTemplate template = new PromptTemplate("user only");

        // When
        String result = template.build();

        // Then
        assertThat(result).isEqualTo("user only");
    }
}
