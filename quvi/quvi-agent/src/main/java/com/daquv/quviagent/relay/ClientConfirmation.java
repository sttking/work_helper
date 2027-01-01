package com.daquv.quviagent.relay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 다른 MCP 클라이언트에서 온 호출 하나의 쓰기 확인 — 이 quring 의 대화에 카드를 세우고 기다리는 대신, 카드의 글을 부른 쪽에 넘겨 그쪽 사람에게
 * 묻게 하고, 그 답을 든 두 번째 호출에서만 쓴다. 도구는 두 번 다 처음부터 돈다.
 *
 * <p>불변식: 사람이 본 카드와 지금 지은 카드가 같을 때만 쓴다 — 묻고 답하는 사이에 지금 값이 바뀌었으면 쓰지 않는다. 비밀을 받거나 만들어 낸 값을
 * 보여 주는 카드는 넘기지 않는다: 값이 남의 화면과 기록을 지난다.
 *
 * <p>계약: 인스턴스는 호출 하나의 것이다. 스레드 안전하지 않다.
 */
public final class ClientConfirmation implements ConfirmationBroker {

    /** 부른 쪽이 한 카드에 보이는 만큼 — 그쪽 화면은 접지 못한다. 넘으면 잘린 카드를 누르게 되므로 묻지 않는다. */
    private static final int MAX_LINES = 30;
    private static final int MAX_LINE_CHARS = 500;

    private static final String SECRET = "This change takes or shows a secret, and a secret is typed and shown only on that "
            + "deployment's own screen. Nothing was written. Give the person its address to do it there.";

    private final boolean canAsk;
    private final String approved;
    private final BooleanSupplier claim;
    private String message;
    private JsonNode card;
    private String digest;
    private AuditEntry.Basis because;
    private String refusal;

    private ClientConfirmation(boolean canAsk, String approved, BooleanSupplier claim) {
        this.canAsk = canAsk;
        this.approved = approved;
        this.claim = claim;
    }

    /** @param canAsk 부른 쪽이 사람에게 물을 수 있다고 밝혔는가 — 아니면 카드가 필요한 쓰기는 하지 않는다 */
    public static ClientConfirmation asking(boolean canAsk) {
        return new ClientConfirmation(canAsk, null, () -> false);
    }

    /**
     * @param cardDigest 사람이 승인한 카드의 {@link #digest}
     * @param claim      그 승인을 쓴다 — 이미 쓴 승인이면 거짓
     */
    public static ClientConfirmation approved(String cardDigest, BooleanSupplier claim) {
        return new ClientConfirmation(true, Objects.requireNonNull(cardDigest), claim);
    }

    /** 부른 쪽의 사람에게 물을 글. 물을 것이 없으면 null. */
    public String message() {
        return message;
    }

    /** {@link #message} 와 같은 내용을 표를 그릴 수 있는 클라이언트에게. 글로만 물을 것이면 null. */
    public JsonNode card() {
        return card;
    }

    /** {@link #message} 를 낸 카드의 지문 — 답과 함께 돌아와 {@link #approved} 가 된다. */
    public String digest() {
        return digest;
    }

    /** {@link #message} 를 무엇이 묻게 했는가. 물을 것이 없으면 null. */
    public AuditEntry.Basis because() {
        return because;
    }

    /** 묻지도 쓰지도 않은 까닭. 없으면 null. */
    public String refusal() {
        return refusal;
    }

    @Override
    public Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, ConfirmCard card,
                       List<String> modelNote, AuditEntry.Basis because) {
        if (!card.secretFields().isEmpty() || !card.issues().isEmpty()) {
            return refuse(SECRET);
        }
        if (!card.form().isEmpty() || card.message() != null || card.page() != null || card.preview() != null
                || card.edits() != null && card.edits().mustFill()) {
            return refuse("This change is confirmed on a card only that deployment's own screen can draw. Nothing was written. "
                    + "Give the person its address to do it there.");
        }
        List<String> lines = linesOf(card);
        if (lines.size() > MAX_LINES) {
            return refuse("This change is too long to show whole on the person's card, and it is not asked in part. Nothing "
                    + "was written. Make it in smaller changes, or have the person do it on that deployment's own screen.");
        }
        String now = digestOf(tool, card);
        if (approved == null) {
            if (!canAsk) {
                return refuse("This call needs the person's confirmation, and this client did not declare that it can ask "
                        + "(form elicitation, revision 2026-07-28). Nothing was written.");
            }
            message = String.join("\n", lines);
            this.card = ServerCard.json(card);
            digest = now;
            this.because = because;
            return ended(Outcome.REJECTED);
        }
        if (!approved.equals(now)) {
            return refuse("What the person confirmed no longer matches what would be written: the current values changed "
                    + "meanwhile. Nothing was written. Read it again and call again to ask anew.");
        }
        if (!claim.getAsBoolean()) {
            return refuse("This confirmation was already used. Nothing more was written.");
        }
        return ended(Outcome.APPROVED);
    }

    private Ended refuse(String why) {
        refusal = why;
        return ended(Outcome.REJECTED);
    }

    private static Ended ended(Outcome outcome) {
        return new Ended(outcome, null, 0);
    }

    @Override
    public void done(GateWorkflow workflow, String tool, String confirmationId, ConfirmCard card, List<String> modelNote,
                     long expiresAt) {
        // 카드는 부른 쪽의 화면에 있다.
    }

    /** 이 대기소에는 기다리는 카드가 없다. */
    @Override
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                 Map<String, Object> content, String text) {
        return DecisionResult.NOT_FOUND;
    }

    private static List<String> linesOf(ConfirmCard card) {
        List<String> lines = new ArrayList<>();
        if (card.source() != null) {
            wrap(lines, oneLine(card.source()));
        }
        card.summary().forEach(s -> wrap(lines, oneLine(s)));
        card.arguments().forEach(a -> wrap(lines, oneLine(a)));
        for (ConfirmCard.Change c : card.changes()) {
            Entry.Confirmation.Shown shown = c.shown();
            String to = withRaw(shown.to(), shown.rawTo());
            wrap(lines, oneLine(shown.name()) + ": " + (c.kept() ? to + " " + Words.say("card.keptMark")
                    : withRaw(shown.from(), shown.rawFrom()) + " → " + to));
        }
        for (Entry.Confirmation.Section section : card.sections()) {
            wrap(lines, oneLine(section.name()) + ": " + oneLine(section.items().isEmpty() ? section.text()
                    : String.join(", ", section.items())));
        }
        if (card.warning() != null) {
            wrap(lines, "⚠ " + oneLine(card.warning()));
        }
        return lines;
    }

    private static String withRaw(String said, String raw) {
        return oneLine(said) + (raw == null ? "" : " (" + oneLine(raw) + ")");
    }

    // 값 안의 줄바꿈이 카드의 새 줄이 되면, 값을 쓴 쪽이 있지도 않은 변경 한 줄을 지어 넣을 수 있다.
    private static String oneLine(String text) {
        return text == null || text.isBlank() ? "—" : text.strip().replaceAll("\\R", " ⏎ ");
    }

    private static void wrap(List<String> lines, String text) {
        for (int at = 0; at < text.length(); at += MAX_LINE_CHARS) {
            lines.add(text.substring(at, Math.min(text.length(), at + MAX_LINE_CHARS)));
        }
    }

    private static String digestOf(String tool, ConfirmCard card) {
        StringBuilder all = new StringBuilder();
        part(all, tool);
        card.summary().forEach(s -> part(all, s));
        card.arguments().forEach(a -> part(all, a));
        card.changes().forEach(c -> {
            part(all, c.target());
            part(all, c.from());
            part(all, c.to());
        });
        card.sections().forEach(s -> {
            part(all, s.name());
            part(all, s.text());
            s.items().forEach(i -> part(all, i));
        });
        part(all, card.warning());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(all.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // 길이를 앞에 둔다 — 이어 붙인 글이 같은 두 카드가 같은 지문을 내지 않게.
    private static void part(StringBuilder all, String text) {
        all.append(text == null ? -1 : text.length()).append(':').append(text == null ? "" : text);
    }
}
