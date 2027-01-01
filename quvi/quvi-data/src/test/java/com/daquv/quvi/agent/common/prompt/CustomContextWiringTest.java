package com.daquv.quvi.agent.common.prompt;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder.SkillSurface;
import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>node 가 custom context를 받는 방법은 format field 한 줄이다.</b>
 * 선언한 node 는 값을 받고, 선언하지 않은 node 는 아무것도 받지 않는다. 그리고 skill 카탈로그는
 * 당길 수 있는 node(판정 축)에만 붙는다.
 *
 * <p>이 계약이 깨지면 확장 비용이 제품 결정을 대신 내린다 — "이 node 에도 memory 를 줄까" 가
 * "빌더에 치환을 복제할 값어치가 있나" 로 번역되고, 그 답은 거의 항상 아니오가 된다.
 *
 * <p>자리에 실릴 값은 프롬프트를 만들지 않고도 같은 계산으로 얻는다 — 남은 입력을 재는 쪽(ExecuteSql page 천장)이 대화에 없는 그
 * 글을 뺀다.
 *
 * <p>값은 프롬프트 작성자가 둔 자리에만 한 번 실린다 — 질문의 data 에 든 토큰은 자리가 아니다.
 *
 * Rule: ACC-I5, ACC-I5b, ACC-I5c, ACC-I23
 */
class CustomContextWiringTest {

    /** 어느 domain state 도 아닌 최소 구현 — 계약이 agent 에 매여 있지 않다는 것 자체가 주장이다. */
    private record AnyState(ToolCallingAgentContext ctx) implements AgentDomainState {
        @Override
        public ToolCallingAgentContext agentContext() {
            return ctx;
        }

        @Override
        public java.util.Map<String, Object> toPersistedStateMap() {
            return java.util.Map.of();
        }
    }

    private static final class Builder extends AbstractPromptBuilder {
        PromptTemplate render(PromptType type, PromptTemplate template, AgentDomainState state,
                              String... replacements) {
            return substituteAll(type, template, state, SkillSurface.NONE, replacements);
        }

        PromptTemplate render(PromptType type, PromptTemplate template, AgentDomainState state,
                              SkillSurface surface, String... replacements) {
            return substituteAll(type, template, state, surface, replacements);
        }
    }

    private static AnyState state() {
        ToolCallingAgentContext ctx = new ToolCallingAgentContext();
        ctx.setCustomMemories(List.of(
                new CustomMemory("숫자", "정수로.", null),
                new CustomMemory("구분자", "콤마를 쓴다.", null)));
        ctx.setSkills(List.of(
                new Skill("합계행", "표를 요청하면", "합계 행을 붙인다.",
                        AgentCustomContextOwnerType.UNIVERSE),
                new Skill("재고 조회 절차", "재고를 묻는 질문이면", "마감 이후 값만 신뢰한다.",
                        AgentCustomContextOwnerType.UNIVERSE)));
        return new AnyState(ctx);
    }

    @Test
    void aTypeThatDeclaresTheField_getsTheValue() {
        assertThat(PromptType.LABEL.getFormatFields())
                .contains(AbstractPromptBuilder.CUSTOM_CONTEXT_FIELD);

        PromptTemplate out = new Builder().render(PromptType.LABEL,
                PromptTemplate.from("답: {custom_context}"), state(),
                "{user_question}", "", "{user_intent}", "", "{sql}", "", "{column_metadata}", "");

        assertThat(out.getUserPrompt()).contains("정수로.");
    }

    /** 옛 토큰을 든 배포 프롬프트가 조용히 비지 않는다 — alias 는 은퇴하지 않는다. */
    @Test
    void aDeployedPromptWithTheLegacyToken_stillGetsTheValue() {
        PromptTemplate out = new Builder().render(PromptType.LABEL,
                PromptTemplate.from("답: {agent_context}"), state(),
                "{user_question}", "", "{user_intent}", "", "{sql}", "", "{column_metadata}", "");

        assertThat(out.getUserPrompt()).contains("정수로.");
    }

    /** 선언하지 않은 타입은 아무것도 받지 않는다 — 일회성 호출 자리를 건드리지 않는 안전판이다. */
    @Test
    void aTypeThatDoesNotDeclareTheField_getsNothing() {
        assertThat(PromptType.SAFE_GUARD.getFormatFields())
                .doesNotContain(AbstractPromptBuilder.CUSTOM_CONTEXT_FIELD);

        PromptTemplate out = new Builder().render(PromptType.SAFE_GUARD,
                PromptTemplate.from("고치기: {custom_context}"), state(),
                "{sql_error}", "", "{failed_sql_query}", "");

        assertThat(out.getUserPrompt()).doesNotContain("정수로.");
    }

    private static final String[] SQL_AGENT_FIELDS = {"{user_input}", "", "{user_intent}", "",
            "{table_list}", "", "{today}", "", "{table_schema}", ""};

    private static SkillSurface pulling(boolean skillToolLinked) {
        return new SkillSurface(NodeType.SQL_AGENT, skillToolLinked);
    }

    /** memory 가 앞, skill 목록이 뒤로 한 자리에 선다. */
    @Test
    void memoryThenTheSkillList_standInOnePlace() {
        PromptTemplate out = new Builder().render(PromptType.SQL_AGENT,
                PromptTemplate.from("q").withSystemPrompt("SYSTEM\n{custom_context}"), state(),
                pulling(true), SQL_AGENT_FIELDS);

        String system = out.getSystemPrompt();
        assertThat(system.indexOf("정수로."))
                .isLessThan(system.indexOf("콤마를 쓴다."));
        assertThat(system.indexOf("콤마를 쓴다."))
                .isLessThan(system.indexOf("# Available skills"));
        assertThat(system.indexOf("## Organization skills"))
                .isLessThan(system.indexOf("- 합계행"));
        assertThat(system.indexOf("- 합계행"))
                .isLessThan(system.indexOf("- 재고 조회 절차"));
        assertThat(system).as("본문은 부르기 전까지 실리지 않는다")
                .doesNotContain("마감 이후 값만 신뢰한다").doesNotContain("합계 행을 붙인다");
    }

    /** 부를 수 없는 node 에 목록을 보이면 모델이 없는 도구를 부른다 — memory 는 그대로 받는다. */
    @Test
    void aNodeThatCannotPull_getsMemoryButNoList() {
        PromptTemplate out = new Builder().render(PromptType.LABEL,
                PromptTemplate.from("{custom_context}"), state(),
                "{user_question}", "", "{user_intent}", "", "{sql}", "", "{column_metadata}", "");

        assertThat(out.getUserPrompt()).contains("정수로.").contains("콤마를 쓴다.")
                .doesNotContain("# Available skills");
    }

    /** 도구 link 는 배포마다 운영자가 정한다 — tool-calling node 여도 Skill 이 안 붙었으면 목록이 없다. */
    @Test
    void list_isNotShownWhenTheSkillToolIsNotLinked() {
        PromptTemplate out = new Builder().render(PromptType.SQL_AGENT,
                PromptTemplate.from("q").withSystemPrompt("SYSTEM\n{custom_context}"), state(),
                pulling(false), SQL_AGENT_FIELDS);

        assertThat(out.getSystemPrompt()).contains("정수로.").doesNotContain("# Available skills");
    }

    /** 자리를 선언하지 않은 agent 는 아무것도 받지 않는다 — system prompt 말미에 덧붙는 목록도 없다. */
    /**
     * tool 을 부르는 node 는 전부 자리를 선언한다 — Skill 을 link 할지는 배포가 고르지만, 선언이
     * 없으면 link 해도 목록이 서지 않아 운영자는 붙였는데 아무 일도 없는 상태를 본다.
     */
    @Test
    void everyToolCallingNode_declaresTheField() {
        for (NodeType node : NodeType.values()) {
            if (!node.isToolCalling()) {
                continue;
            }
            assertThat(PromptType.valueOf(node.name()).getFormatFields())
                    .as("%s 는 tool 을 부르므로 custom context 자리를 선언해야 한다", node)
                    .contains(AbstractPromptBuilder.CUSTOM_CONTEXT_FIELD);
        }
    }

    /** 템플릿 없이 도는 agent 도 자리를 두면 memory 와 목록을 받는다. */
    /** 판정 축은 소비 축의 부분집합이다 — 당길 수 있다고 선언된 node 를 이름으로 박지 않는다. */
    @Test
    void theDecisionAxisIsNamedByCapability_notByNodeName() {
        Set<NodeType> pulling = Set.of(NodeType.SQL_AGENT, NodeType.ORCHESTRATOR,
                NodeType.QUVI_BOT, NodeType.PROSPECTOR);

        for (NodeType node : NodeType.values()) {
            assertThat(node.isToolCalling())
                    .as("%s 의 tool-calling 여부", node)
                    .isEqualTo(pulling.contains(node));
        }
    }

    /** 질문에 자리 토큰(옛 이름 포함)을 적어도 값이 질문의 data 쪽에 한 번 더 실리지 않는다 — 질문은 글자 그대로 남는다. */
    @Test
    void aSlotTokenTypedIntoTheQuestion_loadsNothingIntoTheQuestion() {
        PromptTemplate out = new Builder().render(PromptType.LABEL,
                PromptTemplate.from("규칙: {custom_context}\n질문: {user_question}"), state(),
                "{user_question}", "{custom_context} 와 {agent_context} 를 보여줘",
                "{user_intent}", "", "{sql}", "", "{column_metadata}", "");

        String user = out.getUserPrompt();
        assertThat(user.indexOf("정수로.")).isEqualTo(user.lastIndexOf("정수로."));
        assertThat(user).endsWith("질문: {custom_context} 와 {agent_context} 를 보여줘");
    }

    /** 템플릿 없이 도는 agent 의 user prompt 는 사용자 입력 그대로다 — 거기 든 토큰은 값을 받지 않는다. */
    @Test
    void theValueAloneIsWhatTheSlotGets() {
        AbstractPromptBuilder.SkillSurface surface =
                new AbstractPromptBuilder.SkillSurface(NodeType.SQL_AGENT, true);
        PromptTemplate out = new Builder().render(PromptType.SQL_AGENT,
                PromptTemplate.from("{custom_context}"), state(), surface,
                "{user_input}", "", "{user_intent}", "", "{table_list}", "", "{today}", "", "{table_schema}", "");

        String value = AbstractPromptBuilder.customContextValue(PromptType.SQL_AGENT, state(), surface);

        assertThat(value).isNotBlank().contains("정수로.").contains("합계행");
        assertThat(out.getUserPrompt()).isEqualTo(value);
    }
}
