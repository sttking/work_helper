package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditEval 인자.
 *
 * @param op        op 마다 받는 칸은 {@code EditEvalHandler} 가 잰다
 * @param confirm   확인 카드의 [적용] 만 실행으로 읽는다
 * @param sessionId op import 의 카드만 싣는다 — [적용] 은 대화 밖에서 돌아 그 파일이 있는 작업 공간을 이것으로 찾는다. agent 가 준
 *                  값은 읽지 않는다
 * @param sha256    op import 의 카드만 싣는다 — 카드를 세울 때 읽은 파일의 지문. 누르기 전에 파일이 바뀌었으면 [적용] 이 거절한다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditEvalArgs(String op, Long runId, Boolean confirm,
                          String file, Boolean overwriteExisting, Boolean ignoreRowOrder, Boolean ignoreColumnOrder,
                          Boolean allowExtraColumn, Double tolerance, String sessionId, String sha256) {

    public static EditEvalArgs delete(String op, Long runId) {
        return new EditEvalArgs(op, runId, null, null, null, null, null, null, null, null, null);
    }

    /** op import 의 카드 — 누르면 같은 파일·같은 값으로 이 도구가 다시 불린다. */
    public static EditEvalArgs importCard(String op, String file, Boolean overwriteExisting, Boolean ignoreRowOrder,
                                         Boolean ignoreColumnOrder, Boolean allowExtraColumn, Double tolerance,
                                         String sessionId, String sha256) {
        return new EditEvalArgs(op, null, null, file, overwriteExisting, ignoreRowOrder, ignoreColumnOrder,
                allowExtraColumn, tolerance, sessionId, sha256);
    }

    /** op import 만 받는 칸 가운데 이 호출이 준 것이 있는가 — 카드만 싣는 칸은 세지 않는다. */
    public boolean hasImportFields() {
        return file != null || overwriteExisting != null || ignoreRowOrder != null || ignoreColumnOrder != null
                || allowExtraColumn != null || tolerance != null;
    }
}
