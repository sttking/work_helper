package com.daquv.quviagent.relay;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 쓰기 확인 대기소 — 확인을 스트림에 올리고 도구 호출을 멈춰 두었다가, 사람의 결정이 오면 풀어 준다.
 *
 * <p>불변식: 확인 하나는 한 번만 결정된다(대기 → 승인·거절·만료·취소 중 하나로 한 번 옮겨 가고 끝). 결정은 대화 소유자만 낼 수
 * 있다. 소유자를 모르는 확인({@code owner} 가 null)은 누구의 결정도 받지 않는다.
 */
interface ConfirmationBroker {

    enum Outcome { APPROVED, REJECTED, EXPIRED, CANCELLED }

    /**
     * 확인이 끝난 모양 — 승인이면 호출자가 {@link #done} 에 {@code id}·{@code expiresAt} 을 쓴다.
     *
     * @param secrets 승인과 함께 온 비밀 칸의 값. 승인이 아니거나 칸이 없으면 {@link CardSecrets#NONE}
     * @param content 승인과 함께 온, 카드의 form 칸을 사람이 채운 값 — 틀로 따진 것이다. 승인이 아니거나 form 이 없으면 빈 맵
     * @param changes 사람이 카드에서 값을 바꿔 승인했으면 그 값의 변경 목록 — 그때 {@code content} 가 바꾼 값이다. 아니면 null
     * @param text    메시지 카드의 본문을 사람이 고쳐 승인했으면 그 글. 고치지 않았으면 null
     */
    record Ended(Outcome outcome, String id, long expiresAt, CardSecrets secrets, Map<String, Object> content,
                 String text, List<ConfirmCard.Change> changes) {

        public Ended {
            content = content == null ? Map.of() : content;
        }

        Ended(Outcome outcome, String id, long expiresAt, CardSecrets secrets) {
            this(outcome, id, expiresAt, secrets, Map.of(), null, null);
        }

        Ended(Outcome outcome, String id, long expiresAt) {
            this(outcome, id, expiresAt, CardSecrets.NONE);
        }
    }

    /**
     * 확인을 올리고 결정·만료·취소 중 하나가 날 때까지 이 스레드를 멈춘다.
     *
     * @param owner     이 대화의 소유자 — 이 사람의 결정만 받는다
     * @param summary   quvi-data 가 선언한 글
     * @param modelNote 모델이 쓴 설명. 승인의 근거가 아니라 따로 실린다
     */
    default Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, List<String> summary,
                        List<String> modelNote) {
        return await(workflow, sessionId, owner, tool, ConfirmCard.lines(summary), modelNote);
    }

    /** @param card 이 카드의 글과 비밀 칸의 이름 */
    default Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, ConfirmCard card,
                        List<String> modelNote) {
        return await(workflow, sessionId, owner, tool, card, modelNote, AuditEntry.Basis.RULE);
    }

    /** @param because 무엇이 묻게 했는가 — 물음의 감사 줄에 남는다 */
    Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, ConfirmCard card,
                List<String> modelNote, AuditEntry.Basis because);

    /** 기다리는 카드에서 바꿀 수 있는 값 — 그 카드의 주인에게만, 카드를 낸 프로세스에서만 있다. */
    default Optional<CardEdits> edits(String confirmationId, String person) {
        return Optional.empty();
    }

    /** 승인된 쓰기가 끝났다 — 그 쓰기가 낸 값(없으면 빈 값)을 결정을 받은 쪽에 건넨다. 값을 낸 카드가 아니면 아무 일도 없다. */
    default void issued(String confirmationId, java.util.Map<String, String> values) {
    }

    /** 결정이 난 확인의 도구 호출이 끝났다 — 상태를 {@code done} 으로 올린다. */
    void done(GateWorkflow workflow, String tool, String confirmationId, ConfirmCard card, List<String> modelNote,
              long expiresAt);

    default void done(GateWorkflow workflow, String tool, String confirmationId, List<String> summary,
                      List<String> modelNote, long expiresAt) {
        done(workflow, tool, confirmationId, ConfirmCard.lines(summary), modelNote, expiresAt);
    }

    /**
     * 사람의 결정을 받는다.
     *
     * @param decider 결정을 누른 사람. 대화 소유자와 같아야 한다
     */
    default DecisionResult decide(String confirmationId, Decision decision, String decider) {
        return decide(confirmationId, decision, decider, CardSecrets.NONE);
    }

    /**
     * @param secrets 사람이 카드의 비밀 칸에 쳐 넣은 값. 값은 이 호출에서 대기 중인 스레드로만 넘어가고 어디에도 쓰이지 않는다
     */
    default DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets) {
        return decide(confirmationId, decision, decider, secrets, Map.of());
    }

    /**
     * @param content 사람이 카드의 form 칸에 채운 값. 승인에서만 읽고, 카드의 틀에 맞지 않으면 결정을 받지 않는다 — 값은 대기 중인 스레드로만
     *                메모리로 넘어간다
     */
    default DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                  Map<String, Object> content) {
        return decide(confirmationId, decision, decider, secrets, content, null);
    }

    /**
     * @param text 메시지 카드의 본문을 사람이 고쳤으면 그 글, 아니면 null. 메시지 카드가 아닌데 오거나 비어 있으면 결정을 받지 않는다
     */
    DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                          Map<String, Object> content, String text);
}
