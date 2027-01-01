package com.daquv.quviagent.runtime.tool.canvas;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — ControlCanvas 는 에이전트가 보낸 입력을 아는 종류·모양의 데이터로만 화면에 보내고(모르는 종류·빠진 칸·긴 값·많은 단계는
 * 화면에 묻기 전에 거절), 기다리는 시간을 요청에 싣고, 단계의 수는 배포가 정한 만큼만 받으며, 어느 탭에 했는지 말한다. 이름을 준 탭이 앞에 없으면 아무것도 하지 않는다. 화면이 거절한 까닭(마지막 스냅샷에 없는 qid)과 고정된 이름의 까닭은 그대로
 * 전해지고, 시간 안에 답이 없으면 다시 읽으라고 답한다.
 *
 * Rule: CW-I25, CW-I29
 */
class ControlCanvasToolTest {

    private static final String NAME = "Plant A";
    private static final String VALUE = "2026-01";

    private FakeScreen screen;
    private boolean stale;
    private String reason;

    @BeforeEach
    void setUp() {
        screen = new FakeScreen();
        // 요청을 받자마자 이름·값이 든 스냅샷으로 답하는 화면.
        screen.reply = look -> {
            if (reason != null) {
                return "{\"ok\":false,\"reason\":\"" + reason + "\"}";
            }
            Map<String, Object> tab = Map.of("qid", "q1", "role", "tab", "name", NAME, "state", List.of("selected", "current", "glowing"),
                    "box", List.of(0, 0, 10, 10));
            Map<String, Object> field = Map.of("qid", "q2", "role", "field", "name", "Period", "value", VALUE,
                    "box", List.of(0, 20, 100, 20));
            Map<String, Object> shape = new LinkedHashMap<>();
            shape.put("page", "outputs/page.html");
            shape.put("viewport", Map.of("width", 390, "height", 700));
            shape.put("actions", List.of(Map.of("action", "click", "ok", true, "qid", "q1"),
                    Map.of("action", "click", "ok", false, "qid", "q9", "reason", "unknown-qid")));
            shape.put("elements", List.of(tab, field));
            if (stale) {
                shape.put("stale", true);
            }
            try {
                return JsonMappers.DEFAULT.writeValueAsString(Map.of("ok", true, "shape", shape));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
    }

    private String control(Map<String, Object> args, long waitMs) {
        return new ControlCanvasTool(waitMs, ControlCanvasTool.DEFAULT_MAX_STEPS).execute(screen.control, "c", ControlCanvasTool.NAME, args);
    }

    private String control(Map<String, Object> args) {
        return control(args, 5_000);
    }

    @Test
    void theResultCarriesTheScreensNamesAndValues() {
        String result = control(Map.of());

        assertThat(result).contains(NAME).contains(VALUE).contains("\"selected\"").contains("\"box\"");
        assertThat(screen.asked).singleElement().satisfies(l -> {
            assertThat(l.mode()).isEqualTo(Entry.CanvasLook.CONTROL);
            assertThat(l.actions()).isEmpty();
        });
    }

    @Test
    void aStepOfAnUnknownKindOrMissingFieldIsRefusedBeforeAskingTheScreen() {
        for (Map<String, Object> step : List.<Map<String, Object>>of(
                Map.of("action", "eval", "qid", "q1"),
                Map.of("action", "click"),
                Map.of("action", "set_value", "qid", "q1"),
                Map.of("action", "set_value", "qid", "q1", "value", "x".repeat(501)),
                Map.of("action", "click", "qid", "q1\"]; alert(1)//"),
                Map.of("action", "scroll", "dy", 0),
                Map.of("action", "key", "key", ""))) {
            String result = control(Map.of("actions", List.of(step)));
            assertThat(ToolResponse.errorCode(result)).as(step.toString()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
        assertThat(screen.asked).isEmpty();
    }

    @Test
    void moreStepsThanTheBoundIsRefused() {
        List<Map<String, Object>> six = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            six.add(Map.of("action", "key", "key", "Enter"));
        }

        assertThat(ToolResponse.errorCode(control(Map.of("actions", six)))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(screen.asked).isEmpty();
    }

    @Test
    void theStepsTheDeploymentAllowsAreDeclaredAndTaken_andTheScreenIsToldTheWait() {
        List<Map<String, Object>> three = Collections.nCopies(3, Map.of("action", "key", "key", "Enter"));
        ControlCanvasTool tool = new ControlCanvasTool(7_000, 2);

        assertThat(ToolResponse.errorCode(tool.execute(screen.control, "c", ControlCanvasTool.NAME, Map.of("actions", three))))
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(screen.asked).isEmpty();
        tool.execute(screen.control, "c", ControlCanvasTool.NAME, Map.of("actions", three.subList(0, 2)));
        assertThat(screen.asked).singleElement().satisfies(l -> assertThat(l.waitMs()).isEqualTo(7_000));

        for (ToolDefinition d : List.of(ControlCanvasTool.definition(2), ControlCanvasTool.appDefinition(2))) {
            assertThat(JsonMappers.DEFAULT.valueToTree(d.getParameters()).at("/properties/actions/maxItems").asInt()).isEqualTo(2);
        }
    }

    // The Canvas itself is changed only by a call that says so, and a tab with unsaved work closes only with discard.
    @Test
    void aChangeOfTheCanvasGoesAloneAndIsToldAsTheScreenStandsAfterIt() {
        screen.reply = look -> "{\"ok\":true,\"shape\":{\"open\":true,\"tabs\":[{\"name\":\"outputs/a.html\",\"shown\":true}]}}";

        assertThat(control(Map.of("canvas", "close_tab", "name", "outputs/b.html"))).contains("\"canvasOpen\":true")
                .contains("\"tabs\":[\"outputs/a.html\"]").contains("\"front\":\"outputs/a.html\"");
        control(Map.of("canvas", "close_tab", "name", "outputs/b.html", "discard", true));
        assertThat(screen.asked).extracting(Entry.CanvasLook::mode).containsOnly(Entry.CanvasLook.TABS);
        assertThat(screen.asked).extracting(Entry.CanvasLook::actions).containsExactly(
                List.of(Map.of("action", "close_tab")), List.of(Map.of("action", "close_tab", "discard", true)));

        for (Map<String, Object> refused : List.<Map<String, Object>>of(Map.of("canvas", "hide"), Map.of("canvas", "show_tab"),
                Map.of("canvas", "open", "actions", List.of(Map.of("action", "key", "key", "Enter"))))) {
            assertThat(ToolResponse.isError(control(refused))).as(refused.toString()).isTrue();
        }
        assertThat(screen.asked).hasSize(2);

        screen.reply = look -> "{\"ok\":false,\"reason\":\"unsaved\"}";
        assertThat(control(Map.of("canvas", "close_tab", "name", "outputs/a.html"))).contains("has not saved");
        screen.reply = look -> null;
        assertThat(control(Map.of("canvas", "close"), 50)).contains("Nothing is known to have been");
    }

    @Test
    void theStepsReachTheScreenAsPlainData() {
        control(Map.of("actions", List.of(
                Map.of("action", "set_value", "qid", "q2", "value", VALUE),
                Map.of("action", "select", "qid", "q3", "value", NAME),
                Map.of("action", "scroll", "dy", 300))));

        assertThat(screen.asked.get(0).actions()).containsExactly(
                Map.of("action", "set_value", "qid", "q2", "value", VALUE),
                Map.of("action", "select", "qid", "q3", "value", NAME),
                Map.of("action", "scroll", "dy", 300.0));
    }

    @Test
    void aStaleQidIsReportedAndTheCurrentSnapshotIsKept() {
        stale = true;

        String result = control(Map.of("actions", List.of(Map.of("action", "click", "qid", "q9"))));

        assertThat(result).contains("\"stale\"").contains("\"elements\"").contains("\"unknown-qid\"");
    }

    @Test
    void onlyTheKnownStatesOfAnElementAreKept_currentAmongThem() {
        String result = control(Map.of());

        assertThat(result).contains("[\"selected\",\"current\"]").doesNotContain("glowing");
    }

    @Test
    void nothingOpenIsSaidByItsOwnCode() {
        reason = "nothing-open";

        assertThat(ToolResponse.errorCode(control(Map.of()))).isEqualTo(CanvasScreen.CANVAS_EMPTY);
    }

    @Test
    void theTabItMustActOnReachesTheScreen_andTheTabItActedOnComesBack() {
        assertThat(control(Map.of("name", "page.html"))).contains("\"page\":\"outputs/page.html\"");
        assertThat(screen.asked).singleElement().satisfies(l -> assertThat(l.name()).isEqualTo("outputs/page.html"));

        reason = "other-tab";
        String refused = control(Map.of("name", "outputs/page.html"));
        assertThat(ToolResponse.errorCode(refused)).isEqualTo(CanvasScreen.SCREEN_COULD_NOT_CONTROL);
        assertThat(refused).contains("Another tab");

        assertThat(ToolResponse.errorCode(control(Map.of("name", "data.csv")))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    void aReasonTheScreenGivesByCodeIsSaid() {
        reason = "not-shown";

        String result = control(Map.of());

        assertThat(ToolResponse.errorCode(result)).isEqualTo(CanvasScreen.SCREEN_COULD_NOT_CONTROL);
        assertThat(result).contains("not on the user's screen");
    }

    @Test
    void aScreenThatDoesNotAnswerInTimeSaysToReadAgain() {
        screen.reply = null;

        String result = control(Map.of(), 50);

        assertThat(ToolResponse.errorCode(result)).isEqualTo(CanvasScreen.SCREEN_DID_NOT_ANSWER);
        assertThat(result).contains("read the screen again");
        assertThat(screen.closed()).hasSize(1);
    }

    @Test
    void aPagesOwnToolIsCalledWithValuesOnlyAndWhatItAnsweredComesBackCut() throws Exception {
        screen.reply = look -> "{\"ok\":true,\"shape\":{\"elements\":[],\"context\":\"lens=month\",\"secretPart\":1,\"tools\":["
                + "{\"name\":\"set_lens\",\"description\":\"Changes the lens\",\"inputSchema\":{\"type\":\"object\"},\"run\":\"x\"},"
                + "{\"name\":\"bad name\"}],\"actions\":[{\"action\":\"call\",\"tool\":\"set_lens\",\"ok\":true,\"result\":\""
                + "r".repeat(9000) + "\"}]}}";
        var data = JsonMappers.DEFAULT.readTree(control(Map.of("actions",
                List.of(Map.of("action", "call", "tool", "set_lens", "args", Map.of("lens", "month")))))).path("data");
        assertThat(screen.asked.get(0).actions()).containsExactly(
                Map.of("action", "call", "tool", "set_lens", "args", Map.of("lens", "month")));
        assertThat(data.path("tools")).hasSize(1);
        assertThat(data.at("/tools/0").fieldNames()).toIterable().containsExactly("name", "description", "inputSchema");
        assertThat(data.at("/actions/0/result").asText()).hasSize(8000);
        assertThat(data.path("context").asText()).isEqualTo("lens=month");
        assertThat(data.has("secretPart")).isFalse();

        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("action", "call"),
                Map.of("action", "call", "tool", "no space"), Map.of("action", "call", "tool", "t", "args", "code()"),
                Map.of("action", "call", "tool", "t", "args", Map.of("x", "y".repeat(8001))))) {
            assertThat(control(Map.of("actions", List.of(wrong)))).contains(ToolResponse.INVALID_ARGUMENT);
        }
        assertThat(screen.asked).hasSize(1);
    }

    @Test
    void theAppOfTheScreenThatOpenedTheTurnIsAskedWithoutACanvasAndForItsToolsOnly() {
        List<Entry.CanvasLook> asked = new ArrayList<>();
        screen.reply = look -> {
            asked.add(look);
            return "{\"ok\":true,\"shape\":{\"actions\":[{\"action\":\"call\",\"tool\":\"show_month\",\"ok\":true,\"result\":\"March\"}],"
                    + "\"context\":\"month=3\"}}";
        };
        ControlCanvasTool app = ControlCanvasTool.forApp(5_000, ControlCanvasTool.DEFAULT_MAX_STEPS);

        String click = app.execute(screen.control, "c", ControlCanvasTool.NAME,
                Map.of("actions", List.of(Map.of("action", "click", "qid", "q1"))));
        assertThat(click).contains(ToolResponse.INVALID_ARGUMENT);
        assertThat(asked).isEmpty();

        String called = app.execute(screen.control, "c", ControlCanvasTool.NAME,
                Map.of("actions", List.of(Map.of("action", "call", "tool", "show_month", "args", Map.of("month", 3)))));
        assertThat(called).contains("March", "month=3").doesNotContain("elements");
        assertThat(asked).extracting(Entry.CanvasLook::mode).containsExactly(Entry.CanvasLook.APP);
    }
}
