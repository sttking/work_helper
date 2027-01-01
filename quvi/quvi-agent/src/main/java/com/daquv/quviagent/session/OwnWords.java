package com.daquv.quviagent.session;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.words.Words;

/** 사람의 말로 저장된 글에서 사람이 한 말만 고른다 — 답 앞에 적힌 에이전트의 질문과, 보이스로 한 부탁에 함께 간 보이스·앱의 글을 뺀다. */
final class OwnWords {

    private static final String ITEM = "\n- ";

    private OwnWords() {
    }

    /** 사람에게 보이는 글 가운데 사람이 한 말. @param answered 그 대화에서 답한, 턴이 기다리지 않은 질문들 — 글이 답일 수 있을 때만 읽는다 */
    static List<String> shown(Entry.UserMessage said, Supplier<List<Entry.Question>> answered) {
        // 질문을 앞에 적은 답에는 반드시 있다.
        if (!said.text().contains(": ")) {
            return List.of(said.text());
        }
        return answered.get().stream()
                .filter(q -> SubSessionMessages.answers(q, said.text()))
                .findFirst().map(OwnWords::answers).orElse(List.of(said.text()));
    }

    /** {@link #shown} 에, 보이스로 한 부탁이면 보이스에 한 말 그대로를 더한 것. */
    static List<String> all(Entry.UserMessage said, Supplier<List<Entry.Question>> answered) {
        return Stream.concat(shown(said, answered).stream(), toVoice(said.spoken()).stream()).toList();
    }

    private static List<String> answers(Entry.Question question) {
        List<UserQuestion> asked = question.questions();
        if (asked.size() < 2) {
            return List.of(question.answer());
        }
        // 화면이 답을 나눠 보내지 않았으면 질문의 글 대신 머리글이 적혀 있다.
        return Stream.<Function<UserQuestion, String>>of(UserQuestion::question, UserQuestion::header)
                .map(name -> split(question.answer(), asked.stream().map(name).toList())).filter(Objects::nonNull)
                .findFirst().orElse(List.of(question.answer()));
    }

    private static List<String> split(String answer, List<String> names) {
        List<String> parts = new ArrayList<>();
        int from = 0;
        for (int i = 0; i < names.size(); i++) {
            String head = (i == 0 ? "" : "\n") + names.get(i) + ": ";
            int at = i == 0 && !answer.startsWith(head) ? -1 : answer.indexOf(head, from);
            if (at < 0) {
                return null;
            }
            if (i > 0) {
                parts.add(answer.substring(from, at));
            }
            from = at + head.length();
        }
        parts.add(answer.substring(from));
        return parts;
    }

    // 글의 모양은 quring-web 의 voice/page.ts(briefFor)와 voice/minutes.ts 가 짓는다.
    private static List<String> toVoice(String spoken) {
        if (spoken == null) {
            return List.of();
        }
        List<String> heads = Stream.of(Words.every("sub.voice.said"), Words.every("sub.meeting.said"))
                .flatMap(List::stream).toList();
        return Arrays.stream(spoken.split("\n\n"))
                .filter(part -> heads.stream().anyMatch(h -> part.startsWith(h + ":" + ITEM) || part.startsWith(h + ITEM)))
                .findFirst().stream()
                .flatMap(part -> Arrays.stream(part.split(ITEM)).skip(1)).map(OwnWords::withoutVoice)
                // 괄호로만 된 줄은 앱이 적은 것이다 — 앞의 말이 여기 없다거나 남기지 않았다는 말.
                .filter(line -> !line.isEmpty() && !(line.startsWith("(") && line.endsWith(")"))).toList();
    }

    private static String withoutVoice(String line) {
        int end = Stream.of(Words.every("sub.voice.did"), Words.every("sub.voice.reply")).flatMap(List::stream)
                .mapToInt(own -> line.indexOf(" (" + own)).filter(at -> at >= 0).min().orElse(line.length());
        return line.substring(0, end).strip();
    }
}
