package com.daquv.quviagent.runtime.compaction;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.workspace.WorkspaceImages;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import lombok.extern.slf4j.Slf4j;

/**
 * 대화형 agent 의 누적 대화 history 를 LLM 요약으로 압축하는 드라이버. 실제 요약은 {@link Summarizer} 가 한다.
 *
 * <p>전략: history 를 turn 경계로 분할 → 최신 {@code keepRecent} turn 은 그대로 보존, 그 이전을
 * 요약 → {@code [요약 head] + [최신 turn 들]} 로 재구성. 요약 head 는 {@code user}(요약) +
 * {@code assistant}(ack) 쌍 — provider 의 first=user / 역할 교대 invariant 를 깨지 않는다.
 * turn 경계 분할이라 매칭된 tool_call ↔ tool 결과 짝도 분리되지 않는다.
 *
 * <p>{@code keepRecent = min(KEEP_RECENT_TURNS, turns - 1)} — turn 이 1개뿐이면 그 1개를 통째
 * 요약(keepRecent 0), 2개면 1개 보존, 3개 이상이면 최신 2개 보존. 임계치(턴 수/char)로 막지 않고
 * "요약할 이전 turn 이 있으면 요약" 한다.
 *
 * <p>best-effort: 요약 실패 시 원본을 그대로 반환.
 */
@Slf4j
public class ContextCompactor {

    /** 압축 후에도 그대로 남기는 최신 turn 의 상한. 실제 보존 수는 turn 총량에 맞춰 동적으로 줄어든다. */
    private static final int KEEP_RECENT_TURNS = 2;

    /** 요약 head 의 user 메시지 머리 — 화면이 이것으로 요약 쌍을 알아보고 접는다(모델 문맥용 장치라 대화처럼 그리지 않는다). */
    public static final String SUMMARY_HEAD = "[이전 대화 요약]\n\n";
    /** 요약 head 의 assistant ack — provider 의 역할 교대 invariant 용 고정 문장. 화면에는 보이지 않는다. */
    public static final String SUMMARY_ACK = "이전 맥락을 인지했습니다. 계속 진행하겠습니다.";

    /** mid-turn 압축에서 그대로 보존하는 최근 tool 교환(assistant 발화 단위)의 상한. */
    private static final int KEEP_RECENT_EXCHANGES = 2;

    /**
     * 보존 tail 의 크기 상한 비율 — budget(window × ratio) 대비. 별도 운영 노브가 아니라
     * budget 에서 파생: tailCap = budget × 이 값. 최근 2교환에 거대 tool 결과가 포함되면
     * 압축해도 거의 안 줄어 매 iteration 재압축하는 사이클이 생기므로, cap 초과 시 보존을
     * 1교환으로 줄여 효율을 회복한다 (가장 최신 교환은 크기와 무관하게 항상 보존).
     */
    private static final double TAIL_KEEP_RATIO = 0.3;

    /** 요약 head 에서 접힌 구간의 사람 말 원문이 시작되는 marker — 재압축 때 여기서 다시 읽는다. */
    public static final String USER_MESSAGES_MARKER = "\n\n[사람이 한 말 — 원문]\n";

    /**
     * 요약 head 에서 {@link Carry} 가 적은 것이 시작되는 marker — 요약 뒤, 사람 말 원문 앞에 선다. 대화 저장소에 남는 글이라 바꾸면
     * 앞서 남은 head 를 읽지 못한다.
     */
    static final String CARRIED_MARKER = "\n\n[압축 뒤에도 이어지는 것]\n";

    // 지시 하나만 들던 옛 head 의 marker — 대화 저장소에 이 marker 로 남은 head 가 있어 계속 읽는다.
    // 지우면 그 head 를 재압축할 때 지시를 놓치고, 화면 요약에 지시가 섞인다.
    static final String LEGACY_INSTRUCTION_MARKER = "\n\n[현재 지시]\n";

    public static final String USER_MESSAGE_SEPARATOR = "\n\n---\n\n";

    /** head 에 원문으로 드는 사람 말의 크기 상한 비율 — budget 대비. {@link #TAIL_KEEP_RATIO} 처럼 budget 에서 파생한다. */
    private static final double USER_MESSAGES_KEEP_RATIO = 0.1;

    // 화면을 단계마다 보는 도구의 그림이 압축 뒤에도 다 남으면 압축이 줄인 만큼을 그림이 도로 채운다. 10은 재지 않고 정한 수다.
    private static final int IMAGES_KEPT = 10;

    public static final String MID_TURN_SUMMARY_HEADER =
            "[이전 컨텍스트 요약 — 이전 대화와 이 작업에서 지금까지 수행한 tool 호출/결과의 압축]\n";

    /** 접을 메시지를 LLM 으로 요약한다. 실패하면 빈 문자열을 돌려주고 던지지 않는다 — 압축은 보조라 turn 을 깨지 않는다. */
    @FunctionalInterface
    public interface Summarizer {
        String summarize(List<LlmMessage> older);
    }

    /** 요약에 맡기지 않고 code 가 head 에 적는 것 — 요약하는 모델은 옛 상태를 적거나 빠뜨릴 수 있다. 없으면 빈 글이다. */
    @FunctionalInterface
    public interface Carry {
        Carry NONE = (folded, kept) -> "";

        /** @param kept 접히지 않고 남는 메시지 — 여기 있는 것은 적지 않아도 모델이 본다 */
        String text(List<LlmMessage> folded, List<LlmMessage> kept);
    }

    private final Summarizer summarizer;

    public ContextCompactor(Summarizer summarizer) {
        this.summarizer = summarizer;
    }

    /** @return 압축된 새 리스트. 압축 불가/실패 시 입력 {@code history} 를 그대로 반환. */
    public List<LlmMessage> compact(List<LlmMessage> history) {
        return compact(history, 0, Carry.NONE);
    }

    /** @param budgetTokens head 에 원문으로 드는 사람 말의 상한을 정한다 — 혼자 상한을 넘는 말은 들지 않는다. 0 이하면 상한이 없다 */
    public List<LlmMessage> compact(List<LlmMessage> history, int budgetTokens, Carry carry) {
        return compact(history, KEEP_RECENT_TURNS, budgetTokens, carry);
    }

    /**
     * {@code history} 전부를 요약 head 하나로 — 남기는 turn 이 없다. 이번 turn 이 history 밖에 따로 있는 agent(SQL agent:
     * 이번 turn 의 스키마와 결과를 접으면 다시 끌어와야 한다)가 앞 turn 들만 접을 때 쓴다.
     */
    public List<LlmMessage> compactAll(List<LlmMessage> history) {
        return compact(history, 0, 0, Carry.NONE);
    }

    private List<LlmMessage> compact(List<LlmMessage> history, int keepRecentTurns, int budgetTokens, Carry carry) {
        if (history == null || history.isEmpty()) {
            return history;
        }
        List<List<LlmMessage>> turns = ConversationTurns.splitIntoTurns(history);
        if (turns.isEmpty()) {
            return history;
        }

        // turn 1개 → keepRecent 0 (통째 요약), 2개 → 1, 3개 이상 → 2.
        int keepRecent = Math.min(keepRecentTurns, turns.size() - 1);
        int splitAt = turns.size() - keepRecent;
        List<LlmMessage> older = flatten(turns.subList(0, splitAt));
        List<LlmMessage> recent = flatten(turns.subList(splitAt, turns.size()));
        if (older.isEmpty()) {
            return history;
        }

        String summary = summarizer.summarize(older);
        if (summary == null || summary.isBlank()) {
            log.info("Context compact 요약이 비어 압축 생략 — 원본 유지");
            return history;
        }

        List<LlmMessage> result = new ArrayList<>(recent.size() + 2);
        result.add(LlmMessage.user(SUMMARY_HEAD + summary + carriedSection(carry.text(older, recent))
                + wordsSection(older, budgetTokens, false)));
        result.add(LlmMessage.assistant(SUMMARY_ACK));
        result.addAll(recent);

        log.info("Context compact 완료 — {}msg({}자) → {}msg({}자)",
                history.size(), ConversationTurns.estimateChars(history),
                result.size(), ConversationTurns.estimateChars(result));
        return result;
    }

    /**
     * mid-turn(한 turn 진행 중) 압축 — turn 경계 분할({@link #compact})로는 in-flight turn 의
     * tool 교환이 통째 보존되어, 자율 실행([지시 1개 + tool 수십 회] = 한 turn)에서 발동해도
     * 컨텍스트가 줄지 않는 문제를 해결한다.
     *
     * <p>전략: 끝에서부터 최근 {@code KEEP_RECENT_EXCHANGES}개의 assistant 발화(=tool 교환
     * 시작점)까지를 tail 로 보존하고, 그 앞의 전부(이전 turn 들 + 현재 turn 의 지시·오래된
     * tool 교환)를 한 번의 LLM 요약으로 접어 {@code [user: 요약 + 접힌 구간의 사람 말 원문]} 단일 head 로
     * 치환한다. head(user) 바로 뒤가 assistant 로 시작하므로 역할 교대가 유지되고, tail 경계가
     * assistant 발화 시작점이라 tool_call ↔ tool_result 짝이 분리되지 않는다 (결과가 아직
     * 안 붙은 dangling tool_call 도 tail 에 포함되어 보존).
     *
     * <p>재압축 멱등성: head 의 {@link #USER_MESSAGES_MARKER} 뒤 원문을 다시 읽어 들고,
     * 직전 요약 텍스트는 요약 입력에 포함되어 새 요약으로 누적·갱신된다.
     *
     * @param budgetTokens 압축 임계 (입력 토큰, window × ratio). tail 크기 상한
     *                     ({@code budget × TAIL_KEEP_RATIO}) 파생에 사용. 0 이하 = 크기 기준 비활성
     * @return 압축된 새 리스트. 접을 이전 컨텍스트가 없거나 요약 실패 시 입력을 그대로 반환.
     */
    public List<LlmMessage> compactMidTurn(List<LlmMessage> messages, int budgetTokens) {
        return compactMidTurn(messages, budgetTokens, false);
    }

    /** @param requireShrink true 면 요약이 원본보다 크거나 같을 때 요약 결과를 버리고 입력을 그대로 돌려준다 */
    public List<LlmMessage> compactMidTurn(List<LlmMessage> messages, int budgetTokens, boolean requireShrink) {
        return compactMidTurn(messages, budgetTokens, requireShrink, Carry.NONE);
    }

    public List<LlmMessage> compactMidTurn(List<LlmMessage> messages, int budgetTokens, boolean requireShrink,
                                           Carry carry) {
        if (messages == null || messages.isEmpty()) {
            return messages;
        }
        int tailStart = findKeepTailStart(messages, KEEP_RECENT_EXCHANGES);
        // tail 크기 상한 — budget 파생(별도 노브 없음, window/ratio 변경에 자동 연동).
        // 최근 2교환에 거대 결과가 끼면 1교환만 보존해 "압축해도 안 줄어드는" 사이클을 끊는다.
        if (budgetTokens > 0) {
            int tailCap = (int) (budgetTokens * TAIL_KEEP_RATIO);
            int tailChars = ConversationTurns.estimateChars(
                    messages.subList(tailStart, messages.size()));
            if (tailChars > tailCap) {
                int reduced = findKeepTailStart(messages, 1);
                if (reduced > tailStart) {
                    log.info("mid-turn tail 축소 — 최근 {}교환 {}자 > cap {}자(budget {} × {}) → 1교환만 보존",
                            KEEP_RECENT_EXCHANGES, tailChars, tailCap, budgetTokens, TAIL_KEEP_RATIO);
                    tailStart = reduced;
                }
            }
        }

        List<LlmMessage> older = messages.subList(0, tailStart);
        // 접을 게 지시 user 메시지 1개뿐이면 no-op (요약해봤자 줄지 않음)
        if (older.isEmpty()
                || (older.size() == 1 && "user".equals(older.get(0).getRole()))) {
            log.debug("mid-turn compact skip — 요약할 이전 컨텍스트 없음 (older={}msg, 최근 교환이 단독으로 budget 압박)",
                    older.size());
            return messages;
        }

        List<LlmMessage> tail = messages.subList(tailStart, messages.size());
        String summary = summarizer.summarize(new ArrayList<>(older));
        if (summary == null || summary.isBlank()) {
            log.info("mid-turn compact 요약이 비어 압축 생략 — 원본 유지");
            return messages;
        }

        List<LlmMessage> result = new ArrayList<>(tail.size() + 1);
        result.add(head(MID_TURN_SUMMARY_HEADER + summary + carriedSection(carry.text(older, tail))
                + wordsSection(older, budgetTokens, true), images(older)));
        result.addAll(tail);

        int beforeChars = ConversationTurns.estimateChars(messages);
        int afterChars = ConversationTurns.estimateChars(result);
        if (requireShrink && afterChars >= beforeChars) {
            log.info("mid-turn compact 생략 — 압축 후 크기({}자)가 원본({}자)보다 줄지 않음", afterChars, beforeChars);
            return messages;
        }

        log.info("mid-turn compact 완료 — {}msg({}자) → {}msg({}자), 최근 교환 tail {}msg 보존",
                messages.size(), beforeChars,
                result.size(), afterChars, tail.size());
        return result;
    }

    /**
     * 보존 tail 의 시작 index — 끝에서부터 tool 을 부른 assistant 발화를 {@code keepExchanges}개까지 거슬러 올라간 지점.
     * 그런 발화가 없으면 {@code messages.size()}.
     */
    static int findKeepTailStart(List<LlmMessage> messages, int keepExchanges) {
        int tailStart = messages.size();
        int exchanges = 0;
        for (int i = messages.size() - 1; i >= 0 && exchanges < keepExchanges; i--) {
            LlmMessage m = messages.get(i);
            // user 에서는 멈추지 않는다 — turn 도중 보탠 말은 제자리로 tail 에 남는다. 지시와 보탠 말을
            // 가를 표시가 메시지에 없어, user 에서 멈추면 보탠 말 뒤에서 tail 이 비어 최근 교환까지 접힌다.
            if (!"assistant".equals(m.getRole())) {
                continue;
            }
            // tool 을 부르지 않은 assistant 는 앞 turn 의 답이나 요약 ack — 앞 turn 을 tail 로 끌어오지 않는다.
            if (m.getToolCalls() == null || m.getToolCalls().isEmpty()) {
                break;
            }
            tailStart = i;
            exchanges++;
        }
        return tailStart;
    }

    /**
     * 접히는 구간의 사람 말 원문을 시간순으로 잇는다. 지시 하나를 고르지 않고 다 든다 — 지시와 보탠 말을 위치로 가르면
     * 놓친다. budget 이 있으면 그 {@link #USER_MESSAGES_KEEP_RATIO} 안에서 최근 말부터 들고, 못 든 말은 요약 입력에만 남는다.
     *
     * @param keepLatest true 면 가장 최근 하나는 크기와 무관하게 든다 — 턴 도중에는 그것이 지금 하는 일의 지시일 수 있다. false 면
     *                   혼자 상한을 넘는 말은 건너뛴다 — 큰 붙여넣기 하나가 압축을 헛돌게 하거나 그 앞의 짧은 말을 밀어내지 않는다
     */
    static String userMessages(List<LlmMessage> older, int budgetTokens, boolean keepLatest) {
        List<String> all = new ArrayList<>();
        for (LlmMessage m : older) {
            if (m != null && "user".equals(m.getRole()) && !WorkspaceImages.isShown(m)) {
                all.addAll(userMessagesOf(userText(m)));
            }
        }
        int cap = budgetTokens > 0 ? (int) (budgetTokens * USER_MESSAGES_KEEP_RATIO) : Integer.MAX_VALUE;
        if (!keepLatest) {
            all.removeIf(said -> said.length() > cap);
        }
        int from = all.size();
        long chars = 0;
        while (from > 0) {
            chars += all.get(from - 1).length();
            if (chars > cap && from < all.size()) {
                break;
            }
            from--;
        }
        return String.join(USER_MESSAGE_SEPARATOR, all.subList(from, all.size()));
    }

    /** user 메시지 하나가 드는 사람 말 — 요약 head 면 marker 뒤 원문들(marker 가 없으면 없음), 그 밖엔 그 글. */
    public static List<String> userMessagesOf(String text) {
        // 머리 상수로 가른다 — "[이전" 같은 앞글자로 가르면 그렇게 시작하는 사람 말이 요약 head 로 잡혀 사라진다.
        if (!text.startsWith(SUMMARY_HEAD) && !text.startsWith(MID_TURN_SUMMARY_HEADER)) {
            return text.isBlank() ? List.of() : List.of(text);
        }
        for (String marker : List.of(USER_MESSAGES_MARKER, LEGACY_INSTRUCTION_MARKER)) {
            int idx = text.indexOf(marker);
            if (idx >= 0) {
                return List.of(text.substring(idx + marker.length()).split(Pattern.quote(USER_MESSAGE_SEPARATOR)));
            }
        }
        return List.of();
    }

    /**
     * 접히는 구간의 첨부 이미지 — 요약으로 줄어들지 않는 입력이라 머리에 그대로 옮긴다(coding agent 가 첨부를
     * 압축 뒤에도 들고 가는 것과 같다). 첨부 이미지가 첫 user 메시지의 파트로 들어오고 매 호출 다시 가야 하므로,
     * 머리가 텍스트만이면 압축 한 번에 이미지가 사라진다. 가장 새 {@link #IMAGES_KEPT} 장까지다 — 화면을 거듭 보는 턴이 압축마다
     * 그림을 쌓으면 압축이 요청을 줄이지 못한다.
     */
    static List<LlmContent> images(List<LlmMessage> older) {
        List<LlmContent> out = new ArrayList<>();
        for (LlmMessage m : older) {
            if (m == null || !"user".equals(m.getRole()) || m.getParts() == null) {
                continue;
            }
            for (LlmContent part : m.getParts()) {
                if (part instanceof ImagePart) {
                    out.add(part);
                }
            }
        }
        return out.size() <= IMAGES_KEPT ? out : new ArrayList<>(out.subList(out.size() - IMAGES_KEPT, out.size()));
    }

    /** 요약 head 에 접힌 구간의 그림을 실은 것 — {@link #compactMidTurn} 이 싣는 것과 같다. 그림이 없으면 그대로다. */
    static LlmMessage withImagesOf(LlmMessage head, List<LlmMessage> older) {
        List<LlmContent> images = images(older);
        return images.isEmpty() ? head : head(userText(head), images);
    }

    private static LlmMessage head(String text, List<LlmContent> images) {
        if (images.isEmpty()) {
            return LlmMessage.user(text);
        }
        List<LlmContent> parts = new ArrayList<>(images.size() + 1);
        parts.add(TextPart.of(text));
        parts.addAll(images);
        // 요약은 content 에도 둔다 — 대화 저장소와 다음 turn seed는 content 만 남기므로
        // parts 에만 있으면 그림이 자리표시로 바뀔 때 요약까지 사라진다. provider 는 parts 가 있으면 parts 만 읽는다.
        return LlmMessage.builder().role("user").content(text).parts(parts).build();
    }

    /** 메시지의 글 — 본문이거나, 멀티모달이면 텍스트 파트들을 이은 것. role 을 가리지 않는다. */
    public static String userText(LlmMessage m) {
        if (m.getContent() != null) {
            return m.getContent();
        }
        if (m.getParts() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (LlmContent part : m.getParts()) {
            if (part instanceof TextPart tp && tp.getText() != null) {
                sb.append(tp.getText());
            }
        }
        return sb.toString();
    }

    /** 압축 결과의 요약 본문 — 머리 표식과 머리에 덧붙인 사람 말 원문을 뺀 것. 요약 머리가 없으면 빈 문자열. */
    public static String summaryOf(List<LlmMessage> compacted) {
        if (compacted == null || compacted.isEmpty() || !"user".equals(compacted.get(0).getRole())) {
            return "";
        }
        String head = withCarried(userText(compacted.get(0)), "");
        for (String header : List.of(SUMMARY_HEAD, MID_TURN_SUMMARY_HEADER)) {
            if (head.startsWith(header)) {
                String body = head.substring(header.length());
                for (String marker : List.of(USER_MESSAGES_MARKER, LEGACY_INSTRUCTION_MARKER)) {
                    int idx = body.indexOf(marker);
                    if (idx >= 0) {
                        return body.substring(0, idx);
                    }
                }
                return body;
            }
        }
        return "";
    }

    private static String wordsSection(List<LlmMessage> older, int budgetTokens, boolean keepLatest) {
        String words = userMessages(older, budgetTokens, keepLatest);
        return words.isBlank() ? "" : USER_MESSAGES_MARKER + words;
    }

    private static String carriedSection(String carried) {
        return carried == null || carried.isBlank() ? "" : CARRIED_MARKER + carried.strip();
    }

    /** 요약 head 에 {@link Carry} 가 적은 글. head 가 아니거나 적은 것이 없으면 빈 글. */
    public static String carriedOf(String text) {
        int[] at = carriedRange(text);
        return at == null ? "" : text.substring(at[0] + CARRIED_MARKER.length(), at[1]);
    }

    /** 요약 head 의 {@link #carriedOf} 를 {@code carried} 로 바꾼 글 — 빈 글이면 그 구획을 뺀다. 구획이 없으면 그대로다. */
    public static String withCarried(String text, String carried) {
        int[] at = carriedRange(text);
        return at == null ? text : text.substring(0, at[0]) + carriedSection(carried) + text.substring(at[1]);
    }

    private static int[] carriedRange(String text) {
        if (text == null || !text.startsWith(SUMMARY_HEAD) && !text.startsWith(MID_TURN_SUMMARY_HEADER)) {
            return null;
        }
        int words = text.indexOf(USER_MESSAGES_MARKER);
        int end = words < 0 ? text.length() : words;
        int start = text.indexOf(CARRIED_MARKER);
        return start < 0 || start >= end ? null : new int[] {start, end};
    }

    private static List<LlmMessage> flatten(List<List<LlmMessage>> turns) {
        List<LlmMessage> out = new ArrayList<>();
        for (List<LlmMessage> turn : turns) {
            out.addAll(turn);
        }
        return out;
    }
}
