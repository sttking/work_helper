package com.daquv.quviagent.relay;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.words.Words;

/** PC 파일을 읽은 대화가 도구로 무엇을 보내려는지 묻는 카드의 글 — 나가는 값은 카드의 인자 줄이 전부 싣는다. */
final class SentAfterPcFiles {

    private SentAfterPcFiles() {
    }

    static List<String> lines(Map<String, Object> arguments) {
        Set<String> files = new LinkedHashSet<>();
        arguments.values().forEach(value -> collect(value, files));
        List<String> out = new ArrayList<>();
        out.add(Words.say("card.call.afterPcFiles"));
        if (!files.isEmpty()) {
            out.add(Words.say("card.call.files", "files", CallLines.visible(String.join(", ", files))));
        }
        return out;
    }

    private static void collect(Object value, Set<String> files) {
        if (value instanceof Map<?, ?> m) {
            m.values().forEach(v -> collect(v, files));
        } else if (value instanceof Iterable<?> list) {
            list.forEach(v -> collect(v, files));
        } else if (value instanceof String text && text.startsWith(FileArguments.PREFIX)) {
            files.add(text.substring(FileArguments.PREFIX.length()));
        }
    }
}
