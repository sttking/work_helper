package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;

/**
 * invariant — "agent 는 Resident 와 LoadTools(와 Skill·AskUserQuestion)만 정의째 싣고 나머지는 이름만 싣는다. LoadTools 로 펼친 도구는
 * 그 결과가 대화에 남아 있는 동안 실리고, 걸린 도구가 전부 Resident 인 루프는 아무것도 미루지 않는다." 의 executable 잠금. 이름 목록의
 * 묶음 머리마다 그 묶음이 답하는 질문 한 문장이 서고, 묶음은 모두 그 문장을 가진다. 그 문장은 묶음의 도구가 루프에 모두 설 때만 서고,
 * 일부만 서면 선 도구마다 제 설명의 첫 문장이 선다. quvi-data 의 ToolDeferralTest 에서 옮겼다 — node 종류·node override·붙지 않은 도구·
 * 역할이 싣지 않는 도구를 다루는 것은 이 agent 에 그 개념이 없어 옮기지 않았다.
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

    private static List<LlmMessage> loadedVia(ToolDeferral deferral, String id, List<String> names) {
        ToolCall call = ToolCall.builder().id(id).name(ToolDeferral.LOAD_TOOLS)
                .arguments(Map.of("names", names)).build();
        String result = deferral.load(Map.of("names", names), List.of());
        List<LlmMessage> conversation = new ArrayList<>();
        conversation.add(LlmMessage.user("q"));
        conversation.add(LlmMessage.assistantWithToolCalls(List.of(call)));
        conversation.add(LlmMessage.toolResult(id, result));
        return conversation;
    }

    @Test
    void allResident_areAllLoaded_andNoLoadToolsOrCatalogAppears() {
        List<ToolDefinition> linked = tools(0, "Read", "Write", "Skill", "AskUserQuestion");
        ToolDeferral deferral = ToolDeferral.of(linked, Set.of("Read", "Write"), Map.of());

        assertThat(deferral.active()).isFalse();
        assertThat(deferral.activeTools(List.of())).isEqualTo(linked);
        assertThat(deferral.catalog()).isEmpty();
    }

    @Test
    void evenAFewTools_onlyResidentLoadToolsSkillAndAskUserQuestionCarrySchemas_restAreNamesInTheCatalog() {
        List<ToolDefinition> linked = tools(0, "AskUserQuestion", "Skill", "GetTableSchema", "EditExpression",
                "someServer__mcpTool");
        ToolDeferral deferral = ToolDeferral.of(linked, Set.of("GetTableSchema"), Map.of("EditExpression", "편집"));

        assertThat(names(deferral.activeTools(List.of())))
                .containsExactly("GetTableSchema", ToolDeferral.LOAD_TOOLS, "AskUserQuestion", "Skill");
        assertThat(deferral.catalog())
                .contains("- 편집: EditExpression")
                .contains("someServer__mcpTool")
                .doesNotContain("GetTableSchema").doesNotContain("Skill");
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
    @Test
    void theLoadToolsDefinitionAndCatalogHeadAreEnglishOnly() {
        List<ToolDefinition> linked = tools(0, "EditExpression", "someServer__mcpTool");
        ToolDeferral deferral = ToolDeferral.of(linked, Set.of(), Map.of("EditExpression", "Expression"));

        ToolDefinition loadTools = deferral.activeTools(List.of()).stream()
                .filter(d -> ToolDeferral.LOAD_TOOLS.equals(d.getName())).findFirst().orElseThrow();
        String shown = loadTools.getDescription() + loadTools.getParameters() + deferral.catalog();

        assertThat(shown).doesNotContainPattern("[\\uAC00-\\uD7A3]");
        assertThat(deferral.catalog()).contains("Expand them with " + ToolDeferral.LOAD_TOOLS);
    }

    /** 묶음의 일부만 선 루프에서 when 을 세우면 모델은 없는 도구의 일을 선 도구로 하려 든다. */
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

    /** Resident 로 선 도구도 묶음을 채운다 — 정의째 실려 있으니 묶음의 질문을 받을 도구가 루프에 있다. */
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
    void groups_everyGroupAToolNamesHasAWhen_andEveryWhenNamesAUsedGroup() {
        Set<String> used = new TreeSet<>(ToolDeferral.groups().values());
        Map<String, String> whens = ToolDeferral.groupWhens();

        assertThat(whens.keySet()).as("when 이 없는 group").containsAll(used);
        assertThat(used).as("어느 도구도 쓰지 않는 groups 항목").containsAll(whens.keySet());
    }

    /** 첫 호출 tool_choice=named 는 목록의 첫 도구를 강제한다 — Skill·AskUserQuestion 이 앞에 서면 turn 마다 그 호출이 강제된다. */
    @Test
    void withoutResidents_loadToolsLeads_notSkillOrAskUserQuestion() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "AskUserQuestion", "Skill"), Set.of(), Map.of());

        assertThat(names(deferral.activeTools(List.of())).get(0)).isEqualTo(ToolDeferral.LOAD_TOOLS);
    }

    @Test
    void aLoadedToolStaysWhileItsResultIsInTheConversation_andIsDeferredAgainWhenTheResultIsGone() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "EditExpression"), Set.of(), Map.of());
        List<LlmMessage> conversation = loadedVia(deferral, "c1", List.of("EditExpression"));

        assertThat(names(deferral.activeTools(conversation))).contains("EditExpression");

        // 압축이 tool result 를 요약으로 바꾼 상태 — 펼친 증거가 없다.
        List<LlmMessage> compacted = List.of(conversation.get(0), conversation.get(1),
                LlmMessage.toolResult("c1", "(요약됨)"));
        assertThat(names(deferral.activeTools(compacted))).doesNotContain("EditExpression");
    }

    @Test
    void theLoadResultCarriesTheSchema_soTheModelCanCallItRightAway() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "EditExpression"), Set.of(), Map.of());

        String result = deferral.load(Map.of("names", List.of("EditExpression")), List.of());

        assertThat(result).contains("\"success\":true").contains("EditExpression 설명").contains("\"parameters\"");
    }

    @Test
    void oneUnknownName_loadsNothing() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "EditExpression"), Set.of(), Map.of());

        String result = deferral.load(Map.of("names", List.of("EditExpression", "NoSuchTool")), List.of());

        assertThat(result).contains("\"success\":false").contains(ToolResponse.INVALID_ARGUMENT).contains("Unknown tool [NoSuchTool]")
                .contains("Nothing was loaded");
        List<LlmMessage> conversation = new ArrayList<>(loadedVia(deferral, "c1", List.of()));
        conversation.set(2, LlmMessage.toolResult("c1", result));
        assertThat(names(deferral.activeTools(conversation))).doesNotContain("EditExpression");
    }

    /** id 를 호출마다 주지 않는 provider(Gemini 는 함수 이름을 id 로 쓴다)에서도 두 번의 펼침이 모두 남는다. */
    @Test
    void twoLoadsWithTheSameCallId_areBothKept() {
        ToolDeferral deferral = ToolDeferral.of(tools(12, "EditExpression", "GetLog"), Set.of(), Map.of());
        ToolCall first = ToolCall.builder().id("LoadTools").name("LoadTools")
                .arguments(Map.of("names", List.of("EditExpression"))).build();
        ToolCall second = ToolCall.builder().id("LoadTools").name("LoadTools")
                .arguments(Map.of("names", List.of("GetLog"))).build();
        List<LlmMessage> conversation = List.of(
                LlmMessage.assistantWithToolCalls(List.of(first, second)),
                LlmMessage.toolResult("LoadTools", deferral.load(Map.of("names", List.of("EditExpression")), List.of())),
                LlmMessage.toolResult("LoadTools", deferral.load(Map.of("names", List.of("GetLog")), List.of())));

        assertThat(names(deferral.activeTools(conversation))).contains("EditExpression", "GetLog");
    }

    @Test
    void askUserQuestionAndSkillAreResidentWhateverTheDefaultsSay() {
        List<ToolDefinition> linked = tools(3, "AskUserQuestion", "Skill");

        assertThat(ToolDeferral.of(linked, Set.of(), Map.of()).isDeferred("AskUserQuestion")).isFalse();
        assertThat(ToolDeferral.of(linked, Set.of(), Map.of()).isDeferred("Skill")).isFalse();
        assertThat(ToolDeferral.of(linked).isDeferred("AskUserQuestion")).isFalse();
    }

    /** 붙은 서버의 도구는 이름과 무관하게 모두 Deferred 이고, 그 서버의 묶음 하나로 선다 — "언제" 는 서버 instructions 의 첫 문장이다. */
    @Test
    void everyServerToolIsDeferredUnderItsServer_whoseFirstInstructionSentenceSaysWhen_whateverTheToolsAreCalled() {
        List<ToolDefinition> linked = tools(0, "LookUp", "FillSentence", "PeekRows", "AskUserQuestion", "Skill", "Bash",
                "WriteFile", "SaveResultToFile", "UpdatePlan", "OpenInCanvas", "LoadFromCanvas", "LookAtCanvas",
                "ControlCanvas", "SearchWeb", "FetchWeb", "delegate");
        ToolDeferral deferral = ToolDeferral.of(linked, List.of(), ToolDeferral.ServerGroups.of("warehouse",
                List.of("LookUp", "FillSentence", "PeekRows"),
                "Read the warehouse's tables as the signed-in user. Ask LookUp first."));

        assertThat(names(deferral.activeTools(List.of()))).containsExactly("delegate", ToolDeferral.LOAD_TOOLS,
                "AskUserQuestion", "Skill");
        assertThat(deferral.deferredNames()).containsExactly("LookUp", "FillSentence", "PeekRows", "Bash", "WriteFile",
                "SaveResultToFile", "UpdatePlan", "OpenInCanvas", "LoadFromCanvas", "LookAtCanvas", "ControlCanvas",
                "SearchWeb", "FetchWeb");
        assertThat(deferral.catalog()).contains("- warehouse: LookUp, FillSentence, PeekRows — Read the warehouse's tables "
                + "as the signed-in user.");
    }

    /** 서버의 묶음으로 오지 않은 이름은 미루지 않는다 — agent 만의 delegate 처럼 몇 개든 정의째 실린다. */
    @Test
    void aToolNoServerGroupNamesAndNoBuiltInDefers_staysResident() {
        List<ToolDefinition> linked = tools(0, "LookUp", "delegate", "lookup", "other__lookup", "Bash");
        ToolDeferral deferral = ToolDeferral.of(linked);

        assertThat(names(deferral.activeTools(List.of()))).containsExactly("LookUp", "delegate", "lookup",
                "other__lookup", ToolDeferral.LOAD_TOOLS);
        assertThat(deferral.deferredNames()).containsExactly("Bash");
    }

    @Test
    void theFilesGroupLineCarriesItsQuestionOnlyWhenEveryToolOfTheGroupStands() {
        String whole = ToolDeferral.of(tools(0, "Bash", "WriteFile", "SaveResultToFile")).catalog();
        String partly = ToolDeferral.of(tools(0, "Bash", "WriteFile")).catalog();

        assertThat(whole).contains("- Files: Bash, WriteFile, SaveResultToFile — When reading, searching or changing a file");
        assertThat(partly).contains("- Files:\n  - Bash — Bash 설명\n  - WriteFile — WriteFile 설명\n")
                .doesNotContain("When reading, searching");
    }

    @Test
    void anExplicitlyNamedToolIsResident_whileTheRestKeepTheDefaults() {
        List<ToolDefinition> linked = tools(0, "LookUp", "Bash", "WriteFile");
        ToolDeferral deferral = ToolDeferral.of(linked, List.of("Bash"));

        assertThat(names(deferral.activeTools(List.of()))).containsExactly("LookUp", "Bash", ToolDeferral.LOAD_TOOLS);
        assertThat(deferral.isDeferred("WriteFile")).isTrue();
    }

    @Test
    void whenNothingIsLinkedOrEverythingIsResident_noLoadToolsIsOffered() {
        assertThat(ToolDeferral.of(List.of()).active()).isFalse();
        assertThat(ToolDeferral.of(tools(0, "LookUp", "FillSentence", "AskUserQuestion", "other__lookup"))
                .active()).isFalse();
    }

    /** 앞 압축이 나른 도구의 호출은 이미 접혀 대화에 없다 — 그 뒤 부르지 않았어도 다음 압축이 다시 나른다. */
    @Test
    void aToolCarriedByOneFoldIsCarriedByTheNext_evenWhenNotCalledInBetween() {
        ToolDeferral deferral = ToolDeferral.of(tools(0, "Read", "lookup", "record", "odd"), Set.of("Read"), Map.of());
        ContextCompactor compactor = new ContextCompactor(older -> "summary");
        List<LlmMessage> conversation = loadedVia(deferral, "l1", List.of("lookup", "record", "odd"));
        called(conversation, "c1", "record");
        List.of("c2", "c3", "c4").forEach(id -> called(conversation, id, "lookup"));

        List<LlmMessage> once = new ArrayList<>(compactor.compactMidTurn(conversation, 0, false, deferral::carriedLine));
        List.of("c5", "c6", "c7").forEach(id -> called(once, id, "lookup"));
        List<LlmMessage> twice = compactor.compactMidTurn(once, 0, false, deferral::carriedLine);

        assertThat(deferral.loadedIn(once)).containsExactlyInAnyOrder("lookup", "record");
        assertThat(deferral.loadedIn(twice)).containsExactlyInAnyOrder("lookup", "record");
    }

    private static void called(List<LlmMessage> conversation, String id, String name) {
        conversation.add(LlmMessage.assistantWithToolCalls(
                List.of(ToolCall.builder().id(id).name(name).arguments(Map.of()).build())));
        conversation.add(LlmMessage.toolResult(id, "{}"));
    }
}
