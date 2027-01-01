package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.starterquestion.HarvestReport;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 발화 뽑기의 후보 — 검토 목록 읽기, 수확이 확인한 문장을 대기 후보로 더하기, 결정한 후보를 다시 대기로, 승인·거절, 수확이 문장마다 멈춘 자리의 기록과 자동으로 거른 문장의
 * 판정. 어느 것이든 사람이 카드를 눌러야 쓰인다.
 */
@Component
@RequiredArgsConstructor
public class StarterQuestionCandidatesSettingArea implements SettingArea {

    // 검토 목록은 후보의 확인 실행 답(고객 데이터)을 싣는다 — 화면도 읽기부터 Semantic Layer Editor 만 연다.
    private static final Set<QuviRole> EDITORS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));
    private static final String WITHHELD = "The answer of the verify is not known for this person's role, so the "
            + "candidate is neither listed nor decided by them; a Semantic Layer Editor who is also a Universe Admin or "
            + "System Admin can review it.";
    private static final int DECIDED_LIMIT = 30;
    private static final int ANSWER_LIMIT = 500;
    private static final Map<String, Set<String>> FIELDS_OF = Map.of(
            SettingEdit.ADD, Set.of("candidate"),
            SettingEdit.REOPEN, Set.of("comment"),
            SettingEdit.APPROVE, Set.of("checks", "comment"),
            SettingEdit.REJECT, Set.of("checks", "comment"),
            SettingEdit.MARK, Set.of("verdict", "comment"),
            SettingEdit.RECORD_STOPS, Set.of("stops"));
    private static final Set<String> VERDICTS = Set.of("RIGHT", "WRONG");

    private static final Set<String> KINDS = Set.of("SIMPLE", "COMPOUND");
    private static final int MAX_STOPS = 100;
    // 수확이 읽는 문장은 500자까지다 — 고쳐 쓴 문장과 날짜를 바꾼 문장이 그보다 조금 길 수 있다.
    private static final int MAX_STOP_TEXT = 1000;
    private static final Set<String> STOP_KEYS = Set.of("raw", "sentence", "kind", "rewritten", "fate", "score",
            "duplicateOf", "askers", "lastAskedOn", "model");

    private static final Set<String> CANDIDATE_KEYS = Set.of("sentence", "original", "kind", "rewritten", "restsOn",
            "askerUserIds", "authorUserId", "authoredOn", "lastAskedOn", "score", "model", "run");
    private static final Set<String> TURN_KEYS = Set.of("role", "text");
    private static final Set<String> ROLES = Set.of("user", "assistant");
    private static final Set<String> RUN_KEYS = Set.of("sql", "answer", "at", "millis", "tables");
    private static final Set<String> TABLE_KEYS = Set.of("name", "columns", "rowCount");
    private static final int MAX_RESTS_ON = 20;
    private static final int MAX_TURN_TEXT = 300;
    private static final int MAX_ASKERS = 200;
    private static final int MAX_RUN_TEXT = 8000;
    private static final int MAX_RUN_TABLES = 3;
    private static final int MAX_COLUMNS = 100;

    private final StarterQuestionService service;
    private final StarterQuestionAuthoringViewService viewService;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "starterQuestionCandidates";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.STARTER_QUESTIONS;
    }

    @Override
    public String summary() {
        return "The utterance draw's candidates in this Universe: add a sentence a harvest verified as an awaiting "
                + "one, send a decided one back to awaiting, "
                + "approve or reject an awaiting one, record where a harvest's sentences stopped, and mark whether "
                + "leaving a sentence out was right. A decision or a mark is the person's: pass what they said, never "
                + "your own judgement.";
    }

    @Override
    public String screen() {
        return "Starter Questions screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return EDITORS;
    }

    @Override
    public Set<QuviRole> editors() {
        return EDITORS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.REOPEN, SettingEdit.APPROVE, SettingEdit.REJECT, SettingEdit.MARK,
                SettingEdit.RECORD_STOPS);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("comment", "string").note("reopen, approve, reject, mark: optional, why; kept in its "
                        + "history."),
                SettingField.of("checks", "object").note("approve and reject: every one of checks answered \"pass\" "
                        + "or \"fail\"; approve needs all pass, reject at least one fail."),
                SettingField.of("verdict", "string").note("mark only: RIGHT or WRONG — whether leaving the sentence "
                        + "out was right; id is a sentence's from view leftOut."),
                SettingField.of("stops", "array").note("recordStops only, by the harvest Operator, no id: 1 to "
                        + MAX_STOPS + " objects, one per sentence that reached the gates. raw (the sentence before its "
                        + "dates were moved; for a rewritten follow-up, the rewrite), sentence (after they were moved; "
                        + "omit for DATE_DROPPED), kind (SIMPLE or COMPOUND), rewritten (true for a rewritten "
                        + "follow-up), fate (CANDIDATE it passed every gate, LOW_SCORE, POOL_DUPLICATE, DATE_DROPPED, "
                        + "DUPLICATE another of its group went on, VERIFY_FAILED, BUDGET the verify limit or the window, "
                        + "QUEUE_FULL), score (1 to 5), duplicateOf (POOL_DUPLICATE: the pool sentence it repeats), "
                        + "askers, lastAskedOn (YYYY-MM-DD), model (that rated it)."),
                SettingField.of("candidate", "object").note("add only, by the harvest Operator, no id: one sentence "
                        + "that passed the verify. sentence, original (what the person typed, when its dates were moved "
                        + "or it was rewritten), kind (SIMPLE or COMPOUND), rewritten (true for a rewritten follow-up), "
                        + "restsOn (rewritten only: the earlier turns it rests on, 1 to " + MAX_RESTS_ON + " of {role: "
                        + "user or assistant, text: at most " + MAX_TURN_TEXT + " characters}), askerUserIds (the "
                        + "distinct people who asked it), authorUserId (who typed it, one of them), authoredOn (the day "
                        + "they typed it) and lastAskedOn (YYYY-MM-DD), score (1 to 5), model (that rated it), run (the "
                        + "verify: {sql: the SELECT the answer rests on, answer: the final answer, at: when it ran, with "
                        + "offset, such as 2026-12-30T02:10:00+09:00, millis: how long it took, tables: 1 to "
                        + MAX_RUN_TABLES + " of {name, columns, rowCount}, at least one with rows; never rows})."));
    }

    @Override
    public Object read(SettingScope scope) {
        UtteranceReviewDto review = viewService.review(scope.universeId());
        UtteranceReviewDto.Settings settings = review.settings();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checks", UtteranceDrawStore.CHECKS);
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("awaiting", review.awaiting() == null ? null
                : review.awaiting().size() + review.withheld().size());
        if (review.withheld() != null && !review.withheld().isEmpty()) {
            counts.put("awaitingNotShown", review.withheld().size());
            out.put("notShown", WITHHELD);
        }
        counts.put("approved", size(review.approved()));
        counts.put("rejected", size(review.rejected()));
        counts.put("awaitingLimit", settings.queueLimit());
        out.put("counts", counts);
        Map<String, Object> harvest = new LinkedHashMap<>();
        harvest.put("operator", settings.operatorUserId());
        if (settings.operatorRefusal() != null) {
            harvest.put("operatorCannotVerify", settings.operatorRefusal());
        }
        harvest.put("lastCompletedAt", review.lastCompletedAt());
        harvest.put("latest", review.reportUnreadable() ? null : latest(review.report()));
        out.put("harvest", harvest);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (review.awaiting() != null) {
            review.awaiting().forEach(a -> rows.add(awaitingRow(a)));
        }
        decidedRows(rows, review.approved(), "approved");
        decidedRows(rows, review.rejected(), "rejected");
        out.put("candidates", rows);
        out.put("decidedShown", "The " + DECIDED_LIMIT + " latest approved and the " + DECIDED_LIMIT + " latest "
                + "rejected; counts has the totals.");
        out.put("unreadableIsNull", "A null count or list could not be read: it is unknown, not empty.");
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        for (String field : edit.values().keySet()) {
            if (!FIELDS_OF.get(edit.op()).contains(field)) {
                throw SettingRefusal.invalid(edit.op() + " takes " + FIELDS_OF.get(edit.op()) + ", not " + field
                        + ".");
            }
        }
        UtteranceReviewDto review = viewService.review(scope.universeId());
        if (SettingEdit.MARK.equals(edit.op())) {
            return planMark(edit, review);
        }
        if (SettingEdit.RECORD_STOPS.equals(edit.op())) {
            return planStops(scope, edit, review);
        }
        if (SettingEdit.ADD.equals(edit.op())) {
            return planAdd(scope, edit, review);
        }
        if (edit.id() == null || edit.id().isBlank()) {
            throw SettingRefusal.missing(edit.op() + " takes the id of a candidate from ReadStarterQuestions area " + name()
                    + ".");
        }
        if (review.awaiting() == null || review.approved() == null || review.rejected() == null) {
            throw SettingRefusal.invalid("The candidates of this Universe cannot be read now, so none can be "
                    + "decided or reopened — nothing was changed.");
        }
        requireExcludedUsersRead(review);
        String id = edit.id();
        if (review.withheld().contains(id)) {
            throw SettingRefusal.invalid("Candidate " + id + " is awaiting. " + WITHHELD);
        }
        UtteranceReviewDto.Awaiting awaiting = review.awaiting().stream().filter(a -> id.equals(a.id())).findFirst()
                .orElse(null);
        UtteranceReviewDto.Decided approved = find(review.approved(), id);
        UtteranceReviewDto.Decided rejected = find(review.rejected(), id);
        if (awaiting == null && approved == null && rejected == null) {
            throw SettingRefusal.notFound("candidate", id);
        }
        boolean deciding = SettingEdit.APPROVE.equals(edit.op()) || SettingEdit.REJECT.equals(edit.op());
        if (deciding) {
            return planDecide(edit, awaiting, approved != null ? approved : rejected);
        }
        if (awaiting != null) {
            throw SettingRefusal.invalid("Candidate " + id + " is still awaiting; reopen is for an approved or "
                    + "rejected one. A person approves or rejects it on the " + screen() + ".");
        }
        UtteranceReviewDto.Decided d = approved != null ? approved : rejected;
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(state(approved != null ? "approved" : "rejected", "awaiting"));
        addComment(changes, comment(edit));
        return SettingPlan.of(quoted(d.sentence()), changes)
                .effect(Said.all(Said.of("effect.starterQuestionCandidates.reopen"),
                        approved == null ? null : Said.of("effect.starterQuestionCandidates.reopenApproved")));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        plan(scope, edit);
        Map<String, Object> out = new LinkedHashMap<>();
        switch (edit.op()) {
            case SettingEdit.ADD -> {
                out.put("id", service.addCandidate(universeId, verified(edit)));
                out.put("state", "awaiting");
            }
            case SettingEdit.APPROVE, SettingEdit.REJECT -> {
                boolean approve = SettingEdit.APPROVE.equals(edit.op());
                service.decideCandidate(universeId, edit.id(), approve, checks(edit), comment(edit));
                out.put("id", edit.id());
                out.put("state", approve ? "approved" : "rejected");
            }
            case SettingEdit.MARK -> {
                service.evaluateJudgement(universeId, edit.id(), verdict(edit), comment(edit));
                out.put("id", edit.id());
                out.put("verdict", verdict(edit));
            }
            case SettingEdit.RECORD_STOPS -> {
                List<StarterQuestionService.HarvestStop> stops = stops(edit);
                service.recordHarvestStops(universeId, stops);
                out.put("recorded", stops.size());
            }
            default -> {
                service.reconsiderCandidate(universeId, edit.id(), comment(edit));
                out.put("id", edit.id());
                out.put("state", "awaiting");
            }
        }
        return out;
    }

    // 화면의 [승인]·[거절]과 같은 규칙 — 일곱 점검이 모두 답해졌고, 승인은 모두 통과, 거절은 하나 이상 걸림. service 가 다시 잰다.
    private SettingPlan planDecide(SettingEdit edit, UtteranceReviewDto.Awaiting awaiting,
                                   UtteranceReviewDto.Decided decided) {
        if (awaiting == null) {
            throw SettingRefusal.invalid("Candidate " + edit.id() + " is already " + (decided != null
                    && decided.by() != null ? "decided by " + decided.by() : "decided") + "; reopen it first to decide "
                    + "again.");
        }
        Map<String, String> checks = checks(edit);
        List<String> failed = UtteranceDrawStore.CHECKS.stream().filter(k -> "fail".equals(checks.get(k))).toList();
        boolean approve = SettingEdit.APPROVE.equals(edit.op());
        if (approve && !failed.isEmpty()) {
            throw SettingRefusal.invalid("approve needs every check to pass; failed: " + failed + ".");
        }
        if (!approve && failed.isEmpty()) {
            throw SettingRefusal.invalid("reject needs at least one check to fail.");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(state("awaiting", approve ? "approved" : "rejected"));
        if (!failed.isEmpty()) {
            changes.add(ConfirmRequiredData.Change.of("failedChecks", null,
                    failed.stream().map(k -> CardValue.code("failedChecks", k)).toList()));
        }
        addComment(changes, comment(edit));
        return SettingPlan.of(quoted(awaiting.sentence()), changes)
                .effect(Said.of(approve ? "effect.starterQuestionCandidates.approve"
                        : "effect.starterQuestionCandidates.reject"));
    }

    private SettingPlan planMark(SettingEdit edit, UtteranceReviewDto review) {
        if (edit.id() == null || edit.id().isBlank()) {
            throw SettingRefusal.missing("mark takes the id of a sentence left out before review.");
        }
        if (review.filtered() == null) {
            throw SettingRefusal.invalid("The sentences left out in this Universe cannot be read now — nothing was "
                    + "changed.");
        }
        UtteranceReviewDto.Filtered f = review.filtered().stream().filter(x -> edit.id().equals(x.id())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("sentence left out", edit.id()));
        String verdict = verdict(edit);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.of("verdict", null, CardValue.code("leftOutVerdict", verdict)));
        addComment(changes, comment(edit));
        return SettingPlan.of(quoted(f.sentence()), changes).effect(Said.of("effect.starterQuestionCandidates.mark"));
    }

    // 카드에는 물은 사람의 수만 싣는다 — 검토하는 사람에게 누가 쳤는지 보이지 않는다(SQ-I40).
    private SettingPlan planAdd(SettingScope scope, SettingEdit edit, UtteranceReviewDto review) {
        requireOperator(scope, review, "adds a candidate");
        if (review.settings().operatorRefusal() != null) {
            throw SettingRefusal.invalid("The harvest Operator can no longer verify ("
                    + review.settings().operatorRefusal() + "), so no candidate is added.");
        }
        if (review.awaiting() == null) {
            throw SettingRefusal.invalid("The candidates of this Universe cannot be read now — nothing was changed.");
        }
        requireExcludedUsersRead(review);
        StarterQuestionService.VerifiedSentence v = service.withoutExcludedAskers(scope.universeId(), verified(edit));
        service.requireAddable(scope.universeId(), v.sentence());
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(state(null, "awaiting"));
        if (v.original() != null) {
            changes.add(ConfirmRequiredData.Change.of(v.rewritten() ? "rewrittenFrom" : "redatedFrom", null,
                    v.original()));
        }
        v.conversation().forEach(t -> changes.add(ConfirmRequiredData.Change.of("restsOn", null,
                CardValue.word("value.conversationTurn", "role", CardValue.code("turnRole", t.role()).said(), "text",
                        t.text()))));
        changes.add(ConfirmRequiredData.Change.of("askers", null, v.askerUserIds().size()));
        changes.add(ConfirmRequiredData.Change.of("score", null, v.judged().score()));
        UtteranceDrawStore.Run run = v.run();
        changes.add(ConfirmRequiredData.Change.of("answer", null, run.operatorAnswer()));
        changes.add(ConfirmRequiredData.Change.of("sql", null, run.sql()));
        run.tables().forEach(t -> changes.add(ConfirmRequiredData.Change.of("table", null,
                CardValue.word("value.tableRows", "name", t.name(), "n", t.rowCount()))));
        return SettingPlan.of(quoted(v.sentence()), changes).effect(Said.of("effect.starterQuestionCandidates.add"));
    }

    // 제외한 사람을 모르면 물은 사람 수를 셀 수 없다 — 후보와 결정은 그 수를 함께 남긴다.
    private static void requireExcludedUsersRead(UtteranceReviewDto review) {
        if (review.settings().excludedUsers() == null) {
            throw SettingRefusal.invalid("The excluded users of this Universe cannot be read now, so the people who "
                    + "asked cannot be counted — nothing was changed.");
        }
    }

    private static StarterQuestionService.VerifiedSentence verified(SettingEdit edit) {
        String at = "candidate";
        if (edit.value(at) == null) {
            throw SettingRefusal.missing("candidate is required: the sentence that passed the verify, with its evidence.");
        }
        Map<?, ?> m = object(at, edit.value(at), CANDIDATE_KEYS);
        String sentence = text(at, m, "sentence", true);
        String kind = kind(at, m);
        boolean rewritten = flag(at, m, "rewritten");
        String original = text(at, m, "original", rewritten);
        List<UtteranceDrawStore.ConversationTurn> restsOn = new ArrayList<>();
        if (rewritten || m.get("restsOn") != null) {
            if (!rewritten) {
                throw SettingRefusal.invalid(at + ".restsOn goes only with rewritten true.");
            }
            List<?> given = list(at, m, "restsOn", MAX_RESTS_ON);
            for (int i = 0; i < given.size(); i++) {
                String turnAt = at + ".restsOn[" + i + "]";
                Map<?, ?> turn = object(turnAt, given.get(i), TURN_KEYS);
                String role = text(turnAt, turn, "role", true);
                if (!ROLES.contains(role)) {
                    throw SettingRefusal.invalid(turnAt + ".role is user or assistant.");
                }
                restsOn.add(new UtteranceDrawStore.ConversationTurn(role,
                        text(turnAt, turn, "text", true, MAX_TURN_TEXT)));
            }
        }
        List<String> askers = texts(at, m, "askerUserIds", MAX_ASKERS).stream().distinct().toList();
        String author = text(at, m, "authorUserId", true);
        if (!askers.contains(author)) {
            throw SettingRefusal.invalid(at + ".authorUserId is one of askerUserIds.");
        }
        return new StarterQuestionService.VerifiedSentence(UtteranceDrawStore.Kind.valueOf(kind), sentence,
                sentence.equals(original) ? null : original, rewritten, restsOn, askers, author,
                day(at, m, "authoredOn"), day(at, m, "lastAskedOn"), new UtteranceDrawStore.Judgement(score(at, m), null,
                null, text(at, m, "model", false), "GENERATION"), run(at + ".run", m.get("run")));
    }

    private static UtteranceDrawStore.Run run(String at, Object given) {
        if (given == null) {
            throw SettingRefusal.missing(at + " is required: no candidate is put to a person without the answer of its "
                    + "verify.");
        }
        Map<?, ?> m = object(at, given, RUN_KEYS);
        String sql = text(at, m, "sql", true, MAX_RUN_TEXT);
        String answer = text(at, m, "answer", true, MAX_RUN_TEXT);
        LocalDateTime ranAt;
        try {
            ranAt = OffsetDateTime.parse(text(at, m, "at", true)).atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
        } catch (DateTimeParseException e) {
            throw SettingRefusal.invalid(at + ".at is a time with offset, such as 2026-12-30T02:10:00+09:00.");
        }
        int millis = whole(at, m, "millis");
        if (millis < 0) {
            throw SettingRefusal.invalid(at + ".millis is 0 or more.");
        }
        List<?> rests = list(at, m, "tables", MAX_RUN_TABLES);
        List<UtteranceDrawStore.RunTable> tables = new ArrayList<>();
        for (int i = 0; i < rests.size(); i++) {
            String tableAt = at + ".tables[" + i + "]";
            Map<?, ?> table = object(tableAt, rests.get(i), TABLE_KEYS);
            int rows = whole(tableAt, table, "rowCount");
            if (rows < 0) {
                throw SettingRefusal.invalid(tableAt + ".rowCount is 0 or more.");
            }
            tables.add(new UtteranceDrawStore.RunTable(text(tableAt, table, "name", true),
                    texts(tableAt, table, "columns", MAX_COLUMNS), rows, null, null));
        }
        if (tables.stream().noneMatch(t -> t.rowCount() > 0)) {
            throw SettingRefusal.invalid(at + ".tables has no table with rows: a verify passes only with rows.");
        }
        // 답변은 Operator 가 받은 대로다 — 운영자가 받은 답변에는 customer 에게 가리는 값이 있을 수 있어 그때 customer 쪽은 모른다.
        return new UtteranceDrawStore.Run(null, ranAt, millis, answer, MaskingViewer.currentIsOperator() ? null : answer,
                tables, sql);
    }

    // 수확은 그것을 돌리기로 한 Operator 의 일이다 — 다른 사람의 줄이 섞이면 판정이 사람과 맞은 정도가 흐려진다.
    private static void requireOperator(SettingScope scope, UtteranceReviewDto review, String does) {
        String operator = review.settings().operatorUserId();
        if (operator == null || !operator.equals(scope.userId())) {
            throw SettingRefusal.invalid("Only the harvest Operator " + does + "; "
                    + (operator == null ? "this Universe has none, or it cannot be read now" : "it is " + operator)
                    + ". Nothing was changed.");
        }
    }

    private static SettingPlan planStops(SettingScope scope, SettingEdit edit, UtteranceReviewDto review) {
        requireOperator(scope, review, "records a harvest");
        if (review.filtered() == null) {
            throw SettingRefusal.invalid("The sentences left out in this Universe cannot be read now — nothing was "
                    + "changed.");
        }
        List<StarterQuestionService.HarvestStop> stops = stops(edit);
        List<ConfirmRequiredData.Change> changes = stops.stream()
                .map(s -> ConfirmRequiredData.Change.named(Said.data(s.sentence() == null ? s.raw() : s.sentence()),
                        null, stopped(s))).toList();
        return SettingPlan.of(Said.of("target.starterQuestionStops", "n", stops.size()), changes)
                .effect(Said.of("effect.starterQuestionCandidates.recordStops"));
    }

    private static CardValue stopped(StarterQuestionService.HarvestStop s) {
        Said fate = Said.of("value.harvestFate." + s.fate());
        String duplicateOf = s.judged().duplicateOf();
        return duplicateOf == null ? CardValue.word("value.harvestStop", "fate", fate, "score", s.judged().score())
                : CardValue.word("value.harvestStop.duplicate", "fate", fate, "score", s.judged().score(),
                        "sentence", duplicateOf);
    }

    private static List<StarterQuestionService.HarvestStop> stops(SettingEdit edit) {
        if (!(edit.value("stops") instanceof List<?> given) || given.isEmpty() || given.size() > MAX_STOPS) {
            throw SettingRefusal.missing("stops is required: 1 to " + MAX_STOPS + " objects, one per sentence that "
                    + "reached the gates.");
        }
        List<StarterQuestionService.HarvestStop> out = new ArrayList<>();
        for (int i = 0; i < given.size(); i++) {
            out.add(stop("stops[" + i + "]", given.get(i)));
        }
        return out;
    }

    private static StarterQuestionService.HarvestStop stop(String at, Object given) {
        Map<?, ?> m = object(at, given, STOP_KEYS);
        String fate = text(at, m, "fate", true);
        if (!HarvestReport.LEDGER_FATES.contains(fate)) {
            throw SettingRefusal.invalid(at + ".fate is one of " + HarvestReport.LEDGER_FATES.stream().sorted().toList()
                    + ".");
        }
        String kind = kind(at, m);
        int score = score(at, m);
        int askers = whole(at, m, "askers");
        if (askers < 1) {
            throw SettingRefusal.invalid(at + ".askers is 1 or more.");
        }
        boolean rewritten = flag(at, m, "rewritten");
        String sentence = text(at, m, "sentence", !"DATE_DROPPED".equals(fate));
        String duplicateOf = text(at, m, "duplicateOf", "POOL_DUPLICATE".equals(fate));
        LocalDate lastAskedOn = day(at, m, "lastAskedOn");
        return new StarterQuestionService.HarvestStop(UtteranceDrawStore.Kind.valueOf(kind), text(at, m, "raw", true),
                sentence, rewritten, fate, new UtteranceDrawStore.Judgement(score,
                duplicateOf, null, text(at, m, "model", false), "GENERATION"), askers, lastAskedOn);
    }

    private static Map<?, ?> object(String at, Object given, Set<String> keys) {
        if (!(given instanceof Map<?, ?> m)) {
            throw SettingRefusal.invalid(at + " must be an object.");
        }
        for (Object key : m.keySet()) {
            if (!keys.contains(String.valueOf(key))) {
                throw SettingRefusal.invalid(at + " takes " + keys.stream().sorted().toList() + ", not " + key + ".");
            }
        }
        return m;
    }

    private static List<?> list(String at, Map<?, ?> m, String key, int max) {
        if (!(m.get(key) instanceof List<?> l) || l.isEmpty() || l.size() > max) {
            throw SettingRefusal.invalid(at + "." + key + " is a list of 1 to " + max + ".");
        }
        return l;
    }

    private static List<String> texts(String at, Map<?, ?> m, String key, int max) {
        List<String> out = new ArrayList<>();
        for (Object v : list(at, m, key, max)) {
            if (!(v instanceof String s) || s.isBlank() || s.length() > MAX_STOP_TEXT) {
                throw SettingRefusal.invalid(at + "." + key + " holds texts of at most " + MAX_STOP_TEXT
                        + " characters.");
            }
            out.add(s.strip());
        }
        return out;
    }

    private static String kind(String at, Map<?, ?> m) {
        String kind = text(at, m, "kind", true);
        if (!KINDS.contains(kind)) {
            throw SettingRefusal.invalid(at + ".kind is SIMPLE or COMPOUND.");
        }
        return kind;
    }

    private static int score(String at, Map<?, ?> m) {
        int score = whole(at, m, "score");
        if (score < 1 || score > 5) {
            throw SettingRefusal.invalid(at + ".score is 1 to 5.");
        }
        return score;
    }

    private static boolean flag(String at, Map<?, ?> m, String key) {
        if (m.get(key) != null && !(m.get(key) instanceof Boolean)) {
            throw SettingRefusal.invalid(at + "." + key + " is true or false.");
        }
        return Boolean.TRUE.equals(m.get(key));
    }

    private static LocalDate day(String at, Map<?, ?> m, String key) {
        try {
            return LocalDate.parse(text(at, m, key, true));
        } catch (DateTimeParseException e) {
            throw SettingRefusal.invalid(at + "." + key + " is a date (YYYY-MM-DD).");
        }
    }

    private static String text(String at, Map<?, ?> m, String key, boolean required) {
        return text(at, m, key, required, MAX_STOP_TEXT);
    }

    private static String text(String at, Map<?, ?> m, String key, boolean required, int max) {
        Object v = m.get(key);
        if (v == null || v instanceof String s && s.isBlank()) {
            if (required) {
                throw SettingRefusal.missing(at + "." + key + " is required.");
            }
            return null;
        }
        if (!(v instanceof String s) || s.length() > max) {
            throw SettingRefusal.invalid(at + "." + key + " is text of at most " + max + " characters.");
        }
        return s.strip();
    }

    private static int whole(String at, Map<?, ?> m, String key) {
        if (!(m.get(key) instanceof Integer n)) {
            throw SettingRefusal.invalid(at + "." + key + " must be a whole number.");
        }
        return n;
    }

    private static Map<String, String> checks(SettingEdit edit) {
        if (!(edit.value("checks") instanceof Map<?, ?> given)) {
            throw SettingRefusal.missing("checks is required: every one of " + UtteranceDrawStore.CHECKS
                    + " answered \"pass\" or \"fail\".");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : UtteranceDrawStore.CHECKS) {
            Object v = given.get(key);
            if (!"pass".equals(v) && !"fail".equals(v)) {
                throw SettingRefusal.invalid("checks." + key + " must be \"pass\" or \"fail\"; every one of "
                        + UtteranceDrawStore.CHECKS + " is answered.");
            }
            out.put(key, (String) v);
        }
        return out;
    }

    private static String verdict(SettingEdit edit) {
        Object v = edit.value("verdict");
        if (!(v instanceof String s) || !VERDICTS.contains(s)) {
            throw SettingRefusal.invalid("verdict is RIGHT or WRONG.");
        }
        return s;
    }

    private static String comment(SettingEdit edit) {
        String c = edit.text("comment");
        return c == null || c.isBlank() ? null : c.strip();
    }

    private static void addComment(List<ConfirmRequiredData.Change> changes, String comment) {
        if (comment != null) {
            changes.add(ConfirmRequiredData.Change.of("comment", null, comment));
        }
    }

    private static ConfirmRequiredData.Change state(String from, String to) {
        return ConfirmRequiredData.Change.of("state", CardValue.code("candidateState", from),
                CardValue.code("candidateState", to));
    }

    private static UtteranceReviewDto.Decided find(List<UtteranceReviewDto.Decided> list, String id) {
        return list.stream().filter(d -> id.equals(d.id())).findFirst().orElse(null);
    }

    private static Integer size(List<?> list) {
        return list == null ? null : list.size();
    }

    private static Map<String, Object> latest(StarterQuestionBoardDto.Report r) {
        if (r == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", r.at());
        m.put("dryRun", r.dryRun());
        m.put("status", r.status());
        if (r.reason() != null) {
            m.put("reason", r.reason());
        }
        return m;
    }

    private static Map<String, Object> awaitingRow(UtteranceReviewDto.Awaiting a) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", a.id());
        row.put("state", "awaiting");
        row.put("kind", a.kind());
        row.put("sentence", a.sentence());
        if (a.original() != null) {
            row.put(a.rewritten() ? "rewrittenFrom" : "redatedFrom", a.original());
        }
        if (a.rewritten()) {
            row.put("rewrittenFollowUp", true);
            row.put("restsOn", a.conversation());
        }
        row.put("askers", a.askers());
        row.put("lastAskedOn", a.lastAskedOn());
        row.put("score", a.score());
        if (a.run() != null) {
            Map<String, Object> run = new LinkedHashMap<>();
            run.put("at", a.run().at());
            run.put("millis", a.run().millis());
            String answer = a.run().answer();
            run.put("answer", answer == null || answer.length() <= ANSWER_LIMIT ? answer
                    : answer.substring(0, ANSWER_LIMIT) + "… (cut; the screen shows it whole)");
            if (a.run().sql() != null) {
                run.put("sql", a.run().sql());
            }
            run.put("tables", a.run().tables().stream().map(t -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", t.name());
                m.put("columns", t.columns());
                m.put("rowCount", t.rowCount());
                return m;
            }).toList());
            row.put("run", run);
        }
        return row;
    }

    private static void decidedRows(List<Map<String, Object>> rows, List<UtteranceReviewDto.Decided> list,
                                    String state) {
        if (list == null) {
            return;
        }
        list.stream()
                .sorted(Comparator.comparing(UtteranceReviewDto.Decided::at,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(DECIDED_LIMIT)
                .forEach(d -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", d.id());
                    row.put("state", state);
                    row.put("kind", d.kind());
                    row.put("sentence", d.sentence());
                    row.put("decidedBy", d.by());
                    row.put("decidedAt", d.at());
                    if (!d.failedChecks().isEmpty()) {
                        row.put("failedChecks", d.failedChecks());
                    }
                    if (d.comment() != null) {
                        row.put("comment", d.comment());
                    }
                    rows.add(row);
                });
    }

    private static String quoted(String sentence) {
        return "\"" + sentence + "\"";
    }
}
