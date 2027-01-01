package com.daquv.quviagent.relay;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.adapter.event.Entry;

/**
 * 확인 카드가 사람에게 보이는 글 — 이 agent 가 선언한다. 모델이 쓴 설명은 들어가지 않는다.
 *
 * <p>불변식: {@code secretFields} 는 이름뿐이다 — 값은 결정과 함께 {@link CardSecrets} 로만 오고 이 카드·스트림·감사에 실리지 않는다.
 *
 * @param summary      첫 줄은 누르면 되는 일 한 문장, 뒤는 함께 읽을 줄 — 그 사람의 화면 언어다
 * @param changes      바뀌는 항목의 지금 값과 새 값. 비밀 항목은 값 대신 표지를 싣는다
 * @param warning      누르기 전에 읽어야 할 한 줄. 없으면 null
 * @param secretFields 사람이 카드 안에서 쳐 넣을 비밀 칸의 이름. 이 칸이 다 차기 전에는 승인이 받아들여지지 않는다
 * @param issues       쓰기가 만들어 낼 값의 이름(비밀번호·코드). 값은 승인 요청의 답으로 그 사람에게만 간다
 * @param form         사람이 카드에서 채울 칸 — 서버가 낸 form 의 {@code properties}·{@code required}({@link ConfirmForm}). 없으면 빈 맵
 * @param message      방에 보낼 메시지 — 사람은 본문을 고쳐서 승인할 수 있다. 메시지 카드가 아니면 null
 * @param page         사람이 비밀을 치고 정하는 quring 의 페이지(경로와 query). 쓰기는 그 페이지가 하고 이 카드의 승인은 "거기서 정했다"이다.
 *                     그런 카드가 아니면 null
 * @param preview      카드에 함께 설 화면을 받을 자리. 없으면 null
 * @param arguments    부를 도구의 인자, 하나에 한 줄({@link CallLines#arguments}). 줄이지 않은 전부다. 서버가 미리보기를 밝힌 도구면 그 답의
 *                     칸이 앞에 선다
 * @param edits        사람이 카드에서 바꿀 수 있는 값. 없으면 null
 * @param sections     바뀌는 칸은 아니지만 알고 눌러야 하는 것. 접히지 않는다
 * @param source       묻는 서버의 등록된 이름과 host — 서버의 글이 아니라 quring 이 단다. 이 agent 의 쓰기면 null
 * @param secretNames  비밀 칸 이름 → 사람이 읽는 이름
 */
public record ConfirmCard(List<String> summary, List<Change> changes, String warning, List<String> secretFields,
                          List<String> issues, Map<String, Object> form, Entry.Confirmation.Message message,
                          String page, Entry.Confirmation.Preview preview, List<String> arguments, CardEdits edits,
                          List<Entry.Confirmation.Section> sections, String source, Map<String, String> secretNames) {

    /**
     * @param target  저장된 칸 이름 — 고칠 칸을 이것으로 찾는다. {@code from}·{@code to} 는 저장된 그대로의 값이다
     * @param picture 그림을 바꾸는 항목이면 그 그림들. 아니면 null
     * @param edit    사람이 카드에서 새 값을 고칠 수 있으면 그 입력칸의 틀({@link ConfirmForm} 의 칸 하나와 같은 모양). 아니면 null
     * @param shown   사람이 읽는 이름과 값
     * @param kept    바뀌지 않는 항목 — 화면이 접는다
     */
    public record Change(String target, String from, String to, Entry.Confirmation.Picture picture,
                         Map<String, Object> edit, Entry.Confirmation.Shown shown, boolean kept) {

        /** @param name 사람이 읽는 항목 이름 */
        public static Change of(String target, String name, CardValue from, CardValue to) {
            return new Change(target, from.raw(), to.raw(), null, null, new Entry.Confirmation.Shown(name, from.said(), to.said(),
                    from.coded() ? from.raw() : null, to.coded() ? to.raw() : null), false);
        }

        public Change withPicture(Entry.Confirmation.Picture there) {
            return new Change(target, from, to, there, edit, shown, kept);
        }

        public Change withEdit(Map<String, Object> input) {
            return new Change(target, from, to, picture, input, shown, kept);
        }

        public Change unchanged() {
            return new Change(target, from, to, picture, edit, shown, true);
        }
    }

    public ConfirmCard {
        summary = summary == null ? List.of() : List.copyOf(summary);
        changes = changes == null ? List.of() : List.copyOf(changes);
        secretFields = secretFields == null ? List.of() : List.copyOf(secretFields);
        issues = issues == null ? List.of() : List.copyOf(issues);
        form = form == null ? Map.of() : form;
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
        sections = sections == null ? List.of() : List.copyOf(sections);
        secretNames = secretNames == null ? Map.of() : secretNames;
    }

    private ConfirmCard(List<String> summary, List<Change> changes, String warning, List<String> secretFields,
                        List<String> issues, Map<String, Object> form, Entry.Confirmation.Message message, String page,
                        Entry.Confirmation.Preview preview, List<String> arguments, CardEdits edits) {
        this(summary, changes, warning, secretFields, issues, form, message, page, preview, arguments, edits, null, null, null);
    }

    public ConfirmCard(List<String> summary, List<Change> changes, String warning, List<String> secretFields,
                       List<String> issues) {
        this(summary, changes, warning, secretFields, issues, Map.of(), null, null, null, null, null);
    }

    public ConfirmCard(List<String> summary, List<Change> changes, String warning, List<String> secretFields) {
        this(summary, changes, warning, secretFields, List.of());
    }

    public static ConfirmCard lines(List<String> summary) {
        return new ConfirmCard(summary, List.of(), null, List.of(), List.of());
    }

    /** quring 이 부르기 전에 묻는 카드 — 왜 묻는지와, 실제로 나갈 인자 전부. */
    public static ConfirmCard call(List<String> summary, Map<String, Object> arguments) {
        return new ConfirmCard(summary, List.of(), null, List.of(), List.of(), Map.of(), null, null, null,
                CallLines.arguments(arguments), null);
    }

    /** @param shown 서버가 미리보기로 답한 것. 인자보다 앞에 선다 — 화면은 앞의 여덟 줄만 펴 둔다. 같은 줄은 한 번만 적는다 */
    static ConfirmCard call(List<String> summary, List<String> shown, Map<String, Object> arguments) {
        Set<String> lines = new LinkedHashSet<>(shown);
        lines.addAll(CallLines.arguments(arguments));
        return new ConfirmCard(summary, List.of(), null, List.of(), List.of(), Map.of(), null, null, null,
                List.copyOf(lines), null);
    }

    public static ConfirmCard message(List<String> summary, Entry.Confirmation.Message message) {
        return new ConfirmCard(summary, List.of(), null, List.of(), List.of(), Map.of(), message, null, null, null, null);
    }

    ConfirmCard withMessage(Entry.Confirmation.Message newMessage) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, newMessage, page, preview,
                arguments, edits, sections, source, secretNames);
    }

    public ConfirmCard withPreview(Entry.Confirmation.Preview newPreview) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, page, newPreview,
                arguments, edits, sections, source, secretNames);
    }

    public ConfirmCard withEdits(CardEdits newEdits) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, page, preview,
                arguments, newEdits, sections, source, secretNames);
    }

    ConfirmCard withChanges(List<Change> newChanges) {
        return new ConfirmCard(summary, newChanges, warning, secretFields, issues, form, message, page, preview,
                arguments, edits, sections, source, secretNames);
    }

    /** 서버가 낸 카드의 표와 함께 읽을 것 — 단추·칸은 이 카드의 것이 남는다. */
    ConfirmCard withServerCard(ServerCard card) {
        return new ConfirmCard(card.lines(), card.changes(), card.warning(), secretFields, issues, form, message, page, preview,
                arguments, edits, card.sections(), source, secretNames);
    }

    /** 서버가 승인·거절보다 많은 것을 물을 때 사람이 채울 칸. */
    ConfirmCard withForm(Map<String, Object> newForm) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, newForm, message, page, preview, arguments, edits,
                sections, source, secretNames);
    }

    /** 사람이 정하러 갈 페이지. */
    ConfirmCard withPage(String newPage) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, newPage, preview, arguments, edits,
                sections, source, secretNames);
    }

    public ConfirmCard withSource(String newSource) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, page, preview, arguments, edits,
                sections, newSource, secretNames);
    }

    public ConfirmCard withSections(List<Entry.Confirmation.Section> newSections) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, page, preview, arguments, edits,
                newSections, source, secretNames);
    }

    public ConfirmCard withSecretNames(Map<String, String> names) {
        return new ConfirmCard(summary, changes, warning, secretFields, issues, form, message, page, preview, arguments, edits,
                sections, source, names);
    }

    /** 결정이 일으킬 감사·크기 계산에 쓰는 글의 바이트 수. */
    int textBytes() {
        int bytes = summary.stream().mapToInt(ConfirmCard::utf8).sum();
        bytes += arguments.stream().mapToInt(ConfirmCard::utf8).sum();
        for (Change c : changes) {
            bytes += utf8(c.target()) + utf8(c.from()) + utf8(c.to());
            bytes += c.shown() == null ? 0 : utf8(c.shown().name()) + utf8(c.shown().from()) + utf8(c.shown().to());
        }
        for (Entry.Confirmation.Section section : sections) {
            bytes += utf8(section.name()) + utf8(section.text()) + section.items().stream().mapToInt(ConfirmCard::utf8).sum();
        }
        return bytes + utf8(warning) + (message == null ? 0 : utf8(message.text()));
    }

    private static int utf8(String s) {
        return s == null ? 0 : s.getBytes(StandardCharsets.UTF_8).length;
    }
}
