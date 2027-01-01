package com.daquv.quviagent.adapter;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * 말과 함께 보낸 첨부의 이름을 에이전트에게 가는 글의 끝에 싣고, 되돌아온 글에서 다시 가른다. 앞에 싣지 않는다 — "/" 로 시작하는 말은
 * 오케스트레이터의 명령이다.
 *
 * <p>무엇을 실었는지 기억하지 않고 글의 모양으로 가른다: 도는 턴이 말을 가져가기 전에 이 프로세스가 바뀌어도(배포) 첨부가 말과 함께 남는다.
 * 사람이 같은 모양을 쳤어도 이름은 첨부로 보이므로 숨는 글은 없다.
 */
public final class AttachedNote {

    private static final String HEAD = "[Files the person sent with this message, in the working directory: ";
    private static final Pattern AT_END = Pattern.compile("(?:\\n\\n|\\A\\s*)" + Pattern.quote(HEAD) + "(\\[\"[^\\n]*\"])]\\s*\\z");

    private AttachedNote() {
    }

    /** @param attachments 없으면 빈 목록 — 글을 그대로 돌려준다 */
    public static String with(String text, List<String> attachments) {
        if (attachments.isEmpty()) {
            return text;
        }
        try {
            return text + "\n\n" + HEAD + JsonMappers.DEFAULT.writeValueAsString(attachments) + "]";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 실은 것이 없으면 첨부가 빈 채로 글을 그대로 돌려준다. */
    public static Words read(String whole) {
        Matcher note = AT_END.matcher(whole);
        if (!note.find()) {
            return new Words(whole, List.of());
        }
        try {
            return new Words(whole.substring(0, note.start()),
                    JsonMappers.DEFAULT.readValue(note.group(1), new TypeReference<List<String>>() { }));
        } catch (JsonProcessingException e) {
            return new Words(whole, List.of());
        }
    }

    /** 사람이 보낸 말과 함께 보낸 작업 공간의 파일 이름. */
    public record Words(String text, List<String> attachments) {
        public Words {
            attachments = List.copyOf(attachments);
        }
    }
}
