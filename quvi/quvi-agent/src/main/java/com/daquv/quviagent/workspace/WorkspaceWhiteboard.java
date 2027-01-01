package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 화이트보드(.excalidraw)를 도형 단위로 고치고 읽는다 — 모델은 부를 이름과 바꿀 칸만 말하고, 파일이 요구하는 나머지 칸(이음, 이름표의 자리,
 * 판 번호)은 여기서 채운다.
 *
 * <p>불변식: 말하지 않은 도형과 칸은 그대로 남는다. 도형을 옮기거나 지우면 그 이름표와 이어진 화살표가 따라간다.
 */
public final class WorkspaceWhiteboard {

    /**
     * 도형 하나에 할 일. 있는 {@code id} 면 말한 칸만 바꾸고, 없는 {@code id} 거나 {@code id} 가 없으면 새로 그린다.
     *
     * @param text   도형 안(화살표면 그 위)의 글, {@code text} 도형이면 그 글. 빈 글이면 이름표를 지운다
     * @param from   화살표가 떠나는 도형의 id
     * @param to     화살표가 닿는 도형의 id
     * @param points 선이 지나는 자리 — 화이트보드의 좌표
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Shape(String id, String type, Double x, Double y, Double width, Double height, String text, String from, String to,
                        List<List<Double>> points, String color, String fill, Double fontSize, Boolean dashed, Boolean remove) {}

    /** @param added 새로 그린 도형의 id — 부른 차례대로 */
    public record Result(byte[] bytes, List<String> added, List<String> changed, List<String> removed) {}

    /** 있는 도형을 읽은 모양. */
    public record Read(List<Map<String, Object>> shapes, int omitted) {}

    private static final Set<String> BOXES = Set.of("rectangle", "ellipse", "diamond", "frame");
    private static final Set<String> LINES = Set.of("arrow", "line");
    private static final Pattern COLOR = Pattern.compile("transparent|#[0-9a-fA-F]{6}");
    private static final double GAP = 5;
    private static final double LINE_HEIGHT = 1.25;
    private static final double PADDING = 5;
    private static final double FONT_SIZE = 20;
    private static final int HAND_DRAWN = 5;

    private final ObjectNode top;
    private final ArrayNode elements;

    private WorkspaceWhiteboard(ObjectNode top, ArrayNode elements) {
        this.top = top;
        this.elements = elements;
    }

    /** @throws IllegalArgumentException 화이트보드가 아니다 */
    private static WorkspaceWhiteboard of(byte[] standing) {
        if (standing == null) {
            ObjectNode top = JsonMappers.DEFAULT.createObjectNode().put("type", "excalidraw").put("version", 2);
            ArrayNode elements = top.putArray("elements");
            top.putObject("appState").put("viewBackgroundColor", "#ffffff");
            top.putObject("files");
            return new WorkspaceWhiteboard(top, elements);
        }
        try {
            if (JsonMappers.DEFAULT.readTree(standing) instanceof ObjectNode top && top.get("elements") instanceof ArrayNode elements) {
                return new WorkspaceWhiteboard(top, elements);
            }
        } catch (IOException e) {
            // 아래에서 한 말로 거절한다.
        }
        throw new IllegalArgumentException("The file is not an Excalidraw whiteboard (JSON with an elements list).");
    }

    /**
     * @param standing 지금 서 있는 파일. 새 화이트보드면 null
     * @throws IllegalArgumentException 말한 것 가운데 하나라도 할 수 없다 — 아무것도 바꾸지 않는다
     */
    public static Result apply(byte[] standing, List<Shape> shapes) {
        WorkspaceWhiteboard board = of(standing);
        List<String> added = new ArrayList<>();
        Set<String> changed = new LinkedHashSet<>();
        List<String> removed = new ArrayList<>();
        // 화살표는 뒤에 말한 도형에도 이을 수 있다 — 도형을 다 둔 뒤에 긋는다.
        List<Runnable> lines = new ArrayList<>();
        for (int i = 0; i < shapes.size(); i++) {
            Shape s = shapes.get(i);
            String at = "shapes[" + i + "]";
            check(s, at);
            ObjectNode standingShape = s.id() == null ? null : board.find(s.id());
            if (Boolean.TRUE.equals(s.remove())) {
                if (standingShape == null) {
                    throw new IllegalArgumentException(at + ": there is no shape '" + s.id() + "' to remove.");
                }
                board.remove(standingShape);
                removed.add(s.id());
                continue;
            }
            if (standingShape == null) {
                String id = s.id() == null || s.id().isBlank() ? newId() : s.id();
                ObjectNode made = board.create(s, id, at);
                added.add(id);
                if (LINES.contains(s.type())) {
                    lines.add(() -> board.line(made, s, at));
                }
            } else {
                changed.add(s.id());
                if (LINES.contains(standingShape.path("type").asText())) {
                    lines.add(() -> board.changeLine(standingShape, s, at));
                } else {
                    board.change(standingShape, s, at);
                }
            }
        }
        lines.forEach(Runnable::run);
        try {
            return new Result(JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsBytes(board.top), added, List.copyOf(changed), removed);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a whiteboard that was read cannot be written", e);
        }
    }

    /**
     * 도형마다 이름·종류·글·자리·색과 이은 것. 이름표는 제 도형의 {@code text} 로 읽힌다.
     *
     * @throws IllegalArgumentException 화이트보드가 아니다
     */
    public static Read read(byte[] standing, int most, int textMax) {
        WorkspaceWhiteboard board = of(standing);
        List<Map<String, Object>> out = new ArrayList<>();
        int omitted = 0;
        for (JsonNode e : board.elements) {
            if (e.path("isDeleted").asBoolean() || e.path("containerId").isTextual() && board.find(e.path("containerId").asText()) != null) {
                continue;
            }
            if (out.size() >= most) {
                omitted++;
                continue;
            }
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("id", e.path("id").asText());
            one.put("type", e.path("type").asText());
            JsonNode words = "text".equals(e.path("type").asText()) ? e : board.label((ObjectNode) e);
            String text = words == null ? e.path("name").asText("") : words.path("originalText").asText(words.path("text").asText(""));
            if (!text.isBlank()) {
                one.put("text", text.length() <= textMax ? text : text.substring(0, textMax - 1) + "…");
            }
            one.put("box", List.of(Math.round(e.path("x").asDouble()), Math.round(e.path("y").asDouble()),
                    Math.round(e.path("width").asDouble()), Math.round(e.path("height").asDouble())));
            one.put("color", e.path("strokeColor").asText(""));
            if (!Set.of("", "transparent").contains(e.path("backgroundColor").asText(""))) {
                one.put("fill", e.path("backgroundColor").asText());
            }
            if (e.path("startBinding").hasNonNull("elementId")) {
                one.put("from", e.path("startBinding").path("elementId").asText());
            }
            if (e.path("endBinding").hasNonNull("elementId")) {
                one.put("to", e.path("endBinding").path("elementId").asText());
            }
            if (e.path("groupIds").size() > 0) {
                one.put("group", e.path("groupIds").get(e.path("groupIds").size() - 1).asText());
            }
            out.add(one);
        }
        return new Read(out, omitted);
    }

    private static void check(Shape s, String at) {
        for (String color : new String[] {s.color(), s.fill()}) {
            if (color != null && !COLOR.matcher(color).matches()) {
                throw new IllegalArgumentException(at + ": '" + color + "' is not a colour — give #rrggbb or transparent.");
            }
        }
        for (Double n : new Double[] {s.x(), s.y(), s.width(), s.height(), s.fontSize()}) {
            if (n != null && !Double.isFinite(n)) {
                throw new IllegalArgumentException(at + ": a number is not finite.");
            }
        }
        if (s.width() != null && s.width() <= 0 || s.height() != null && s.height() <= 0 || s.fontSize() != null && s.fontSize() <= 0) {
            throw new IllegalArgumentException(at + ": width, height and fontSize are above 0.");
        }
        if (s.points() != null && (s.points().size() < 2 || s.points().stream().anyMatch(p -> p == null || p.size() != 2 || p.contains(null)))) {
            throw new IllegalArgumentException(at + ": points is two or more [x, y].");
        }
    }

    // ===== 새로 그리기 =====

    private ObjectNode create(Shape s, String id, String at) {
        String type = s.type();
        if (type == null) {
            throw new IllegalArgumentException(at + ": " + (s.id() == null ? "a new shape needs type."
                    : "there is no shape '" + s.id() + "' — take the id from LookAtCanvas, or give type to draw a new one."));
        }
        if (!BOXES.contains(type) && !LINES.contains(type) && !"text".equals(type)) {
            throw new IllegalArgumentException(at + ": '" + type + "' cannot be drawn — rectangle, ellipse, diamond, text, arrow, line or frame.");
        }
        ObjectNode e = bare(id, type);
        paint(e, s);
        if (LINES.contains(type)) {
            elements.add(e);
            return e;
        }
        if (s.x() == null || s.y() == null) {
            throw new IllegalArgumentException(at + ": a new " + type + " needs x and y, its top-left corner.");
        }
        e.put("x", s.x()).put("y", s.y());
        if ("text".equals(type)) {
            if (s.text() == null || s.text().isBlank()) {
                throw new IllegalArgumentException(at + ": a text needs text.");
            }
            words(e, s.text(), size(s), s.width() == null ? 0 : s.width(), "left");
            e.put("autoResize", s.width() == null).putNull("containerId");
            elements.add(e);
            return e;
        }
        double width = s.width() != null ? s.width() : 180;
        e.put("width", width).put("height", s.height() != null ? s.height() : 80);
        elements.add(e);
        if ("frame".equals(type)) {
            e.put("name", s.text());
        } else if (s.text() != null) {
            write(e, s.text(), s.fontSize());
        }
        return e;
    }

    private static ObjectNode bare(String id, String type) {
        ObjectNode e = JsonMappers.DEFAULT.createObjectNode();
        e.put("id", id).put("type", type).put("x", 0).put("y", 0).put("width", 0).put("height", 0).put("angle", 0)
                .put("strokeColor", "#1e1e1e").put("backgroundColor", "transparent").put("fillStyle", "solid").put("strokeWidth", 2)
                .put("strokeStyle", "solid").put("roughness", 1).put("opacity", 100);
        e.putArray("groupIds");
        e.putNull("frameId");
        if ("rectangle".equals(type)) {
            e.putObject("roundness").put("type", 3);
        } else {
            e.putNull("roundness");
        }
        e.put("seed", random()).put("version", 1).put("versionNonce", random()).put("isDeleted", false);
        e.putArray("boundElements");
        return e.put("updated", System.currentTimeMillis()).putNull("link").put("locked", false);
    }

    // ===== 고치기 =====

    private void change(ObjectNode e, Shape s, String at) {
        String type = e.path("type").asText();
        if (s.type() != null && !s.type().equals(type)) {
            throw new IllegalArgumentException(at + ": '" + s.id() + "' is a " + type + " — remove it and draw a new " + s.type() + ".");
        }
        double[] before = box(e);
        paint(e, s);
        if ("text".equals(type)) {
            if (s.text() != null || s.fontSize() != null || s.width() != null) {
                String text = s.text() != null ? s.text() : e.path("originalText").asText(e.path("text").asText());
                if (text.isBlank()) {
                    throw new IllegalArgumentException(at + ": a text needs text — to take it away give remove.");
                }
                boolean fixed = s.width() != null || !e.path("autoResize").asBoolean(true);
                words(e, text, s.fontSize() != null ? s.fontSize() : e.path("fontSize").asDouble(FONT_SIZE),
                        s.width() != null ? s.width() : fixed ? e.path("width").asDouble() : 0, e.path("textAlign").asText("left"));
                e.put("autoResize", !fixed);
            }
            place(e, s);
            touch(e);
            if (!Arrays.equals(before, box(e))) {
                follow(e);
            }
            return;
        }
        double dx = s.x() == null ? 0 : s.x() - e.path("x").asDouble();
        double dy = s.y() == null ? 0 : s.y() - e.path("y").asDouble();
        place(e, s);
        if (s.width() != null) {
            e.put("width", s.width());
        }
        if (s.height() != null) {
            e.put("height", s.height());
        }
        if ("frame".equals(type)) {
            if (s.text() != null) {
                e.put("name", s.text());
            }
            if (dx != 0 || dy != 0) {
                carry(e, dx, dy);
            }
        } else {
            double[] now = box(e);
            relabel(e, s, now[2] != before[2] || now[3] != before[3], dx, dy);
        }
        touch(e);
        // 자리가 그대로면 이은 선도 그대로다 — 사람이 둔 끝점을 다시 재지 않는다.
        if (!Arrays.equals(before, box(e))) {
            follow(e);
        }
    }

    /** 옮긴 틀 안에 든 것을 이름표와 함께 옮기고, 이은 선을 두 끝에 맞춘다. */
    private void carry(ObjectNode frame, double dx, double dy) {
        String id = frame.path("id").asText();
        Set<String> moved = new HashSet<>(Set.of(id));
        for (JsonNode one : elements) {
            if (id.equals(one.path("frameId").asText())) {
                moved.add(one.path("id").asText());
            }
        }
        // 두 끝이 다 가는 선은 틀 밖에 적혀 있어도 통째로 간다 — 사람이 둔 끝점과 꺾인 자리가 그대로다.
        for (JsonNode one : elements) {
            List<String> ends = ends(one);
            if (ends.size() == 2 && moved.containsAll(ends)) {
                moved.add(one.path("id").asText());
            }
        }
        // 이름표에는 틀이 적혀 있을 수도, 없을 수도 있다 — id 로 모아 한 번만 옮긴다.
        for (JsonNode one : elements) {
            ObjectNode label = moved.contains(one.path("id").asText()) ? label((ObjectNode) one) : null;
            if (label != null) {
                moved.add(label.path("id").asText());
            }
        }
        for (JsonNode one : elements) {
            if (one != frame && moved.contains(one.path("id").asText())) {
                shift((ObjectNode) one, dx, dy);
            }
        }
        for (JsonNode one : elements) {
            boolean went = moved.contains(one.path("id").asText());
            if (ends(one).stream().anyMatch(end -> moved.contains(end) != went)) {
                redraw((ObjectNode) one);
            }
        }
    }

    private static double[] box(ObjectNode e) {
        return new double[] {e.path("x").asDouble(), e.path("y").asDouble(), e.path("width").asDouble(), e.path("height").asDouble()};
    }

    private static void place(ObjectNode e, Shape s) {
        if (s.x() != null) {
            e.put("x", s.x());
        }
        if (s.y() != null) {
            e.put("y", s.y());
        }
    }

    private static void shift(ObjectNode e, double dx, double dy) {
        e.put("x", e.path("x").asDouble() + dx).put("y", e.path("y").asDouble() + dy);
        touch(e);
    }

    private static void paint(ObjectNode e, Shape s) {
        if (s.color() != null) {
            e.put("strokeColor", s.color());
        }
        if (s.fill() != null) {
            e.put("backgroundColor", s.fill());
        }
        if (s.dashed() != null) {
            e.put("strokeStyle", s.dashed() ? "dashed" : "solid");
        }
    }

    private void remove(ObjectNode e) {
        String id = e.path("id").asText();
        Set<String> gone = new HashSet<>(Set.of(id));
        ObjectNode label = label(e);
        if (label != null) {
            gone.add(label.path("id").asText());
        }
        for (int i = elements.size() - 1; i >= 0; i--) {
            JsonNode one = elements.get(i);
            if (gone.contains(one.path("id").asText())) {
                elements.remove(i);
                continue;
            }
            ObjectNode left = (ObjectNode) one;
            for (String end : List.of("startBinding", "endBinding")) {
                if (gone.contains(left.path(end).path("elementId").asText())) {
                    left.putNull(end);
                    touch(left);
                }
            }
            if (gone.contains(left.path("frameId").asText())) {
                left.putNull("frameId");
                touch(left);
            }
            gone.forEach(g -> unbind(left, g));
        }
    }

    // ===== 이름표 =====

    private ObjectNode label(ObjectNode of) {
        for (JsonNode bound : of.path("boundElements")) {
            if ("text".equals(bound.path("type").asText())) {
                ObjectNode text = find(bound.path("id").asText());
                if (text != null) {
                    return text;
                }
            }
        }
        return null;
    }

    /** 글·글자 크기·도형의 크기가 바뀔 때만 이름표를 다시 놓는다. 아니면 도형이 간 만큼만 옮긴다. */
    private void relabel(ObjectNode in, Shape s, boolean resized, double dx, double dy) {
        ObjectNode label = label(in);
        if (s.text() != null) {
            write(in, s.text(), s.fontSize());
        } else if (label != null && (s.fontSize() != null || resized)) {
            write(in, label.path("originalText").asText(label.path("text").asText()), s.fontSize());
        } else if (label != null && (dx != 0 || dy != 0)) {
            shift(label, dx, dy);
        }
    }

    /** 도형 안에, 화살표면 그 가운데에 글을 둔다. 있던 이름표는 제 정렬을 지킨다. 글이 넘치면 도형을 아래로 늘린다. */
    private void write(ObjectNode in, String text, Double fontSize) {
        ObjectNode label = label(in);
        if (text.isBlank()) {
            if (label != null) {
                remove(label);
            }
            return;
        }
        boolean line = LINES.contains(in.path("type").asText());
        if (label == null) {
            label = bare(newId(), "text");
            label.put("containerId", in.path("id").asText()).put("autoResize", true).put("verticalAlign", "middle");
            elements.insert(indexOf(in) + 1, label);
            bind(in, label.path("id").asText(), "text");
        }
        // 마름모와 타원은 글이 들어갈 자리가 상자의 안쪽뿐이다.
        double share = switch (in.path("type").asText()) {
            case "diamond" -> 0.5;
            case "ellipse" -> Math.sqrt(0.5);
            default -> 1;
        };
        double room = line ? Math.max(120, in.path("width").asDouble() * 0.7) : in.path("width").asDouble() * share - 2 * PADDING;
        words(label, text, fontSize != null ? fontSize : label.path("fontSize").asDouble(FONT_SIZE), Math.max(room, FONT_SIZE),
                label.path("textAlign").asText("center"));
        // 놓일 자리는 도형의 폭이 정하므로, 폭은 글의 것으로 되돌린다.
        label.put("width", widest(label));
        double width = label.path("width").asDouble();
        double height = label.path("height").asDouble();
        if (line) {
            double[] middle = middleOf(in);
            label.put("x", middle[0] - width / 2).put("y", middle[1] - height / 2);
        } else {
            double needed = (height + 2 * PADDING) / share;
            if (needed > in.path("height").asDouble()) {
                in.put("height", needed);
            }
            label.put("x", aligned(label.path("textAlign").asText(), in.path("x").asDouble(), in.path("width").asDouble(), share, width))
                    .put("y", aligned(label.path("verticalAlign").asText(), in.path("y").asDouble(), in.path("height").asDouble(), share, height));
        }
        touch(label);
        touch(in);
    }

    /** 한 축에서 글이 시작하는 자리. {@code share} 는 도형에서 글이 들어갈 수 있는 안쪽의 비율이다. */
    private static double aligned(String align, double start, double size, double share, double taken) {
        double inset = size * (1 - share) / 2 + PADDING;
        return switch (align) {
            case "left", "top" -> start + inset;
            case "right", "bottom" -> start + size - inset - taken;
            default -> start + (size - taken) / 2;
        };
    }

    /** @param room 이 폭에서 줄을 나눈다. 0 이면 나누지 않는다 */
    private static void words(ObjectNode e, String text, double fontSize, double room, String align) {
        List<String> lines = new ArrayList<>();
        for (String line : text.strip().split("\\R", -1)) {
            wrap(line, fontSize, room, lines);
        }
        double width = lines.stream().mapToDouble(l -> widthOf(l, fontSize)).max().orElse(0);
        e.put("text", String.join("\n", lines)).put("originalText", text.strip()).put("fontSize", fontSize)
                .put("fontFamily", e.path("fontFamily").asInt(HAND_DRAWN)).put("textAlign", align)
                .put("verticalAlign", e.path("verticalAlign").asText("top")).put("lineHeight", e.path("lineHeight").asDouble(LINE_HEIGHT))
                .put("width", room > 0 ? room : width).put("height", lines.size() * fontSize * e.path("lineHeight").asDouble(LINE_HEIGHT));
    }

    private static double widest(ObjectNode label) {
        double fontSize = label.path("fontSize").asDouble();
        return label.path("text").asText().lines().mapToDouble(l -> widthOf(l, fontSize)).max().orElse(0);
    }

    private static void wrap(String line, double fontSize, double room, List<String> out) {
        if (room <= 0 || widthOf(line, fontSize) <= room) {
            out.add(line);
            return;
        }
        StringBuilder now = new StringBuilder();
        for (String word : line.split("(?<= )")) {
            if (!now.isEmpty() && widthOf(now + word.stripTrailing(), fontSize) > room) {
                out.add(now.toString().stripTrailing());
                now.setLength(0);
            }
            for (int at = 0; at < word.length(); ) {
                int next = word.offsetByCodePoints(at, 1);
                String piece = word.substring(at, next);
                if (!now.isEmpty() && !piece.isBlank() && widthOf(now + piece, fontSize) > room) {
                    out.add(now.toString().stripTrailing());
                    now.setLength(0);
                }
                now.append(piece);
                at = next;
            }
        }
        out.add(now.toString().stripTrailing());
    }

    // 어림이다 — 글꼴은 화면에만 있다. 편집기가 그 글을 고칠 때 다시 잰다.
    private static double widthOf(String text, double fontSize) {
        return text.codePoints().mapToDouble(c -> c >= 0x1100 ? 1 : c == ' ' ? 0.35 : Character.isUpperCase(c) || c == 'm' || c == 'w' ? 0.7 : 0.55).sum()
                * fontSize;
    }

    // ===== 선 =====

    private void line(ObjectNode e, Shape s, String at) {
        boolean arrow = "arrow".equals(e.path("type").asText());
        e.putNull("lastCommittedPoint").putNull("startBinding").putNull("endBinding").putNull("startArrowhead");
        if (arrow) {
            e.put("endArrowhead", "arrow").put("elbowed", false);
        } else {
            e.putNull("endArrowhead");
        }
        if (s.points() == null && (s.from() == null || s.to() == null)) {
            throw new IllegalArgumentException(at + ": " + (arrow ? "an arrow needs from and to, or points." : "a line needs points, or from and to."));
        }
        attach(e, "startBinding", s.from(), at);
        attach(e, "endBinding", s.to(), at);
        run(e, s.points());
        if (s.text() != null) {
            write(e, s.text(), s.fontSize());
        }
    }

    private void changeLine(ObjectNode e, Shape s, String at) {
        String type = e.path("type").asText();
        if (s.type() != null && !s.type().equals(type)) {
            throw new IllegalArgumentException(at + ": '" + s.id() + "' is a " + type + " — remove it and draw a new " + s.type() + ".");
        }
        if (s.width() != null || s.height() != null) {
            throw new IllegalArgumentException(at + ": an arrow or line takes points, or from and to, not a width or height.");
        }
        double[] before = middleOf(e);
        paint(e, s);
        if (s.x() != null || s.y() != null) {
            shift(e, s.x() == null ? 0 : s.x() - e.path("x").asDouble(), s.y() == null ? 0 : s.y() - e.path("y").asDouble());
        }
        if (s.from() != null) {
            attach(e, "startBinding", s.from(), at);
        }
        if (s.to() != null) {
            attach(e, "endBinding", s.to(), at);
        }
        if (s.points() != null || s.from() != null || s.to() != null) {
            run(e, s.points());
        }
        double[] now = middleOf(e);
        relabel(e, s, false, now[0] - before[0], now[1] - before[1]);
        touch(e);
    }

    private void attach(ObjectNode line, String end, String to, String at) {
        String was = line.path(end).path("elementId").asText(null);
        line.putNull(end);
        if (was != null) {
            String other = "startBinding".equals(end) ? "endBinding" : "startBinding";
            ObjectNode left = find(was);
            if (left != null && !was.equals(line.path(other).path("elementId").asText(null))) {
                unbind(left, line.path("id").asText());
            }
        }
        if (to == null || to.isBlank()) {
            return;
        }
        ObjectNode shape = find(to);
        if (shape == null || LINES.contains(shape.path("type").asText())) {
            throw new IllegalArgumentException(at + ": there is no shape '" + to + "' to join.");
        }
        line.putObject(end).put("elementId", to).put("focus", 0).put("gap", GAP);
        bind(shape, line.path("id").asText(), "arrow");
    }

    /** 지날 자리를 적는다 — 이은 끝은 도형의 테두리에서 조금 떨어진 곳이다. 말한 자리가 없으면 있던 자리를 지난다. */
    private void run(ObjectNode line, List<List<Double>> given) {
        List<double[]> through = new ArrayList<>();
        if (given != null) {
            given.forEach(p -> through.add(new double[] {p.get(0), p.get(1)}));
        } else {
            for (JsonNode p : line.path("points")) {
                through.add(new double[] {line.path("x").asDouble() + p.path(0).asDouble(), line.path("y").asDouble() + p.path(1).asDouble()});
            }
        }
        ObjectNode from = find(line.path("startBinding").path("elementId").asText());
        ObjectNode to = find(line.path("endBinding").path("elementId").asText());
        if (through.size() < 2) {
            through.clear();
            through.add(centre(from));
            through.add(centre(to));
        }
        int last = through.size() - 1;
        double[] nextToStart = last > 1 || to == null ? through.get(1) : centre(to);
        double[] nextToEnd = last > 1 || from == null ? through.get(last - 1) : centre(from);
        if (from != null) {
            through.set(0, edge(from, nextToStart));
        }
        if (to != null) {
            through.set(last, edge(to, nextToEnd));
        }
        double[] start = through.get(0);
        ArrayNode points = line.putArray("points");
        double minX = 0;
        double maxX = 0;
        double minY = 0;
        double maxY = 0;
        for (double[] p : through) {
            double x = p[0] - start[0];
            double y = p[1] - start[1];
            points.addArray().add(x).add(y);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        line.put("x", start[0]).put("y", start[1]).put("width", maxX - minX).put("height", maxY - minY);
    }

    /** 이 도형에 이은 선들을 새 자리에 맞춘다. */
    private void follow(ObjectNode shape) {
        String id = shape.path("id").asText();
        for (JsonNode one : elements) {
            if (id.equals(one.path("startBinding").path("elementId").asText()) || id.equals(one.path("endBinding").path("elementId").asText())) {
                redraw((ObjectNode) one);
            }
        }
    }

    /** 선을 이은 도형들의 지금 자리에 맞추고, 그 이름표를 선의 가운데가 간 만큼 옮긴다. */
    private void redraw(ObjectNode line) {
        double[] before = middleOf(line);
        // 꺾인 화살표가 지나는 자리는 편집기만 안다 — 두 끝만 두면 열 때 다시 꺾는다.
        if (line.path("elbowed").asBoolean() && line.path("points") instanceof ArrayNode points && points.size() > 2) {
            line.putArray("points").add(points.get(0)).add(points.get(points.size() - 1));
            line.putNull("fixedSegments");
        }
        run(line, null);
        touch(line);
        ObjectNode label = label(line);
        if (label != null) {
            double[] now = middleOf(line);
            shift(label, now[0] - before[0], now[1] - before[1]);
        }
    }

    /** 선이 이은 도형의 id — 이은 끝마다 하나. */
    private List<String> ends(JsonNode line) {
        List<String> out = new ArrayList<>();
        for (String end : List.of("startBinding", "endBinding")) {
            String id = line.path(end).path("elementId").asText();
            if (find(id) != null) {
                out.add(id);
            }
        }
        return out;
    }

    /** 도형의 가운데에서 {@code toward} 로 나가는 길이 테두리를 지나 {@link #GAP} 만큼 간 자리. */
    private static double[] edge(ObjectNode shape, double[] toward) {
        double[] c = centre(shape);
        double dx = toward[0] - c[0];
        double dy = toward[1] - c[1];
        double far = Math.hypot(dx, dy);
        if (far == 0) {
            return c;
        }
        double halfWidth = Math.max(1, shape.path("width").asDouble() / 2);
        double halfHeight = Math.max(1, shape.path("height").asDouble() / 2);
        double x = Math.abs(dx) / halfWidth;
        double y = Math.abs(dy) / halfHeight;
        double part = 1 / switch (shape.path("type").asText()) {
            case "ellipse" -> Math.hypot(x, y);
            case "diamond" -> x + y;
            default -> Math.max(x, y);
        };
        double out = part + GAP / far;
        return new double[] {c[0] + dx * out, c[1] + dy * out};
    }

    private static double[] centre(ObjectNode e) {
        return new double[] {e.path("x").asDouble() + e.path("width").asDouble() / 2, e.path("y").asDouble() + e.path("height").asDouble() / 2};
    }

    private static double[] middleOf(ObjectNode line) {
        JsonNode points = line.path("points");
        int half = points.size() / 2;
        JsonNode a = points.path(points.size() % 2 == 1 ? half : half - 1);
        JsonNode b = points.path(half);
        return new double[] {line.path("x").asDouble() + (a.path(0).asDouble() + b.path(0).asDouble()) / 2,
                line.path("y").asDouble() + (a.path(1).asDouble() + b.path(1).asDouble()) / 2};
    }

    // ===== 도형들 =====

    private ObjectNode find(String id) {
        for (JsonNode e : elements) {
            if (e instanceof ObjectNode one && id.equals(one.path("id").asText()) && !one.path("isDeleted").asBoolean()) {
                return one;
            }
        }
        return null;
    }

    private int indexOf(ObjectNode e) {
        for (int i = 0; i < elements.size(); i++) {
            if (elements.get(i) == e) {
                return i;
            }
        }
        return elements.size() - 1;
    }

    private static void bind(ObjectNode to, String id, String type) {
        ArrayNode bound = to.get("boundElements") instanceof ArrayNode list ? list : to.putArray("boundElements");
        for (JsonNode b : bound) {
            if (id.equals(b.path("id").asText())) {
                return;
            }
        }
        bound.addObject().put("id", id).put("type", type);
        touch(to);
    }

    private static void unbind(ObjectNode from, String id) {
        if (from.get("boundElements") instanceof ArrayNode list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (id.equals(list.get(i).path("id").asText())) {
                    list.remove(i);
                    touch(from);
                }
            }
        }
    }

    private static void touch(ObjectNode e) {
        e.put("version", e.path("version").asInt(1) + 1).put("versionNonce", random()).put("updated", System.currentTimeMillis());
    }

    private static double size(Shape s) {
        return s.fontSize() != null ? s.fontSize() : FONT_SIZE;
    }

    private static int random() {
        return ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
    }

    private static String newId() {
        return Integer.toString(random(), 36);
    }
}
