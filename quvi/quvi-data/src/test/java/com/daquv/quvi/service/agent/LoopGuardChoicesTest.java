package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.LoopGuard;
import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 헛도는 loop 선택지 6개(횟수 2·on/off 4)는 그 칸을 읽는 node 의 편집 화면에만 서고, 횟수 칸은 런타임이 끔으로 읽는
 * 값(0·1)을 저장 전에 거절한다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>SQL_AGENT 는 횟수 2 + finalOnLimit·textToolCallGuard·lengthRetryNudge 이고 finalAfterDataResponse 는 없다 — 그 node 는
 *       MakeDataResponse 를 부르지 않아 켜도 아무 일이 없다.</li>
 *   <li>ORCHESTRATOR 는 횟수 2 + on/off 4, QUVI_BOT·PROSPECTOR 는 횟수 2 + on/off 3 이다. 걷어낸 forceFinalAfter 는 어느 node
 *       에도 서지 않는다.</li>
 *   <li>tool 을 부르지 않는 node 에는 여섯 칸 어느 것도 서지 않는다 — 읽지 않는 칸을 보이면 켜 둔 값이 아무 일도 하지 않는데 화면은
 *       켜졌다고 말한다.</li>
 *   <li>빈 칸(기본값)은 finalOnLimit 만 켬이고 나머지는 끔이다 — 화면이 빈 칸을 이 값으로 그린다.</li>
 *   <li>화면이 빈 칸으로 그리는 값은 런타임이 빈 칸을 푸는 값과 같다 — 기본값 상수를 바꾸면 둘이 함께 바뀐다.</li>
 *   <li>tool 호출 강제(toolCallRequired)는 tool 을 부르는 node 마다 서고 빈 칸은 끔이다.</li>
 *   <li>횟수 칸 0·1 은 {@code "<칸> must be 2 or more: <값>"} 으로 거절하고, 빈 칸(null)과 2 이상은 통과한다.</li>
 * </ul>
 *

 */
class LoopGuardChoicesTest {

    private static final Set<String> COUNTS = Set.of("noProgressWarnAfter", "sameToolWarnAfter");
    private static final Set<String> SWITCHES = Set.of("finalOnLimit", "finalAfterDataResponse", "textToolCallGuard",
            "lengthRetryNudge");

    private static Set<String> loopGuardKeysOf(NodeType node) {
        Set<String> keys = new HashSet<>();
        NodeOverrideChoices.numberDefaults(node).keySet().stream().filter(COUNTS::contains).forEach(keys::add);
        NodeOverrideChoices.switchDefaults(node).keySet().stream().filter(SWITCHES::contains).forEach(keys::add);
        return keys;
    }

    @Test
    void theQueryAgentShowsTwoCountsAndThreeSwitches_withoutTheDataResponseOne() {
        assertThat(loopGuardKeysOf(NodeType.SQL_AGENT)).containsExactlyInAnyOrder(
                "noProgressWarnAfter", "sameToolWarnAfter",
                "finalOnLimit", "textToolCallGuard", "lengthRetryNudge");
    }

    @Test
    void theOrchestratorShowsTwoCountsAndAllFourSwitches() {
        assertThat(loopGuardKeysOf(NodeType.ORCHESTRATOR)).containsExactlyInAnyOrder(
                "noProgressWarnAfter", "sameToolWarnAfter",
                "finalOnLimit", "finalAfterDataResponse", "textToolCallGuard", "lengthRetryNudge");
    }

    @Test
    void theAgentAndProspectorShowTwoCountsAndThreeSwitches() {
        for (NodeType node : List.of(NodeType.QUVI_BOT, NodeType.PROSPECTOR)) {
            assertThat(loopGuardKeysOf(node)).as(node.name()).containsExactlyInAnyOrder(
                    "noProgressWarnAfter", "sameToolWarnAfter",
                    "finalOnLimit", "textToolCallGuard", "lengthRetryNudge");
        }
    }

    @Test
    void theRetiredForceFinalCountIsShownOnNoNode() {
        for (NodeType node : NodeType.values()) {
            assertThat(NodeOverrideChoices.numberDefaults(node)).as(node.name()).doesNotContainKey("forceFinalAfter");
        }
    }

    @Test
    void aNodeThatDoesNotCallToolsShowsNoneOfThem() {
        for (NodeType node : NodeType.values()) {
            if (node.isToolCalling()) continue;
            assertThat(loopGuardKeysOf(node)).as(node.name()).isEmpty();
        }
    }

    /** 빈 칸이 무엇으로 서는지는 화면이 이 값으로 그린다 — 상한에서의 마지막 답만 기본 켬이다. */
    @Test
    void theBlankValueIsOnForTheFinalAnswerAtTheLimitAndOffForTheRest() {
        for (NodeType node : NodeType.values()) {
            if (!node.isToolCalling()) continue;
            NodeOverrideChoices.numberDefaults(node).forEach((key, def) -> {
                if (COUNTS.contains(key)) assertThat(def).as(node + "." + key).isZero();
            });
            NodeOverrideChoices.switchDefaults(node).forEach((key, def) -> {
                if (SWITCHES.contains(key)) assertThat(def).as(node + "." + key).isEqualTo("finalOnLimit".equals(key));
            });
        }
    }

    @Test
    void theBlankValueTheScreenDrawsIsTheOneTheRuntimeReads() {
        LoopGuard blank = LoopGuard.of(new NodeOverride());
        Map<String, Function<LoopGuard, Object>> runtime = Map.of(
                "noProgressWarnAfter", LoopGuard::noProgressWarnAfter,
                "sameToolWarnAfter", LoopGuard::sameToolWarnAfter,
                "finalOnLimit", LoopGuard::finalOnLimit,
                "finalAfterDataResponse", LoopGuard::finalAfterDataResponse,
                "textToolCallGuard", LoopGuard::textToolCallGuard,
                "lengthRetryNudge", LoopGuard::lengthRetryNudge);
        for (NodeType node : NodeType.values()) {
            NodeOverrideChoices.numberDefaults(node).forEach((key, def) -> {
                if (COUNTS.contains(key)) assertThat(runtime.get(key).apply(blank)).as(node + "." + key).isEqualTo(def);
            });
            NodeOverrideChoices.switchDefaults(node).forEach((key, def) -> {
                if (SWITCHES.contains(key)) assertThat(runtime.get(key).apply(blank)).as(node + "." + key).isEqualTo(def);
            });
        }
    }

    /** tool 호출 강제는 tool 을 부르는 node 에만 서고, 빈 칸은 화면과 런타임 모두 끔(매 호출 auto)이다. */
    @Test
    void toolCallRequiredStandsOnEveryToolCallingNode_andItsBlankIsOffOnTheScreenAndAtRuntime() {
        assertThat(LoopGuard.of(new NodeOverride()).toolCallRequired()).isFalse();
        for (NodeType node : NodeType.values()) {
            if (node.isToolCalling()) {
                assertThat(NodeOverrideChoices.switchDefaults(node)).as(node.name()).containsEntry("toolCallRequired", false);
            } else {
                assertThat(NodeOverrideChoices.switchDefaults(node)).as(node.name()).doesNotContainKey("toolCallRequired");
            }
        }
    }

    @Test
    void aCountOfZeroOrOneIsRefusedWithTheFieldAndTheValue() {
        List<Field> fields = List.of(
                new Field("noProgressWarnAfter", NodeOverride::setNoProgressWarnAfter),
                new Field("sameToolWarnAfter", NodeOverride::setSameToolWarnAfter));
        for (Field field : fields) {
            for (int value : new int[] {0, 1}) {
                NodeOverride o = new NodeOverride();
                field.setter().accept(o, value);
                assertThat(NodeOverrideChoices.stallCountRefusal(o))
                        .isEqualTo(field.name() + " must be 2 or more: " + value);
            }
            for (int value : new int[] {2, 3, 50}) {
                NodeOverride o = new NodeOverride();
                field.setter().accept(o, value);
                assertThat(NodeOverrideChoices.stallCountRefusal(o)).as(field.name() + "=" + value).isNull();
            }
        }
    }

    @Test
    void blankCountsAreOffAndPass() {
        NodeOverride blank = new NodeOverride();
        blank.setFinalOnLimit(true);

        assertThat(NodeOverrideChoices.stallCountRefusal(blank)).isNull();
        assertThat(NodeOverrideChoices.stallCountRefusal(new NodeOverride())).isNull();
    }

    private record Field(String name, BiConsumer<NodeOverride, Integer> setter) {}
}
