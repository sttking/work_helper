package com.daquv.quvi.agent.common.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.dto.tool.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — "agent 는 도구 수와 무관하게 Resident 와 LoadTools(와 Skill·AskUserQuestion)만 정의째 싣고
 * 나머지는 이름만 싣는다. LoadTools 로 펼친 도구는 그 결과가 대화에 남아 있는 동안 실리고, 걸린 도구가 전부
 * Resident 인 agent 는 아무것도 미루지 않는다." 의 executable 잠금. seed 의 residentIn 이 없는 node type 을 가리켜 조용히 아무것도 Resident 로
 * 만들지 못하는 것도 여기서 잡는다. 이름 목록의 묶음 머리마다 그 묶음이 답하는 질문 한 문장이 서고, seed 의 group 은
 * 모두 그 문장을 가진다. 그 문장은 묶음의 도구가 node 에 모두 설 때만 서고, 일부만 서면 선 도구마다 제 설명의 첫 문장이 선다.
 * 이 사람이 쓸 수 있는데 node 에 붙지 않은 도구를 펼치려 하면 "모른다" 가 아니라 꺼져 있다는 것과 붙이는 곳을 답하고, 이 사람의
 * 역할이 싣지 않는 도구를 펼치려 하면 그것을 쓰는 역할을 답한다. 둘 다 아무것도 펼치지 않는다.
 *
 * Rule: PL-I11, UX-C2, UX-I5
 */
class ToolDeferralTest {

    private static ToolDefinition def(String name) {
        return ToolDefinition.builder().name(name).description(name + " 설명").parameters(Map.of()).build();
    }

    private static List<ToolDefinition> tools(int count, String... extra) {
        List<ToolDefinition> out = new ArrayList<>();
        for (String name : extra) {
            out.add(def(name));
        }
        IntStream.range(out.size(), count).forEach(i -> out.add(def("Tool" + i)));
        return out;
    }

    private static List<String> names(List<ToolDefinition> defs) {
        return defs.stream().map(ToolDefinition::getName).toList();
    }

    private static List<ConversationMessage> loadedVia(ToolDeferral deferral, String id, List<String> names) {
        ToolCall call = ToolCall.builder().id(id).name(ToolDeferral.LOAD_TOOLS)
                .arguments(Map.of("names", names)).build();
        String result = deferral.load(Map.of("names", names), List.of());
        List<ConversationMessage> conversation = new ArrayList<>();
        conversation.add(ConversationMessage.user("q"));
        conversation.add(ConversationMessage.assistantWithToolCalls(List.of(call)));
        conversation.add(ConversationMessage.toolResult(id, result));
        return conversation;
    }

    @Test
    void eachGroupLineCarriesTheQuestionItAnswers() {
        List<ToolDefinition> linked = tools(12, "ReadEvalStatus", "ListWorkflows");
        ToolDeferral deferral = ToolDeferral.of(linked, Set.of(),
                Map.of("ReadEvalStatus", "Eval Case", "ListWorkflows", "Workflow·로그"),
                Map.of("Eval Case", "Eval Case 의 질문·Gold SQL·판정을 볼 때"));

        assertThat(deferral.catalog())
                .contains("- Eval Case: ReadEvalStatus — Eval Case 의 질문·Gold SQL·판정을 볼 때\n")
                .contains("- Workflow·로그: ListWorkflows\n");
    }

    /** LoadTools 정의와 카탈로그 머리는 seed 행이 아니라 코드가 만들어 prompt 언어 설정을 못 타므로, 영어 한 벌이어야 한다. */
    /** 묶음의 일부만 선 node 에서 when 을 세우면 모델은 없는 도구의 일을 선 도구로 하려 든다. */
    @Test
    void aGroupOnlyPartlyStanding_showsEachStandingToolsFirstSentence_notTheGroupsWhen() {
        List<ToolDefinition> linked = new ArrayList<>(tools(12));
        linked.add(ToolDefinition.builder().name("CreateBranch")
                .description("Opens a new Branch from main. Call it before the first edit.").parameters(Map.of()).build());
        Map<String, String> groups = Map.of("CreateBranch", "Branch", "ReadVersions", "Branch");
        Map<String, String> whens = Map.of("Branch", "When opening a Branch, or when reading Pull Requests");

        String partly = ToolDeferral.of(linked, Set.of(), groups, whens).catalog();
        linked.add(def("ReadVersions"));
        String whole = ToolDeferral.of(linked, Set.of(), groups, whens).catalog();

        assertThat(partly).contains("- Branch:\n  - CreateBranch — Opens a new Branch from main.\n")
                .doesNotContain("reading Pull Requests");
        assertThat(whole).contains("- Branch: CreateBranch, ReadVersions — When opening a Branch, or when reading Pull Requests\n");
    }

    /** Resident 로 선 도구도 묶음을 채운다 — 정의째 실려 있으니 묶음의 질문을 받을 도구가 node 에 있다. */
    @Test
    void aResidentMemberCountsAsStanding() {
        List<ToolDefinition> linked = tools(12, "ReadEvalStatus", "EditEval");
        String catalog = ToolDeferral.of(linked, Set.of("EditEval"),
                Map.of("ReadEvalStatus", "Eval Case", "EditEval", "Eval Case"),
                Map.of("Eval Case", "Eval Case 를 볼 때·돌릴 때")).catalog();

        assertThat(catalog).contains("- Eval Case: ReadEvalStatus — Eval Case 를 볼 때·돌릴 때\n");
    }

    /** 머리만 선 묶음은 어떤 질문이 그리로 오는지 말하지 않는다 — 모델은 적용 조건을 문장으로 내놓는 skill 쪽으로 쏠린다. */
    @Test
    void seedGroups_everyGroupAToolNamesHasAWhen_andEveryWhenNamesAUsedGroup() {
        Set<String> used = new TreeSet<>(SeedManifest.readSeededToolGroups().values());
        Map<String, String> whens = SeedManifest.readSeededToolGroupWhens();

        assertThat(whens.keySet()).as("when 이 없는 group").containsAll(used);
        assertThat(used).as("어느 도구도 쓰지 않는 groups 항목").containsAll(whens.keySet());
    }

    /** 첫 호출 tool_choice=named 는 목록의 첫 도구를 강제한다 — Skill·AskUserQuestion 이 앞에 서면 turn 마다 그 호출이 강제된다. */
    @Test
    void theLoadResultCarriesTheSchema_soTheModelCanCallItRightAway() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "EditExpression"), Set.of(), Map.of());

        String result = deferral.load(Map.of("names", List.of("EditExpression")), List.of());

        assertThat(result).contains("\"success\":true").contains("EditExpression 설명").contains("\"parameters\"");
    }

    /** id 를 호출마다 주지 않는 provider(Gemini 는 함수 이름을 id 로 쓴다)에서도 두 번의 펼침이 모두 남는다. */
    @Test
    void seedResidency_namesOnlyToolCallingNodeTypes() {
        SeedManifest.readSeededToolResidency().forEach((tool, nodeTypes) -> nodeTypes.forEach(name -> {
            NodeType type = NodeType.valueOf(name);
            assertThat(type.isToolCalling()).as("%s 의 residentIn %s", tool, name).isTrue();
        }));
    }

    @Test
    void askUserQuestionIsResidentInEveryToolCallingNode() {
        for (NodeType type : NodeType.values()) {
            if (type.isToolCalling()) {
                assertThat(ToolDeferral.of(type, tools(3, "AskUserQuestion")).isDeferred("AskUserQuestion"))
                        .as(type.name()).isFalse();
            }
        }
    }

}
