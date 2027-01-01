package com.daquv.quviagent.runtime.compaction;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.workspace.WorkspaceImages;

/**
 * 대화형 agent 의 대화 history 의 turn 단위 분할과 크기 추정.
 *
 * <p>turn 경계는 {@code user} 역할 메시지부터 다음 {@code user} 직전까지다 — 도구가 연 그림의 메시지
 * ({@link WorkspaceImages#isShown})는 {@code user} 역할이어도 turn 을 열지 않는다. assistant 의 tool_call 과
 * 그에 대응하는 {@code tool} 결과는 항상 같은 turn 안에 있으므로, turn 단위로 다루면 매칭된 짝이
 * 분리되지 않는다 — orphan {@code toolCallId} 가 생기면 provider API 가 dangling tool_call 로 깨진다.
 */
public final class ConversationTurns {

    private ConversationTurns() {}

    /**
     * 메시지 목록의 char 총량. null/empty 면 0. 로그용 크기이자, provider 가 usage 를 안 주었을 때의
     * 입력 토큰 추정이기도 하다 — 그때는 1 char 를 1 토큰으로 본다(어느 언어에서도 과소추정이 없는 쪽).
     */
    public static int estimateChars(List<LlmMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (LlmMessage m : messages) {
            n += estimateMessage(m);
        }
        return n;
    }

    /**
     * {@code user} 메시지를 turn 시작점으로 분할. 첫 {@code user} 앞의 비정상 선행 메시지가
     * 있으면 그것대로 한 그룹으로 묶는다 (정상 입력에서는 발생하지 않음).
     *
     */
    public static List<List<LlmMessage>> splitIntoTurns(List<LlmMessage> history) {
        List<List<LlmMessage>> turns = new ArrayList<>();
        List<LlmMessage> current = null;
        for (LlmMessage m : history) {
            if (opensTurn(m)) {
                current = new ArrayList<>();
                turns.add(current);
            } else if (current == null) {
                current = new ArrayList<>();
                turns.add(current);
            }
            current.add(m);
        }
        return turns;
    }

    private static boolean opensTurn(LlmMessage m) {
        return m != null && "user".equals(m.getRole()) && !WorkspaceImages.isShown(m);
    }

    private static int estimateMessage(LlmMessage m) {
        if (m == null) {
            return 0;
        }
        int n = 0;
        if (m.getContent() != null) {
            n += m.getContent().length();
        }
        if (m.getParts() != null) {
            for (LlmContent part : m.getParts()) {
                if (part instanceof TextPart tp) {
                    n += tp.getText() == null ? 0 : tp.getText().length();
                } else {
                    // image·audio 는 바이트 대신 toString 의 짧은 표식(mediaType·bytes)만 센다
                    n += String.valueOf(part).length();
                }
            }
        }
        if (m.getThinking() != null) {
            n += m.getThinking().length();
        }
        if (m.getToolCallId() != null) {
            n += m.getToolCallId().length();
        }
        if (m.getToolCalls() != null) {
            for (ToolCall tc : m.getToolCalls()) {
                if (tc == null) {
                    continue;
                }
                if (tc.getName() != null) {
                    n += tc.getName().length();
                }
                if (tc.getArguments() != null) {
                    n += tc.getArguments().toString().length();
                }
            }
        }
        return n;
    }
}
