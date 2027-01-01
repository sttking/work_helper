package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.WorkspaceWhiteboard.Shape;
import com.daquv.quviagent.workspace.WorkspaceWhiteboard.Result;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 말한 도형만 바뀐다. 이름표와 화살표는 도형을 따라가고, 하나라도 할 수 없으면 아무것도 바뀌지 않는다.
 *
 * Rule: SBX-I27
 */
class WorkspaceWhiteboardTest {

    private static Shape shape(Map<String, Object> fields) {
        return JsonMappers.DEFAULT.convertValue(fields, Shape.class);
    }

    private static Result apply(byte[] standing, List<Map<String, Object>> shapes) {
        return WorkspaceWhiteboard.apply(standing, shapes.stream().map(WorkspaceWhiteboardTest::shape).toList());
    }

    private static Map<String, JsonNode> elements(byte[] board) throws Exception {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        JsonMappers.DEFAULT.readTree(board).path("elements").forEach(e -> out.put(e.path("id").asText(), e));
        return out;
    }

    private static JsonNode label(byte[] board, String of) throws Exception {
        return elements(board).values().stream().filter(e -> of.equals(e.path("containerId").asText())).findFirst().orElse(null);
    }

    /** 화면 → 서버, 화살표에 글. */
    private static byte[] drawn() {
        return apply(null, List.of(Map.of("type", "arrow", "id", "calls", "from", "web", "to", "api", "text", "호출"),
                Map.of("type", "rectangle", "id", "web", "x", 0, "y", 0, "text", "웹 화면"),
                Map.of("type", "ellipse", "id", "api", "x", 400, "y", 0, "text", "서버", "fill", "#b2f2bb"))).bytes();
    }

    @Test
    void anArrowJoinsShapesNamedAfterIt_andEachLabelStandsInTheMiddle() throws Exception {
        byte[] board = drawn();

        JsonNode arrow = elements(board).get("calls");
        // 웹 화면의 오른쪽 끝(180)과 서버의 왼쪽 끝(400)에서 5 씩 떨어진다.
        assertThat(arrow.path("x").asDouble()).isEqualTo(185);
        assertThat(arrow.path("y").asDouble()).isEqualTo(40);
        assertThat(arrow.path("points").path(1).path(0).asDouble()).isEqualTo(210);
        assertThat(arrow.path("startBinding").path("elementId").asText()).isEqualTo("web");
        assertThat(elements(board).get("api").path("boundElements").findValuesAsText("id")).contains("calls");
        JsonNode label = label(board, "web");
        assertThat(label.path("x").asDouble() + label.path("width").asDouble() / 2).isEqualTo(90);
        assertThat(label.path("y").asDouble() + label.path("height").asDouble() / 2).isEqualTo(40);
        assertThat(WorkspaceWhiteboard.read(board, 10, 80).shapes()).extracting(s -> s.get("id") + ":" + s.get("text"))
                .containsExactly("calls:호출", "web:웹 화면", "api:서버");
    }

    @Test
    void movingAShapeTakesItsLabelAndArrows_andLeavesTheRestAsItWas() throws Exception {
        byte[] before = drawn();
        Result moved = apply(before, List.of(Map.of("id", "api", "y", 300, "color", "#e03131")));

        assertThat(moved.changed()).containsExactly("api");
        Map<String, JsonNode> now = elements(moved.bytes());
        assertThat(now.get("api").path("backgroundColor").asText()).isEqualTo("#b2f2bb");
        assertThat(now.get("api").path("version").asInt()).isGreaterThan(elements(before).get("api").path("version").asInt());
        JsonNode label = label(moved.bytes(), "api");
        assertThat(label.path("y").asDouble() + label.path("height").asDouble() / 2).isEqualTo(340);
        assertThat(now.get("calls").path("points").path(1).path(1).asDouble()).isPositive();
        assertThat(now.get("web").path("x")).isEqualTo(elements(before).get("web").path("x"));
        assertThat(label(moved.bytes(), "web")).isEqualTo(label(before, "web"));
    }

    /** 사람이 왼쪽 위에 두고 제 손으로 줄을 나눈 이름표. 화살표도 가운데를 겨누지 않는다. */
    private static byte[] arranged() {
        return """
                {"type":"excalidraw","elements":[
                {"id":"a","type":"rectangle","x":0,"y":0,"width":200,"height":100,"boundElements":[{"id":"t","type":"text"},{"id":"go","type":"arrow"}]},
                {"id":"t","type":"text","containerId":"a","x":5,"y":5,"width":61.5,"height":50,"text":"주문\\n접수","originalText":"주문 접수",
                 "fontSize":20,"fontFamily":5,"lineHeight":1.25,"textAlign":"left","verticalAlign":"top"},
                {"id":"b","type":"rectangle","x":400,"y":0,"width":100,"height":100,"boundElements":[{"id":"go","type":"arrow"}]},
                {"id":"go","type":"arrow","x":205,"y":20,"width":190,"height":10,"points":[[0,0],[190,10]],"boundElements":[{"id":"gt","type":"text"}],
                 "startBinding":{"elementId":"a","focus":0.6,"gap":5},"endBinding":{"elementId":"b","focus":0.4,"gap":5}},
                {"id":"gt","type":"text","containerId":"go","x":280,"y":12,"width":41.5,"height":25,"text":"다음","originalText":"다음",
                 "fontSize":20,"fontFamily":5,"lineHeight":1.25,"textAlign":"right","verticalAlign":"middle"}]}""".getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aColourLeavesTheLabelAndTheArrowsAsAPersonSetThem() throws Exception {
        Map<String, JsonNode> before = elements(arranged());
        Map<String, JsonNode> now = elements(apply(arranged(), List.of(Map.of("id", "a", "x", 0, "width", 200, "color", "#e03131"),
                Map.of("id", "go", "color", "#e03131"))).bytes());

        assertThat(now.get("a").path("strokeColor").asText()).isEqualTo("#e03131");
        assertThat(now.get("a").path("height")).isEqualTo(before.get("a").path("height"));
        assertThat(now.get("t")).isEqualTo(before.get("t"));
        assertThat(now.get("gt")).isEqualTo(before.get("gt"));
        assertThat(now.get("go").path("points")).isEqualTo(before.get("go").path("points"));
    }

    @Test
    void aMoveShiftsTheLabel_andLayingItOutAgainKeepsItsAlignment() throws Exception {
        Map<String, JsonNode> moved = elements(apply(arranged(), List.of(Map.of("id", "a", "x", 10, "y", 30))).bytes());
        assertThat(moved.get("t").path("x").asDouble()).isEqualTo(15);
        assertThat(moved.get("t").path("y").asDouble()).isEqualTo(35);
        assertThat(moved.get("t").path("text").asText()).isEqualTo("주문\n접수");
        assertThat(moved.get("gt").path("textAlign").asText()).isEqualTo("right");
        assertThat(moved.get("gt").path("width").asDouble()).isEqualTo(41.5);

        for (Map<String, Object> again : List.<Map<String, Object>>of(Map.of("id", "a", "text", "주문 확인"), Map.of("id", "a", "fontSize", 16),
                Map.of("id", "a", "width", 300))) {
            JsonNode label = elements(apply(arranged(), List.of(again)).bytes()).get("t");
            assertThat(label.path("textAlign").asText()).as("%s", again).isEqualTo("left");
            assertThat(label.path("verticalAlign").asText()).as("%s", again).isEqualTo("top");
            assertThat(label.path("x").asDouble()).as("%s", again).isEqualTo(5);
            assertThat(label.path("y").asDouble()).as("%s", again).isEqualTo(5);
        }
    }

    /** 틀 안의 a·b 와 틀 밖의 c. 틀이 적힌 것은 a·b·out 과 b 의 이름표뿐이다. */
    private static byte[] framed() {
        return """
                {"type":"excalidraw","elements":[
                {"id":"f","type":"frame","x":0,"y":0,"width":500,"height":200},
                {"id":"a","type":"rectangle","frameId":"f","x":20,"y":50,"width":100,"height":100,
                 "boundElements":[{"id":"at","type":"text"},{"id":"ab","type":"arrow"},{"id":"in","type":"arrow"}]},
                {"id":"at","type":"text","containerId":"a","frameId":null,"x":50,"y":90,"width":40,"height":25,"text":"주문"},
                {"id":"b","type":"rectangle","frameId":"f","x":320,"y":50,"width":100,"height":100,
                 "boundElements":[{"id":"bt","type":"text"},{"id":"ab","type":"arrow"},{"id":"out","type":"arrow"}]},
                {"id":"bt","type":"text","containerId":"b","frameId":"f","x":350,"y":90,"width":40,"height":25,"text":"배송"},
                {"id":"c","type":"rectangle","x":800,"y":50,"width":100,"height":100,"boundElements":[{"id":"out","type":"arrow"},{"id":"in","type":"arrow"}]},
                {"id":"ab","type":"arrow","frameId":null,"x":125,"y":70,"width":190,"height":40,"points":[[0,0],[90,40],[190,10]],
                 "boundElements":[{"id":"abt","type":"text"}],"startBinding":{"elementId":"a"},"endBinding":{"elementId":"b"}},
                {"id":"abt","type":"text","containerId":"ab","frameId":null,"x":195,"y":98,"width":40,"height":25,"text":"다음"},
                {"id":"out","type":"arrow","frameId":"f","x":425,"y":100,"width":370,"height":0,"points":[[0,0],[370,0]],
                 "startBinding":{"elementId":"b"},"endBinding":{"elementId":"c"}},
                {"id":"in","type":"arrow","frameId":null,"x":795,"y":100,"width":670,"height":0,"points":[[0,0],[-670,0]],
                 "startBinding":{"elementId":"c"},"endBinding":{"elementId":"a"}}]}""".getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void movingAFrameTakesTheLabelsInIt_andKeepsArrowsOnBothTheirEnds() throws Exception {
        Map<String, JsonNode> before = elements(framed());
        Map<String, JsonNode> now = elements(apply(framed(), List.of(Map.of("id", "f", "x", 100, "y", 400))).bytes());

        for (String id : List.of("a", "at", "b", "bt", "ab", "abt")) {
            assertThat(now.get(id).path("x").asDouble()).as(id).isEqualTo(before.get(id).path("x").asDouble() + 100);
            assertThat(now.get(id).path("y").asDouble()).as(id).isEqualTo(before.get(id).path("y").asDouble() + 400);
        }
        assertThat(now.get("ab").path("points")).isEqualTo(before.get("ab").path("points"));
        assertThat(now.get("c")).isEqualTo(before.get("c"));
        // 틀 밖의 도형과 이은 화살표는 두 도형의 테두리 곁(비스듬한 길로 5)에 다시 그어진다 — 어느 쪽 틀에 적혀 있든.
        assertThat(gaps(now, "out", "b", "c")).allMatch(gap -> gap > 0 && gap <= 5);
        assertThat(gaps(now, "in", "c", "a")).allMatch(gap -> gap > 0 && gap <= 5);
    }

    /** 화살표의 두 끝이 저마다 이은 상자의 테두리에서 떨어진 거리(반올림). */
    private static List<Integer> gaps(Map<String, JsonNode> board, String arrow, String from, String to) {
        JsonNode line = board.get(arrow);
        JsonNode last = line.path("points").path(line.path("points").size() - 1);
        double x = line.path("x").asDouble();
        double y = line.path("y").asDouble();
        return List.of(gap(board.get(from), x, y), gap(board.get(to), x + last.path(0).asDouble(), y + last.path(1).asDouble()));
    }

    private static int gap(JsonNode box, double x, double y) {
        double dx = Math.max(0, Math.max(box.path("x").asDouble() - x, x - box.path("x").asDouble() - box.path("width").asDouble()));
        double dy = Math.max(0, Math.max(box.path("y").asDouble() - y, y - box.path("y").asDouble() - box.path("height").asDouble()));
        return (int) Math.round(Math.hypot(dx, dy));
    }

    @Test
    void removingAShapeTakesItsLabelAndFreesItsArrows() throws Exception {
        Result left = apply(drawn(), List.of(Map.of("id", "web", "remove", true), Map.of("id", "api", "text", "")));

        assertThat(left.removed()).containsExactly("web");
        assertThat(label(left.bytes(), "web")).isNull();
        assertThat(label(left.bytes(), "api")).isNull();
        assertThat(elements(left.bytes()).get("calls").path("startBinding").isNull()).isTrue();
        assertThat(elements(left.bytes()).get("calls").path("endBinding").path("elementId").asText()).isEqualTo("api");
    }

    @Test
    void aLongLabelIsWrappedAndItsShapeGrows() throws Exception {
        byte[] board = apply(null, List.of(Map.of("type", "rectangle", "id", "a", "x", 0, "y", 0, "width", 100, "height", 40,
                "text", "주문을 받아 재고를 확인하고 배송을 맡긴다"))).bytes();

        JsonNode label = label(board, "a");
        assertThat(label.path("text").asText()).contains("\n");
        assertThat(label.path("originalText").asText()).isEqualTo("주문을 받아 재고를 확인하고 배송을 맡긴다");
        assertThat(label.path("width").asDouble()).isLessThanOrEqualTo(90);
        assertThat(elements(board).get("a").path("height").asDouble()).isGreaterThan(label.path("height").asDouble());
    }

    @Test
    void whatTheToolDoesNotKnowStays() throws Exception {
        String theirs = "{\"type\":\"excalidraw\",\"source\":\"made up\",\"ours\":1,\"files\":{\"f\":{\"id\":\"f\"}},\"elements\":["
                + "{\"id\":\"pic\",\"type\":\"image\",\"fileId\":\"f\",\"x\":1,\"y\":2,\"customData\":{\"k\":1}},{\"id\":\"b\",\"type\":\"diamond\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}]}";
        JsonNode now = JsonMappers.DEFAULT.readTree(apply(theirs.getBytes(), List.of(Map.of("id", "b", "x", 5))).bytes());

        assertThat(now.path("ours").asInt()).isEqualTo(1);
        assertThat(now.path("files").has("f")).isTrue();
        assertThat(now.path("elements").get(0)).isEqualTo(JsonMappers.DEFAULT.readTree(theirs).path("elements").get(0));
    }

    @Test
    void whatCannotBeDoneIsRefusedWhole() {
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("id", "nobody", "x", 1), Map.of("id", "nobody", "remove", true),
                Map.of("type", "rectangle"), Map.of("type", "arrow", "from", "web"), Map.of("type", "arrow", "from", "web", "to", "nobody"),
                Map.of("id", "web", "type", "ellipse"), Map.of("id", "web", "color", "red"), Map.of("type", "hexagon", "x", 0, "y", 0))) {
            assertThatThrownBy(() -> apply(drawn(), List.of(wrong))).as("%s", wrong).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("shapes[0]");
        }
        assertThatThrownBy(() -> apply("[]".getBytes(), List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
