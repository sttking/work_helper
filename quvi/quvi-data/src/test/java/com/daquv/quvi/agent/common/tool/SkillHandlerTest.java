package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;


import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder.SkillSurface;
import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.agent.common.skill.SkillCatalog;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>skill 의 본문은 모델이 부른 뒤에야 프롬프트에 실린다.</b> 카탈로그에는
 * 이름과 게이트 설명만 서고, 부르지 않으면 아무것도 실리지 않는다.
 *
 * <p>이 주장이 깨지는 방향은 둘 다 조용하다 — 카탈로그가 본문을 실으면 skill 이 이름만 다른
 * memory 가 되고, 로드가 멱등하지 않으면 같은 지시가 프롬프트에 두 번 들어간다. 어느 쪽도
 * 예외를 내지 않고 답의 모양만 바꾼다.
 *
 * Rule: ACC-I5b, ACC-I5c, ACC-I5d, ACC-I6
 */
class SkillHandlerTest {

    private static final Skill INVENTORY = new Skill(
            "재고 조회 절차", "재고를 묻는 질문이면", "마감 이후 값만 신뢰한다.",
            AgentCustomContextOwnerType.UNIVERSE);
    private static final Skill TOTALS = new Skill(
            "합계행", "표를 요청하면", "합계 행을 붙인다.", AgentCustomContextOwnerType.UNIVERSE);

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setCustomMemories(List.of(new CustomMemory("숫자", "정수로.", null)));
        state.setSkills(List.of(INVENTORY, TOTALS));
        return state;
    }

    /** 당기지 못하는 node(LABEL)가 받는 값 — 도구 기록을 못 보므로 로드된 본문을 이 값으로 받는다. */
    private static String nonPullingValue(AgentState state) {
        return AbstractPromptBuilder.customContextValue(PromptType.LABEL, state, SkillSurface.NONE);
    }

    private static String call(AgentState state, String skillName) throws Exception {
        return callAt(NodeType.SQL_AGENT, state, skillName);
    }

    private static String callAt(NodeType node, AgentState state, String skillName) throws Exception {
        return new SkillHandler(node).execute(state, ToolName.SKILL.wire(),
                skillName == null ? Map.of() : Map.of("skill", skillName));
    }

    /** 실행 루프가 하듯 호출과 결과를 대화에 남긴다. */
    private static String callInConversation(AgentState state, String skillName) throws Exception {
        state.addConversationMessage(ConversationMessage.builder().role("assistant")
                .toolCalls(List.of(ToolCall.builder().id("c").name(ToolName.SKILL.wire())
                        .arguments(Map.of("skill", skillName)).build()))
                .build());
        String result = call(state, skillName);
        state.addConversationMessage(ConversationMessage.builder().role("tool").toolCallId("c").content(result).build());
        return result;
    }

    @Test
    void catalog_carriesTheGateButNotTheBody() {
        String block = SkillCatalog.block(SkillCatalogs.lines(List.of(INVENTORY, TOTALS)));

        assertThat(block)
                .contains("재고 조회 절차").contains("재고를 묻는 질문이면");
        assertThat(block)
                .as("본문이 카탈로그에 실리면 skill 은 이름만 다른 memory 가 된다")
                .doesNotContain("마감 이후 값만 신뢰한다")
                .doesNotContain("합계 행을 붙인다");
    }

    /** 후보가 없으면 프롬프트는 그대로다 — skill 을 안 쓰는 사용자에게 붙는 것이 없어야 한다. */
    @Test
    void catalog_isEmptyWhenNoCandidates() {
        assertThat(SkillCatalog.block(SkillCatalogs.lines(List.of()))).isEmpty();
    }

    @Test
    void load_putsTheBodyIntoBothTheToolResultAndTheInjectedContext() throws Exception {
        AgentState state = state();

        String result = call(state, "재고 조회 절차");

        assertThat(result)
                .as("부른 모델이 같은 turn 에 읽어야 한다")
                .contains("마감 이후 값만 신뢰한다.");
        assertThat(nonPullingValue(state))
                .as("당기지 못하는 node 는 도구 기록이 아니라 이 값을 읽는다")
                .contains("# Loaded skill: 재고 조회 절차").contains("마감 이후 값만 신뢰한다.")
                .contains("정수로.");
        assertThat(nonPullingValue(state))
                .as("부르지 않은 skill 은 실리지 않는다")
                .doesNotContain("합계 행을 붙인다");
    }

    @Test
    void beforeAnyLoad_onlyMemoryIsInjected() {
        AgentState state = state();

        assertThat(nonPullingValue(state))
                .contains("정수로.")
                .doesNotContain("마감 이후 값만 신뢰한다");
    }

    /** 결과는 머리 한 줄 + 등록된 본문 원문이다 — JSON 으로 감싸면 줄바꿈·따옴표가 이스케이프돼 보인다. */
    @Test
    void result_isTheBodyVerbatim() throws Exception {
        AgentState state = state();
        state.setSkills(List.of(new Skill("코드매핑 진단", "코드매핑이 필요한지 볼 때",
                "# 절차\n1. \"코드\" 컬럼을 본다.\n2. Import JSON 을 만든다.", AgentCustomContextOwnerType.UNIVERSE)));

        String result = call(state, "코드매핑 진단");

        assertThat(result).isEqualTo(
                "Launching skill: 코드매핑 진단\n\n# 절차\n1. \"코드\" 컬럼을 본다.\n2. Import JSON 을 만든다.");
    }

    /** 본문이 대화에 남아 있는 동안 다시 불러도 본문을 또 싣지 않는다. */
    @Test
    void reload_whileTheBodyIsInTheConversation_doesNotRepeatIt() throws Exception {
        AgentState state = state();

        callInConversation(state, "재고 조회 절차");
        String second = callInConversation(state, "재고 조회 절차");

        assertThat(second).contains("already loaded").doesNotContain("마감 이후 값만 신뢰한다");
        assertThat(state.getLoadedSkills()).containsExactly("재고 조회 절차");
    }

    /** 압축으로 결과가 대화에서 사라지면 다시 부를 때 본문을 다시 준다 — 아니면 절차를 영영 못 읽는다. */
    @Test
    void reload_afterTheBodyLeftTheConversation_returnsItAgain() throws Exception {
        AgentState state = state();

        callInConversation(state, "재고 조회 절차");
        state.getConversationMessages().clear();
        String again = call(state, "재고 조회 절차");

        assertThat(again).startsWith("Launching skill: 재고 조회 절차").contains("마감 이후 값만 신뢰한다.");
    }

    /**
     * 부른 node 의 system prompt 는 로드 전후가 같다 — 본문은 대화의 결과로 들고 있고, system prompt 가 바뀌면
     * 그 뒤의 대화 전체가 prompt cache 에서 떨어진다.
     */
    /** 결과가 대화에서 사라지면(압축) 부른 node 도 system prompt 로 본문을 받는다. */
    /** 부른 node 가 고르지 않은 skill 은 이름을 알아도 불러지지 않고, 안내 이름에도 나오지 않는다. */
    @Test
    void skillPickedForAnotherNode_isRefusedAsUnknownAndNotListed() throws Exception {
        AgentState state = new AgentState();
        Skill sqlOnly = new Skill("SQL 전용", "SQL 을 쓸 때", "SQL 본문.",
                AgentCustomContextOwnerType.UNIVERSE, Set.of(NodeType.SQL_AGENT));
        Skill orchestratorToo = new Skill("공통 절차", "늘", "공통 본문.",
                AgentCustomContextOwnerType.UNIVERSE, Set.of(NodeType.SQL_AGENT, NodeType.ORCHESTRATOR));
        state.setSkills(List.of(sqlOnly, orchestratorToo));

        String refused = callAt(NodeType.ORCHESTRATOR, state, "SQL 전용");

        assertThat(refused).contains("Unknown skill").contains("공통 절차")
                .doesNotContain("SQL 본문.");
        assertThat(refused.substring(refused.indexOf("Available skills"))).doesNotContain("SQL 전용");
        assertThat(state.getLoadedSkills()).isEmpty();
        assertThat(callAt(NodeType.ORCHESTRATOR, state, "공통 절차")).contains("공통 본문.");
        assertThat(callAt(NodeType.SQL_AGENT, state, "SQL 전용")).contains("SQL 본문.");
    }

    @Test
    void loadedIn_readsOnlySuccessfulSkillResults() {
        List<ConversationMessage> conversation = List.of(
                ConversationMessage.builder().role("assistant").toolCalls(List.of(
                        ToolCall.builder().name(ToolName.SKILL.wire()).arguments(Map.of("skill", "A")).build(),
                        ToolCall.builder().name(ToolName.SKILL.wire()).arguments(Map.of("skill", "없는것")).build(),
                        ToolCall.builder().name("ExecuteSql").arguments(Map.of()).build())).build(),
                ConversationMessage.builder().role("tool").content("Launching skill: A\n\n본문").build(),
                ConversationMessage.builder().role("tool").content("{\"success\":false}").build(),
                ConversationMessage.builder().role("tool").content("Launching skill: 가짜").build());

        assertThat(SkillHandler.loadedIn(conversation)).isEqualTo(Set.of("A"));
    }

    /** 후보 밖의 이름은 로드되지 않는다 — 소유·활성 판정은 질의 진입에서 이미 끝났다. */
    @Test
    void unknownSkill_isRejected_andNothingIsInjected() throws Exception {
        AgentState state = state();

        String result = call(state, "남의 절차");

        assertThat(result).contains("INVALID_ARGUMENT");
        assertThat(state.getLoadedSkills()).isEmpty();
        assertThat(nonPullingValue(state)).doesNotContain("# Loaded skill:");
    }

    @Test
    void missingArgument_listsWhatCanBeLoaded() throws Exception {
        String result = call(state(), null);

        assertThat(result).contains("MISSING_ARGUMENT").contains("재고 조회 절차").contains("합계행");
    }

}
