package com.daquv.quvi.service.tool;

import java.util.StringJoiner;

/**
 * 도구 호출의 Audit Log 줄 요약 뒤에 핸들러가 더할 한 줄 — 인자가 말하지 않는 것(바꾸기 전 값)을 싣는다. 요청 줄에서
 * {@code AuditLogFilter.NOTE_ATTRIBUTE} 가 하는 일을 도구 줄에서 한다: 카드의 [적용] 이 남기는 줄은 tool 줄 하나뿐이다.
 *
 * <p>계약: {@code ToolDispatcher} 가 핸들러를 부르는 그 스레드에서 {@link #add} 해야 그 호출의 줄에 실린다 — 다른 스레드나
 * dispatcher 밖에서 더한 것은 버려진다. 비밀을 싣지 않는다: 요약에 그대로 남는다.
 */
public final class ToolAuditNote {

    private static final ThreadLocal<StringJoiner> CURRENT = new ThreadLocal<>();

    private ToolAuditNote() {
    }

    public static void add(String note) {
        StringJoiner notes = CURRENT.get();
        if (notes != null && note != null && !note.isBlank()) {
            notes.add(note);
        }
    }

    public static Scope open() {
        return new Scope();
    }

    // 핸들러가 다른 dispatcher 를 부르면 안쪽 호출의 것은 안쪽 줄에 실리고, 닫힐 때 바깥 호출의 것으로 돌아간다.
    public static final class Scope implements AutoCloseable {
        private final StringJoiner previous = CURRENT.get();
        private final StringJoiner notes = new StringJoiner(" ");

        private Scope() {
            CURRENT.set(notes);
        }

        public String text() {
            return notes.length() == 0 ? null : notes.toString();
        }

        @Override
        public void close() {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
