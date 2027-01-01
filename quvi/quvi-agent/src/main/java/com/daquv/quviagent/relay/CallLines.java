package com.daquv.quviagent.relay;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.support.JsonMappers;

/**
 * quring 이 스스로 묻는 카드의 글 — 어느 서버의 무엇을 어떤 인자로 부르는지. 인자를 지은 쪽(앱·물은 에이전트)의 설명은 싣지 않는다.
 *
 * <p>불변식: 하나도 줄이거나 빼지 않는다 — 누른 것이 그대로 그 사람의 권한으로 나간다. 긴 것을 접는 일은 화면이 하고, 펼치면 다 보인다.
 */
public final class CallLines {

    private CallLines() {
    }

    /** @return 첫 줄은 도구와 서버, 그 뒤로 인자마다 하나. 한 인자의 다음 줄은 들여 써, 다른 인자인 척하지 못한다 */
    public static List<String> of(String server, String tool, Map<String, Object> arguments) {
        List<String> lines = new ArrayList<>();
        lines.add(tool + " (" + server + ")");
        lines.addAll(arguments(arguments));
        return lines;
    }

    /** {@link #of} 의 인자 줄만. */
    public static List<String> arguments(Map<String, Object> arguments) {
        List<String> lines = new ArrayList<>();
        arguments.forEach((name, value) -> lines.add(visible(name) + ": " + visible(value instanceof String text ? text
                : JsonMappers.DEFAULT.valueToTree(value).toString())));
        return lines;
    }

    /** 인자로 나가는 파일마다 이름·크기·sha256 한 줄 — 서버의 입력 schema 가 파일의 내용이라고 밝힌 칸만. */
    public static List<String> files(Map<String, Object> schema, Map<String, Object> arguments) {
        return FileArguments.written(schema, arguments).stream().map(FileArguments.Sent::line).toList();
    }

    // 보이지 않거나 앞뒤를 뒤집는 글자는 부호로 적는다.
    static String visible(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(c -> {
            boolean hidden = switch (Character.getType(c)) {
                case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                        Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> true;
                default -> false;
            };
            if (c == '\n') {
                out.append("\n    ");
            } else if (hidden && c != '\t') {
                out.append("\\u{%04X}".formatted(c));
            } else {
                out.appendCodePoint(c);
            }
        });
        return out.toString();
    }
}
