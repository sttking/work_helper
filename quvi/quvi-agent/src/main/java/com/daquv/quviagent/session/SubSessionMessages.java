package com.daquv.quviagent.session;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.contract.Entries;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.SessionWaitStore.Wait;
import com.daquv.quviagent.store.SubSessionStore.Brief;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * 기본 채팅과 서브 세션 사이에 오가는 말의 글 — 사람이 그 대화에서 읽는 말이라 그 사람의 언어다.
 *
 * <p>함정: 서브 세션의 글은 자료로 표시해서만 기본 채팅에 싣는다 — 서브 세션이 읽은 바깥 글이 기본 채팅에서 지시로 읽히면 안 된다.
 */
final class SubSessionMessages {

    /** 소식 하나의 상태 — 턴이 끝난 것이 아니라 아무것도 기다리지 않고 멈춰 있다는 말. */
    static final String STILL = "idle";
    /** 소식 하나의 상태 — 기다리던 일의 소식이 왔는데 사람 없이 이어진 턴의 한도에 막혀 있다는 말. */
    static final String HELD = "held";

    static final String DATA_OPEN = "<session-data>";
    static final String DATA_CLOSE = "</session-data>";

    // 소식 묶음의 첫 줄과 소식 하나의 머리 — report() 가 짓고 reportsIn() 이 읽는다.
    private static final Pattern REPORT_HEAD = headOf("", "sub.report.one", "sub.report.many");
    private static final Pattern ITEM_HEAD = Pattern.compile("## (.*) — ([^—]+)");
    private static final String ITEM_SESSION = "sessionId: ";
    private static final Map<String, String> STATUSES = Map.of("completed", "sub.status.completed", "interrupted", "sub.status.stopped",
            "asking", "sub.status.asking", STILL, "sub.status.still", HELD, "sub.status.held");

    // 기다리던 일의 소식의 첫 줄 — waited() 가 짓고 originOf() 가 읽는다.
    private static final Pattern WAITED_HEAD = headOf(" .*", "sub.waited.one", "sub.waited.many");

    // 이름을 바꾸기 전에 지은 글이 대화에 저장돼 있다 — 읽을 때만 알아보고 새로 짓지 않는다.
    private static final List<String> EARLIER_BRIEF = List.of("기본 채팅에서 맡긴 작업입니다.",
            "Your default chat handed over this work.");
    private static final List<String> EARLIER_SAID = List.of("기본 채팅이 전한 말입니다.", "Your default chat sent this.");
    private static final Map<String, String> EARLIER_ANSWERED = Map.of("기본 채팅이 답함 — ", "ko", "Answered by the default chat — ", "en");

    private static final int FACT_MAX = 200;

    private final String language;

    private SubSessionMessages(String language) {
        this.language = language;
    }

    static SubSessionMessages in(String language) {
        return new SubSessionMessages(language);
    }

    private String say(String key, Object... values) {
        return Words.in(language, key, values);
    }

    // 저장된 글은 지을 때의 언어로 남는다 — 어느 언어로 지은 것이든 알아본다.
    private static Pattern headOf(String rest, String... keys) {
        return Pattern.compile(Arrays.stream(keys).flatMap(k -> Words.every(k).stream()).distinct()
                .map(s -> Pattern.quote(s).replace("{count}", "\\E\\d+\\Q") + rest).collect(Collectors.joining("|")));
    }

    private static Optional<String> headIn(String text, String key) {
        return Words.every(key).stream().filter(text::startsWith).findFirst();
    }

    /** @param about 회의와 회의록을 두고 사람이 부탁한 말. 없으면 빈 글 */
    List<String> voiceCard(boolean meeting, String about) {
        List<String> lines = new ArrayList<>();
        if (!meeting) {
            lines.add(say("sub.voice.on"));
            lines.add(say("sub.voice.kept"));
            return lines;
        }
        lines.add(say("sub.meeting.on"));
        lines.add(say("sub.meeting.kept"));
        if (!about.isEmpty()) {
            lines.add(say("sub.minutes") + about);
        }
        return lines;
    }

    String name(String title) {
        return title == null || title.isBlank() ? say("sub.untitled")
                : title.strip().replaceAll("\\s+", " ");
    }

    String renameLine(String name, String title) {
        return say("sub.rename", "name", name, "title", title);
    }

    String reactLine(String name, String glyph, boolean remove) {
        return say(remove ? "sub.unreact" : "sub.react", "name", name, "glyph", glyph);
    }

    String pinLine(String name, boolean pinned) {
        return say(pinned ? "sub.pin" : "sub.unpin", "name", name);
    }

    String stopLine(String name) {
        return say("sub.stop", "name", name);
    }

    String stopBackgroundLine(String name) {
        return say("card.session.stopBackground", "name", name);
    }

    String withdrawLine(String name) {
        return say("card.session.withdraw", "name", name);
    }

    List<String> sendNowLines(String name) {
        return List.of(say("card.session.sendNow", "name", name), say("card.session.sendNow.cuts"));
    }

    String orchestratorLine(String name) {
        return say("card.session.orchestrator", "name", name);
    }

    /** @param profile 빈 글이면 기본 */
    String sandboxLine(String name, String profile) {
        String chosen = profile.isEmpty() ? (say("sub.sandbox.default")) : profile;
        return say("sub.sandbox", "name", name, "chosen", chosen);
    }

    String removeFileLine(String name, String file) {
        return say("sub.removeFile", "name", name, "file", file);
    }

    String openLine() {
        return say("sub.open");
    }

    String sayLine(String name) {
        return say("sub.say", "name", name);
    }

    String askAgainLine(String name) {
        return say("sub.askAgain", "name", name);
    }

    String askAgainWarning() {
        return say("sub.askAgain.warn");
    }

    String deleteHeader(int count) {
        return say(count == 1 ? "sub.delete.one" : "sub.delete.many", "count", count);
    }

    /** @param lastActivity 사람의 시간대로 적은 마지막 활동 시각 */
    String deleteLine(String title, String lastActivity, boolean untold) {
        return name(title) + say("sub.lastActive") + lastActivity
                + (!untold ? "" : say("sub.untold"));
    }

    String deleteWarning() {
        return say("sub.delete.warn");
    }

    /** 서브 세션의 첫 말. @param files 서브 세션의 작업 공간에 놓은 파일 이름 */
    String brief(Brief brief, List<String> files) {
        StringBuilder text = new StringBuilder(say("sub.brief")).append(say("sub.brief.end"));
        section(text, say("sub.request"), brief.request());
        if (!brief.requestFiles().isEmpty()) {
            text.append("\n📎 ").append(String.join(", ", brief.requestFiles()));
        }
        section(text, say("sub.goal"), brief.goal());
        section(text, say("sub.constraints"), brief.constraints());
        section(text, say("sub.context"), brief.context());
        section(text, say("sub.scope"), brief.scope());
        section(text, tellHeading(), brief.tell());
        section(text, say("sub.handedFiles"), files.isEmpty() ? null : String.join(", ", files));
        return text.toString();
    }

    private String tellHeading() {
        return say("sub.tell");
    }

    /** 전하는 말에 알려 달라고 한 것이 바뀌었음을 붙인다. @param tell 지금 남은 것 전부. 없으면 null */
    String withTell(String words, String tell) {
        StringBuilder text = new StringBuilder(words.strip());
        section(text, tellHeading(), tell != null ? tell : say("sub.tell.none"));
        return text.toString();
    }

    private static void section(StringBuilder text, String heading, String body) {
        if (body != null && !body.isBlank()) {
            text.append("\n\n## ").append(heading).append('\n').append(body.strip());
        }
    }

    String said(String words, List<String> files) {
        return say("sub.said") + "\n\n" + words.strip()
                + (files.isEmpty() ? "" : "\n\n📎 " + String.join(", ", files));
    }

    /** 사람이 친 말이 아니라 {@link #said} 가 지은 말인가. */
    static boolean fromDefaultChat(String text) {
        return headIn(text, "sub.said").isPresent()
                || EARLIER_SAID.stream().anyMatch(text::startsWith);
    }

    /** 질문 카드에 남을 답 — 사람이 답한 것이 아님을 앞에 적는다. */
    String answered(String answer) {
        return say("sub.answered") + answer;
    }

    /**
     * 열린 카드의 답이 사람의 말로 에이전트에게 갈 때의 글 — 다른 말과 다른 카드 사이에 서므로 어느 질문의 답인지 앞에 적는다. 질문이 여럿인
     * 카드의 답에는 이미 적혀 있다.
     */
    static String naming(Entry.Question question, String answer) {
        if (question.questions().size() > 1) {
            return answer;
        }
        String asked = question.questions().isEmpty() ? question.prompt() : question.questions().get(0).question();
        return headIn(answer, "sub.answered").map(head -> head + asked + ": " + answer.substring(head.length()))
                .orElse(asked + ": " + answer);
    }

    /** {@code said} 가 이 질문의 답을 {@link #naming} 으로 적은 글인가. */
    static boolean answers(Entry.Question question, String said) {
        return question.answer() != null && naming(question, question.answer()).strip().equals(said.strip());
    }

    /** 저장된 답을 화면에 낼 글 — 옛 이름으로 적힌 머리만 지금 이름으로 바꾼다. */
    static String answerShown(String answer) {
        if (answer == null) {
            return null;
        }
        return EARLIER_ANSWERED.entrySet().stream().filter(e -> answer.startsWith(e.getKey())).findFirst()
                .map(e -> Words.in(e.getValue(), "sub.answered") + answer.substring(e.getKey().length())).orElse(answer);
    }

    /** 대화에 사람의 말로 서지만 {@link #said} 나 {@link #answered} 가 지은 말인가. */
    static boolean ofAgent(String text) {
        return fromDefaultChat(text) || answeredByDefaultChat(text);
    }

    /** {@link #answered} 가 지은 답인가. */
    static boolean answeredByDefaultChat(String answer) {
        return answer != null && (headIn(answer, "sub.answered").isPresent()
                || EARLIER_ANSWERED.keySet().stream().anyMatch(answer::startsWith));
    }

    /**
     * 기본 채팅에 전하는 소식 하나.
     *
     * @param question 서브 세션이 물은 질문과 그 id. 턴의 결과면 null
     * @param answer   턴의 마지막 답. 없으면 null
     * @param more     답을 잘랐다
     * @param joined   사람이 그 세션에 들어가 보탠 말
     * @param files    기본 채팅의 작업 공간에 옮긴 결과 파일
     * @param notMoved 옮기지 못한 결과 파일
     * @param tell     이 일에서 생기면 알려 달라고 사람이 한 말. 없으면 null
     * @param standing 그 세션이 지금 기다리는 것. 말할 것이 없으면 null
     */
    record Item(String sessionId, String title, String status, Asked question, String answer, boolean more,
                List<String> joined, List<String> files, List<String> notMoved, String tell, Standing standing) {

        Item(String sessionId, String title, String status, Asked question, String answer, boolean more,
             List<String> joined, List<String> files, List<String> notMoved, String tell) {
            this(sessionId, title, status, question, answer, more, joined, files, notMoved, tell, null);
        }

        Item(String sessionId, String title, String status, Asked question, String answer, boolean more,
             List<String> joined, List<String> files, List<String> notMoved) {
            this(sessionId, title, status, question, answer, more, joined, files, notMoved, null);
        }
    }

    record Asked(String questionId, String text) {
    }

    /**
     * @param waits    기다리는 것마다 한 줄. 비었으면 아무것도 기다리지 않는다
     * @param asksPerson 그 가운데 앞선 소식으로 전한 적이 없는, 사람이 정할 것이 있다
     */
    record Standing(List<String> waits, boolean asksPerson) {
    }

    /** 기다리는 것 하나를 한 줄로 — 앞은 등록한 에이전트의 말이다. */
    String waitLine(Wait wait) {
        String on = switch (wait.on()) {
            case "command" -> say("sub.on.command");
            case "session" -> say("sub.on.session");
            case "person" -> say("sub.on.person");
            case "time" -> say("sub.on.time");
            case "room" -> say("sub.on.room");
            default -> say("sub.on.else");
        };
        return "- " + on + ": " + wait.waitsFor();
    }

    /** 보이스로 부탁한 일의 소식에 에이전트에게만 함께 가는 것. */
    String voiceMark() {
        return say("sub.byVoice");
    }

    String report(List<Item> items) {
        StringBuilder text = new StringBuilder(say(items.size() == 1 ? "sub.report.one" : "sub.report.many", "count", items.size()));
        for (Item item : items) {
            text.append("\n\n## ").append(item.title()).append(" — ").append(status(item)).append('\n').append(ITEM_SESSION)
                    .append(item.sessionId());
            if (item.tell() != null) {
                text.append('\n').append(say("sub.report.tell")).append('\n').append(data(item.tell()));
            }
            if (item.question() != null) {
                text.append("\nquestionId: ").append(item.question().questionId()).append('\n')
                        .append(data(item.question().text()));
                continue;
            }
            if (!item.joined().isEmpty()) {
                text.append('\n').append(say("sub.report.joined"))
                        .append('\n').append(data(String.join("\n", item.joined())));
            }
            if (item.answer() != null) {
                text.append('\n').append(data(item.answer()));
                if (item.more()) {
                    text.append('\n').append(say("sub.report.cut"));
                }
            }
            if (item.standing() != null) {
                text.append('\n').append(item.standing().waits().isEmpty()
                        ? say("sub.standing.none")
                        : say("sub.standing") + "\n"
                                + data(String.join("\n", item.standing().waits())));
            }
            if (STILL.equals(item.status())) {
                text.append('\n').append(say("sub.still"));
            } else if (HELD.equals(item.status())) {
                text.append('\n').append(say("sub.held"));
            }
            if (!item.files().isEmpty()) {
                text.append('\n').append(say("sub.files")).append(String.join(", ", item.files()));
            }
            if (!item.notMoved().isEmpty()) {
                text.append('\n').append(say("sub.notMoved"))
                        .append(String.join(", ", item.notMoved()));
            }
        }
        return text.toString();
    }

    /**
     * 기다리던 일의 소식 하나.
     *
     * @param outcome {@link SessionWaitStore} 의 것
     * @param value   마지막으로 읽은 값. 읽은 적이 없으면 null
     * @param error   읽지 못한 까닭. 읽었으면 null
     * @param command 샌드박스에 띄워 둔 명령의 소식인가
     * @param output  그 명령의 출력의 끝. 읽지 못했거나 명령이 아니면 null
     */
    record Waited(String waitsFor, String outcome, String source, String value, String error, boolean command,
                  String output) {

        Waited(String waitsFor, String outcome, String source, String value, String error) {
            this(waitsFor, outcome, source, value, error, false, null);
        }

        /**
         * 사람들에게 물은 것의 소식.
         *
         * @param state      {@code answered | unsure | unanswered | nobody | withdrawn | deleted}, 기한이 지났으면 {@link SessionWaitStore#EXPIRED}
         * @param answeredBy 답이 오지 않았으면 null
         */
        static Waited asked(String waitsFor, String state, String answeredBy, String answer) {
            return new Waited(waitsFor, SessionWaitStore.EXPIRED.equals(state) ? state : ASK + state,
                    answeredBy == null ? "" : answer == null ? answeredBy : answeredBy + ":\n" + answer, null, null);
        }

        /**
         * 사람들의 방에서 기다린 것의 소식 — 온 말이 있으면 어떻게 끝났든 그 말이 소식이다.
         *
         * @param came 전하는 때에 읽은 것. 그 방을 이제 읽을 수 없으면 null
         */
        static Waited room(String waitsFor, String roomId, String outcome, SessionWaits.Came came) {
            String state = came == null ? "gone" : !came.messages().isEmpty() ? came.more() ? "more" : "came"
                    : SessionWaitStore.EXPIRED.equals(outcome) ? "expired" : "recalled";
            StringBuilder source = new StringBuilder("roomId: ").append(roomId);
            if (came != null) {
                came.messages().forEach(m -> source.append("\n\n").append(roomMessage(m)));
            }
            return new Waited(waitsFor, "expired".equals(state) ? outcome : ROOM + state, source.toString(), null, null);
        }

        private static String roomMessage(RoomsApi.Message m) {
            StringBuilder out = new StringBuilder(m.authorName()).append(" (messageId: ").append(m.id());
            if (m.replyTo() != null) {
                out.append(", replyTo: ").append(m.replyTo().id());
            }
            out.append("):");
            if (m.text() != null && !m.text().isBlank()) {
                out.append('\n').append(TurnTexts.clip(m.text(), ROOM_MESSAGE_CHARS));
                if (m.text().length() > ROOM_MESSAGE_CHARS) {
                    out.append("\n(cut here; the message goes on)");
                }
            }
            if (m.files() != null) {
                out.append("\n📎 ").append(String.join(", ", m.files().stream().map(RoomsApi.File::name).toList()));
            }
            return out.toString();
        }
    }

    private static final String ASK = "ask ";
    private static final String ROOM = "room ";
    static final int ROOM_MESSAGE_CHARS = 2_000;

    /** 기다리던 대화에 전하는 말 — 서버가 낸 값도 등록할 때의 말도 자료로만 싣는다. */
    String waited(List<Waited> items) {
        StringBuilder text = new StringBuilder(say(items.size() == 1 ? "sub.waited.one" : "sub.waited.many", "count", items.size()))
                .append(' ').append(say("sub.waited.do"));
        for (Waited item : items) {
            text.append("\n\n## ").append(item.command() ? commandEnd(item.outcome()) : switch (item.outcome()) {
                case SessionWaitStore.MET -> say("sub.met");
                case ASK + "answered" -> say("sub.answered.come");
                case ASK + "unanswered" -> say("sub.unanswered");
                case ASK + "unsure" -> say("sub.unsure");
                case ASK + "nobody" -> say("sub.nobody");
                case ASK + "withdrawn", ASK + "deleted" -> say("sub.withdrawn");
                case ROOM + "came" -> say("sub.room.came");
                case ROOM + "more" -> say("sub.room.more");
                case ROOM + "recalled" -> say("sub.room.recalled");
                case ROOM + "gone" -> say("sub.room.gone");
                case SessionWaitStore.EXPIRED -> say("sub.expired");
                default -> say("sub.unread");
            }).append('\n');
            StringBuilder body = new StringBuilder(item.waitsFor()).append('\n').append(item.source());
            if (item.value() != null) {
                body.append(say("sub.lastValue")).append(item.value());
            }
            if (item.error() != null) {
                body.append(say("sub.whyUnread")).append(item.error());
            }
            if (item.output() != null) {
                body.append(say("sub.output")).append(item.output().isBlank()
                        ? say("sub.output.none") : item.output());
            }
            text.append(data(body.toString()));
        }
        return text.toString();
    }

    /** @param by 먼저 답한 사람. 거둔 것이면 null */
    String askBeingDecided() {
        return say("sub.deciding");
    }

    String askClosed(String by) {
        return by == null ? say("sub.closed")
                : say("sub.closed.by", "by", by);
    }

    String askRefused() {
        return say("sub.refused");
    }

    String decisionExpired() {
        return say("sub.decision.expired");
    }

    String decisionUnsure() {
        return say("sub.decision.unsure");
    }

    /** 카드에 세울 물음이 없는 도구 — 정할 것이 없거나, 이 사람에게 없거나, 이 화면이 그리지 못한다. */
    String decisionUnavailable(String server, String tool) {
        return say("sub.decision.unavailable", "server", server, "tool", tool);
    }

    private String commandEnd(String outcome) {
        return switch (outcome) {
            case SessionWaitStore.MET -> say("sub.command.met");
            case SessionWaitStore.EXPIRED -> say("sub.command.expired");
            case SessionWaitStore.GONE -> say("sub.command.gone");
            default -> say("sub.command.unread");
        };
    }

    /**
     * 할 말이 없다고만 답한 턴 뒤에 에이전트에게 한 번 더 묻는 말. 다시 말이 없으면 사람에게 보일 글을 자료로 싣는다 —
     * {@link #insteadIn} 이 읽는다.
     *
     * @param words      그 턴에 온 말들
     * @param personSaid 그 가운데 사람이 한 말이 있다
     */
    String askAgain(List<String> words, boolean personSaid) {
        List<String> facts = words.stream().flatMap(w -> facts(w).stream()).toList();
        List<String> lines = new ArrayList<>();
        if (personSaid || facts.isEmpty()) {
            lines.add(say("turn.unanswered"));
        }
        lines.addAll(facts);
        return say("sub.again") + "\n\n" + say("sub.again.do") + "\n" + data(String.join("\n", lines));
    }

    String unanswered() {
        return say("turn.unanswered");
    }

    static boolean asksAgain(String text) {
        return headIn(text, "sub.again").isPresent();
    }

    /** {@link #askAgain} 이 실은, 다시 말이 없을 때 보일 글. 그런 말이 없으면 null */
    static String insteadIn(List<String> words) {
        return words.stream().filter(SubSessionMessages::asksAgain).reduce((first, last) -> last)
                .map(text -> text.substring(text.indexOf(DATA_OPEN) + DATA_OPEN.length(), text.indexOf(DATA_CLOSE)).strip())
                .orElse(null);
    }

    // 소식이 말하는 사실을 한 줄씩 — 일의 이름과 상태, 결과의 첫 문장, 결과 파일. 카드가 선 질문과 멈춰 있다는 소식은 그것뿐일 때만 든다.
    private List<String> facts(String text) {
        if (WAITED_HEAD.matcher(text.lines().findFirst().orElse("")).matches()) {
            return waitedFacts(text.lines().toList());
        }
        List<Entries.WorkReport> reports = reportsIn(text);
        if (reports == null) {
            return List.of();
        }
        List<String> firsts = firstSentences(text);
        List<String> told = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (int i = 0; i < reports.size(); i++) {
            Entries.WorkReport report = reports.get(i);
            StringBuilder line = new StringBuilder("- **").append(report.title()).append("** — ")
                    .append(say(STATUSES.getOrDefault(report.status(), "sub.status.failed")));
            if (firsts.get(i) != null) {
                line.append(": ").append(firsts.get(i));
            }
            if (report.files() != null) {
                line.append(" 📎 ").append(String.join(", ", report.files()));
            }
            (List.of("asking", STILL, HELD).contains(report.status()) ? others : told).add(line.toString());
        }
        return told.isEmpty() ? others : told;
    }

    // 기다리던 일의 소식마다 무엇을 기다렸고 어떻게 되었는가.
    private static List<String> waitedFacts(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i + 2 < lines.size(); i++) {
            if (lines.get(i).startsWith("## ") && lines.get(i + 1).equals(DATA_OPEN)) {
                out.add("- " + TurnTexts.line(lines.get(i + 2), FACT_MAX) + " — " + lines.get(i).substring(3));
                i += lines.subList(i, lines.size()).indexOf(DATA_CLOSE);
            }
        }
        return out;
    }

    // 소식마다 답이나 질문의 첫 문장. 없으면 null — 알려 달라고 한 말과 기다리는 것도 자료로 오지만 그 앞에는 그 이름이 선다.
    private static List<String> firstSentences(String text) {
        List<String> out = new ArrayList<>();
        List<String> lines = text.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals(DATA_OPEN)) {
                String before = lines.get(i - 1);
                int end = i + lines.subList(i, lines.size()).indexOf(DATA_CLOSE);
                if (!out.isEmpty() && out.get(out.size() - 1) == null && (before.equals(DATA_CLOSE)
                        || before.startsWith(ITEM_SESSION) || before.startsWith("questionId: "))) {
                    out.set(out.size() - 1, firstSentence(lines.subList(i + 1, end)));
                }
                i = end;
            } else if (ITEM_HEAD.matcher(lines.get(i)).matches() && i + 1 < lines.size()
                    && lines.get(i + 1).startsWith(ITEM_SESSION)) {
                out.add(null);
            }
        }
        return out;
    }

    private static String firstSentence(List<String> lines) {
        return lines.stream().map(l -> l.replaceFirst("^[\\s#>*-]+", "").strip()).filter(l -> !l.isEmpty()).findFirst()
                .map(l -> TurnTexts.line(l.split("(?<=[.!?。])\\s", 2)[0], FACT_MAX)).orElse(null);
    }

    /** 앱이나 기본 채팅이 지은 말의 종류 — {@code brief | relayed | report | waited | again}. 사람이 친 말이면 null. */
    static String originOf(String text) {
        if (text == null) {
            return null;
        }
        if (headIn(text, "sub.brief").isPresent()
                || EARLIER_BRIEF.stream().anyMatch(text::startsWith)) {
            return "brief";
        }
        if (fromDefaultChat(text)) {
            return "relayed";
        }
        if (asksAgain(text)) {
            return "again";
        }
        if (WAITED_HEAD.matcher(text.lines().findFirst().orElse("")).matches()) {
            return "waited";
        }
        return reportsIn(text) == null ? null : "report";
    }

    /** {@link #report} 가 지은 글의 소식들. 그런 글이 아니면 null. */
    static List<Entries.WorkReport> reportsIn(String text) {
        if (text == null || !REPORT_HEAD.matcher(text.lines().findFirst().orElse("")).matches()) {
            return null;
        }
        List<Entries.WorkReport> out = new ArrayList<>();
        List<String> lines = text.lines().toList();
        // 자료 안의 줄은 서브 세션의 글이라 머리로 읽지 않는다 — data() 가 닫는 표시를 깨 두어 안쪽 글이 밖으로 나오지 못한다.
        boolean inData = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (inData || line.equals(DATA_OPEN)) {
                inData = !line.equals(DATA_CLOSE);
                continue;
            }
            Matcher head = ITEM_HEAD.matcher(line);
            if (head.matches() && i + 1 < lines.size() && lines.get(i + 1).startsWith(ITEM_SESSION)) {
                out.add(new Entries.WorkReport(lines.get(i + 1).substring(ITEM_SESSION.length()), head.group(1),
                        statusOf(head.group(2)), null));
                continue;
            }
            String files = headIn(line, "sub.files").map(h -> line.substring(h.length())).orElse(null);
            if (files != null && !out.isEmpty()) {
                Entries.WorkReport last = out.remove(out.size() - 1);
                out.add(new Entries.WorkReport(last.sessionId(), last.title(), last.status(), splitFiles(files)));
            }
        }
        return out.isEmpty() ? null : out;
    }

    // 파일 이름에도 ", " 가 들 수 있다 — 옮긴 파일은 모두 outputs/ 아래라 그 머리 앞에서만 나눈다.
    private static List<String> splitFiles(String files) {
        return List.of(files.split(", (?=" + Pattern.quote(SessionWorkspaceService.OUTPUT_DIR + "/") + ")"));
    }

    private static String statusOf(String shown) {
        return STATUSES.entrySet().stream().filter(e -> Words.every(e.getValue()).contains(shown)).map(Map.Entry::getKey)
                .findFirst().orElse("failed");
    }

    private String status(Item item) {
        return say(STATUSES.getOrDefault(item.question() != null ? "asking" : item.status(), "sub.status.failed"));
    }

    static String data(String text) {
        // 닫는 표시를 본문이 흉내 내 그 뒤를 지시로 읽히게 하지 못하게 깨 둔다.
        String safe = text.strip().replace(DATA_CLOSE, "</session-data >").replace(DATA_OPEN, "<session-data >");
        return DATA_OPEN + "\n" + safe + "\n" + DATA_CLOSE;
    }
}
