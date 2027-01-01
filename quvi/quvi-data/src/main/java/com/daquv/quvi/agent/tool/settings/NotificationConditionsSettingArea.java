package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.notification.NotificationConditionCheck;
import com.daquv.quvi.dto.notification.NotificationConditionRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationConditionRunner;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Notifications 화면의 받는 곳 SQL 조건 — 새로 걸기·고치기·빼기는 요청이고, 요청하지 않은 Universe Admin 의 승인으로만 쓰인다.
 * 행 id 는 조건 id 다. 승인·반려는 읽은 요청의 {@code requestedAt} 에 묶는다 — 카드가 보인 SQL 과 누를 때의 요청이 달라지면 거절된다.
 *
 * <p>카드를 세우는 것만으로는 고객 DB 에 SQL 이 돌지 않는다 — 요청은 누를 때 service 가 요청한 사람으로 한 번 돌려 본다. 조건 시험은
 * 따로 선 읽기({@link #test})로, 화면의 [시험] 처럼 부르는 사람으로 돌려 맞는지와 행 수만 보인다.
 */
@Component
@RequiredArgsConstructor
public class NotificationConditionsSettingArea implements SettingArea {

    static final String NAME = "notificationConditions";
    private static final String CONDITION = "condition";
    private static final int MAX_CONDITIONS = 10;
    private static final int MAX_CONDITION_NAME = 80;
    private static final Set<String> REQUEST_FIELDS = Set.of("name", "sql", "universeSourceId");

    private final NotificationSettingsService service;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "SQL conditions on Notification recipients: add, update and delete are requests that a Universe Admin "
                + "other than the requester approves or rejects";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE, SettingEdit.APPROVE, SettingEdit.REJECT);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("recipientId", "string").requiredOnAdd()
                        .note("add only: a recipient id from ReadQuFeed area notificationRecipients"),
                SettingField.of("name", "string").requiredOnAdd()
                        .note("at most " + MAX_CONDITION_NAME + " characters; on update a whole new definition is "
                                + "requested, and a field left out keeps the approved one's value"),
                SettingField.of("sql", "string").requiredOnAdd()
                        .note("a single SELECT; the condition is met when it returns a row. On press it runs once as "
                                + "the requester and no request is made if it does not run"),
                SettingField.of("universeSourceId", "integer")
                        .note("the DB Source binding the SQL runs on, from sources in this area's read; may be left "
                                + "out only when the Universe holds exactly one"),
                SettingField.of("requestedAt", "string")
                        .note("approve and reject only, required there: pending.requestedAt from this area's read, "
                                + "binding the judgment to the request you read"));
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(CONDITION, "Runs a condition's SQL (id = a condition id) once on the customer DB as you and "
                + "reports only whether it is met and how many rows came back, or why it could not run. The approved "
                + "SQL by default; values {\"pending\": true} runs the SQL of its pending request instead.");
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!CONDITION.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        SettingEdit edit = new SettingEdit(test, id, values);
        for (String field : values.keySet()) {
            if (!"pending".equals(field)) {
                throw SettingRefusal.invalid("test " + CONDITION + " takes only pending (true or false), not " + field
                        + "; it runs a stored condition's SQL.");
            }
        }
        boolean pending = Boolean.TRUE.equals(NotificationAreaValues.bool(edit, "pending"));
        Found f = find(service.view(scope.userId()), id);
        NotificationSettings.Condition c = f.condition();
        if (pending && (c.getPending() == null || c.getPending().getChange() == NotificationSettings.Change.DELETE)) {
            throw SettingRefusal.invalid("This condition has no requested SQL to test; leave pending out to test the "
                    + "approved SQL.");
        }
        if (!pending && c.getActive() == null) {
            throw SettingRefusal.invalid("This condition is not approved yet; pass pending true to test its requested "
                    + "SQL.");
        }
        NotificationConditionCheck check = service.testCondition(scope.userId(), f.recipient().getId(), id, pending);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("condition", f.recipient().getName() + " / " + conditionName(c));
        out.put("tested", pending ? "pending request" : "approved");
        if (check.error() != null) {
            out.put("ran", false);
            out.put("failure", check.error());
        } else {
            out.put("ran", true);
            out.put("met", check.met());
            out.put("rows", check.rows());
            // 소스가 앞 행만 돌려준 결과의 행 수는 받은 행까지다 — 그대로 두면 하한을 전체 행 수로 읽는다.
            if (check.more()) out.put("hasMore", true);
        }
        return out;
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (NotificationSettings.Recipient r : v.recipients()) {
            for (NotificationSettings.Condition c : conditionsOf(r)) {
                rows.add(row(r, c, v));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("me", v.me());
        out.put("conditions", rows);
        out.put("sources", v.sources());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationSettingsView v = service.view(scope.userId());
        String op = edit.op();
        checkFieldsFor(op, edit);
        if (SettingEdit.ADD.equals(op)) {
            String recipientId = NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "recipientId"));
            if (recipientId == null) {
                throw SettingRefusal.missing("recipientId is required on add: a recipient id from ReadQuFeed area "
                        + "notificationRecipients.");
            }
            NotificationSettings.Recipient r = v.recipients().stream().filter(x -> recipientId.equals(x.getId()))
                    .findFirst().orElseThrow(() -> SettingRefusal.notFound("recipient", recipientId));
            if (conditionsOf(r).size() >= MAX_CONDITIONS) {
                throw SettingRefusal.invalid("A recipient holds at most " + MAX_CONDITIONS + " conditions.");
            }
            Request next = request(null, edit, v);
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            NotificationAreaValues.change(changes, "name", null, next.name());
            NotificationAreaValues.change(changes, "sql", null, next.sql());
            sourceChange(changes, null, label(v, next.universeSourceId()));
            return SettingPlan.of(r.getName() + " / " + next.name(), changes)
                    .effect(requestEffect("effect.notificationConditions.add", r));
        }
        Found f = find(v, edit.id());
        NotificationSettings.Condition c = f.condition();
        NotificationSettings.Definition active = c.getActive();
        NotificationSettings.Pending pending = c.getPending();
        String target = f.recipient().getName() + " / " + conditionName(c);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        switch (op) {
            case SettingEdit.UPDATE -> {
                requireNoPending(pending);
                if (active == null) {
                    throw SettingRefusal.invalid("This condition has no approved definition to update.");
                }
                Request next = request(active, edit, v);
                NotificationAreaValues.change(changes, "name", active.getName(), next.name());
                NotificationAreaValues.change(changes, "sql", active.getSql(), next.sql());
                sourceChange(changes, label(v, active.getUniverseSourceId()), label(v, next.universeSourceId()));
                return SettingPlan.of(target, changes)
                        .effect(requestEffect("effect.notificationConditions.update", f.recipient()));
            }
            case SettingEdit.DELETE -> {
                requireNoPending(pending);
                if (active == null) {
                    throw SettingRefusal.invalid("This condition is not approved yet — reject its request instead.");
                }
                NotificationAreaValues.change(changes, CONDITION, active.getName() + ": " + active.getSql(),
                        CardValue.word("value.deletedOnceApproved"));
                return SettingPlan.of(target, changes).effect(Said.of("effect.notificationConditions.delete",
                        "recipient", f.recipient().getName()));
            }
            case SettingEdit.APPROVE, SettingEdit.REJECT -> {
                requireSeen(pending, edit);
                boolean mine = Objects.equals(scope.userId(), pending.getRequestedBy());
                if (SettingEdit.APPROVE.equals(op) && mine) {
                    throw new SettingRefusal(ToolResponse.NOT_AUTHORIZED, "A condition request is approved by a "
                            + "Universe Admin other than the one who requested it, and you requested this one. You "
                            + "can withdraw it with op reject; nothing was changed.");
                }
                pendingChanges(changes, v, active, pending, SettingEdit.APPROVE.equals(op), mine);
                boolean deletes = pending.getChange() == NotificationSettings.Change.DELETE;
                String lead = SettingEdit.APPROVE.equals(op) ? deletes ? "lead.notificationConditions.approveDelete"
                        : null : mine ? "lead.notificationConditions.withdraw" : null;
                return SettingPlan.of(target, changes)
                        .lead(lead == null ? null : Said.of(lead, "target", target))
                        .effect(judgmentEffect(op, mine, f.recipient(), active, pending));
            }
            default -> throw SettingRefusal.invalid("area " + NAME + " takes op " + ops() + ".");
        }
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = scope.userId();
        NotificationSettingsView v = service.view(userId);
        String op = edit.op();
        NotificationSettingsView after;
        String conditionId = edit.id();
        if (SettingEdit.ADD.equals(op)) {
            String recipientId = NotificationAreaValues.text(edit, "recipientId").strip();
            Request next = request(null, edit, v);
            Set<String> known = new HashSet<>();
            v.recipients().forEach(r -> conditionsOf(r).forEach(c -> known.add(c.getId())));
            after = service.requestCondition(userId, recipientId,
                    null, new NotificationConditionRequest(next.name(), next.sql(), next.universeSourceId()));
            // 새 조건의 id 는 service 가 짓는다 — 저장 뒤 그 받는 곳에 새로 선 조건이 그것이다.
            conditionId = after.recipients().stream().filter(r -> recipientId.equals(r.getId()))
                    .flatMap(r -> conditionsOf(r).stream()).map(NotificationSettings.Condition::getId)
                    .filter(id -> !known.contains(id)).findFirst().orElse(null);
        } else {
            Found f = find(v, conditionId);
            String recipientId = f.recipient().getId();
            after = switch (op) {
                case SettingEdit.UPDATE -> {
                    Request next = request(f.condition().getActive(), edit, v);
                    yield service.requestCondition(userId, recipientId, conditionId,
                            new NotificationConditionRequest(next.name(), next.sql(), next.universeSourceId()));
                }
                case SettingEdit.DELETE -> service.requestConditionDelete(userId, recipientId, conditionId);
                case SettingEdit.APPROVE -> service.approve(userId, recipientId, conditionId, seen(edit));
                case SettingEdit.REJECT -> service.reject(userId, recipientId, conditionId, seen(edit));
                default -> throw SettingRefusal.invalid("area " + NAME + " takes op " + ops() + ".");
            };
        }
        String savedId = conditionId;
        NotificationSettingsView saved = after;
        for (NotificationSettings.Recipient r : saved.recipients()) {
            for (NotificationSettings.Condition c : conditionsOf(r)) {
                if (c.getId().equals(savedId)) {
                    return row(r, c, saved);
                }
            }
        }
        // 반려된 첫 요청·승인된 빼기는 조건째 사라진다.
        return SettingEdit.ADD.equals(op) ? Map.of("requested", true) : Map.of("id", savedId, "removed", true);
    }

    private static void checkFieldsFor(String op, SettingEdit edit) {
        boolean judgment = SettingEdit.APPROVE.equals(op) || SettingEdit.REJECT.equals(op);
        for (String field : edit.values().keySet()) {
            if (judgment && !"requestedAt".equals(field)) {
                throw SettingRefusal.invalid(op + " takes only requestedAt; " + field + " is for a request (add or "
                        + "update).");
            }
            if (!judgment && "requestedAt".equals(field)) {
                throw SettingRefusal.invalid("requestedAt is only for approve and reject.");
            }
            if (SettingEdit.DELETE.equals(op)) {
                throw SettingRefusal.invalid("delete takes no values; it requests removing the condition.");
            }
            if ("recipientId".equals(field) && !SettingEdit.ADD.equals(op)) {
                throw SettingRefusal.invalid("recipientId is only for add; the condition id already names its "
                        + "recipient.");
            }
        }
    }

    private record Request(String name, String sql, Long universeSourceId) {
    }

    /** 요청할 정의 — 고치기면 주지 않은 칸은 승인된 정의의 값을 잇는다. */
    private static Request request(NotificationSettings.Definition base, SettingEdit edit, NotificationSettingsView v) {
        String name = edit.has("name") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "name"))
                : base == null ? null : base.getName();
        String sql = edit.has("sql") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "sql"))
                : base == null ? null : base.getSql();
        Long source = edit.has("universeSourceId") ? NotificationAreaValues.number(edit, "universeSourceId")
                : base == null ? null : base.getUniverseSourceId();
        if (name == null) {
            throw SettingRefusal.missing("name is required: the condition's name.");
        }
        if (name.length() > MAX_CONDITION_NAME) {
            throw SettingRefusal.invalid("name is at most " + MAX_CONDITION_NAME + " characters.");
        }
        if (sql == null) {
            throw SettingRefusal.missing("sql is required: a single SELECT that returns a row when the condition is met.");
        }
        String problem = NotificationConditionRunner.selectOnlyProblem(sql);
        if (problem != null) {
            throw SettingRefusal.invalid("sql: " + problem + ".");
        }
        List<Long> sources = v.sources().stream().map(NotificationSettingsView.SourceOption::universeSourceId).toList();
        if (source == null && sources.size() != 1) {
            throw SettingRefusal.missing("universeSourceId is required: this Universe does not hold exactly one DB "
                    + "Source. Sources: " + sourceList(v) + ".");
        }
        if (source != null && !sources.contains(source)) {
            throw SettingRefusal.invalid("universeSourceId " + source + " is not a DB Source of this Universe. Sources: "
                    + sourceList(v) + ".");
        }
        return new Request(name, sql, source);
    }

    private static Said requestEffect(String key, NotificationSettings.Recipient r) {
        return Said.all(Said.of(key, "recipient", r.getName()), Said.of("effect.notificationConditions.runsOnce"));
    }

    private static Said judgmentEffect(String op, boolean mine, NotificationSettings.Recipient r,
                                       NotificationSettings.Definition active, NotificationSettings.Pending pending) {
        if (SettingEdit.APPROVE.equals(op)) {
            return Said.of(pending.getChange() == NotificationSettings.Change.DELETE
                    ? "effect.notificationConditions.approveDelete" : "effect.notificationConditions.approve",
                    "recipient", r.getName());
        }
        return Said.all(mine ? null : Said.of("effect.request.rejects", "by", pending.getRequestedBy()),
                Said.of(active == null ? "effect.notificationConditions.leavesNone"
                        : "effect.request.definitionStays"));
    }

    private static void pendingChanges(List<ConfirmRequiredData.Change> changes, NotificationSettingsView v,
                                       NotificationSettings.Definition active, NotificationSettings.Pending pending,
                                       boolean approving, boolean mine) {
        changes.add(ConfirmRequiredData.Change.of("request", CardValue.word("value.request.pendingAt",
                "kind", CardValue.code("request.kind", pending.getChange()).said(), "by", pending.getRequestedBy(),
                "at", NotificationAreaValues.kst(pending.getRequestedAt())),
                CardValue.word(approving ? "value.request.approved" : mine ? "value.request.withdrawn"
                        : "value.request.rejected")));
        if (!approving) {
            return;
        }
        if (pending.getChange() == NotificationSettings.Change.DELETE) {
            NotificationAreaValues.change(changes, CONDITION, active == null ? null
                    : active.getName() + ": " + active.getSql(), CardValue.word("value.deleted"));
            return;
        }
        NotificationAreaValues.change(changes, "name", active == null ? null : active.getName(), pending.getName());
        NotificationAreaValues.change(changes, "sql", active == null ? null : active.getSql(), pending.getSql());
        sourceChange(changes, active == null ? null : label(v, active.getUniverseSourceId()),
                label(v, pending.getUniverseSourceId()));
    }

    private static void sourceChange(List<ConfirmRequiredData.Change> changes, String from, String to) {
        NotificationAreaValues.change(changes, "source", Said.of("item.universeSourceId"), from, to);
    }

    private static void requireNoPending(NotificationSettings.Pending pending) {
        if (pending != null) {
            throw SettingRefusal.invalid("This condition already has a request waiting for approval (" + pending.getChange()
                    + " by " + pending.getRequestedBy() + ") — approve or reject it first.");
        }
    }

    // 승인은 조건 id 가 아니라 읽은 요청에 묶인다 — 그 사이 거두고 다른 SQL 로 다시 올린 요청을 보지 않고 켜지 않게.
    private static void requireSeen(NotificationSettings.Pending pending, SettingEdit edit) {
        if (pending == null) {
            throw SettingRefusal.invalid("This condition has no request waiting for approval.");
        }
        if (!edit.has("requestedAt")) {
            throw SettingRefusal.missing("requestedAt is required: pass the pending request's requestedAt ("
                    + pending.getRequestedAt() + ") after reading its SQL in ReadQuFeed area " + NAME + ".");
        }
        if (!seen(edit).equals(pending.getRequestedAt())) {
            throw SettingRefusal.invalid("The request changed after you read it — it is now requested at "
                    + pending.getRequestedAt() + ". Read it again in ReadQuFeed area " + NAME + ".");
        }
    }

    private static Instant seen(SettingEdit edit) {
        String raw = NotificationAreaValues.text(edit, "requestedAt");
        try {
            return Instant.parse(raw == null ? "" : raw.strip());
        } catch (DateTimeParseException e) {
            throw SettingRefusal.invalid("requestedAt is an ISO-8601 instant as ReadQuFeed shows it, e.g. "
                    + "2026-01-02T03:04:05Z.");
        }
    }

    private record Found(NotificationSettings.Recipient recipient, NotificationSettings.Condition condition) {
    }

    private static Found find(NotificationSettingsView v, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a condition id from ReadQuFeed area " + NAME + ".");
        }
        for (NotificationSettings.Recipient r : v.recipients()) {
            for (NotificationSettings.Condition c : conditionsOf(r)) {
                if (id.equals(c.getId())) {
                    return new Found(r, c);
                }
            }
        }
        throw SettingRefusal.notFound("condition", id);
    }

    private static List<NotificationSettings.Condition> conditionsOf(NotificationSettings.Recipient r) {
        return r.getConditions() == null ? List.of() : r.getConditions();
    }

    private static String conditionName(NotificationSettings.Condition c) {
        if (c.getActive() != null) {
            return c.getActive().getName();
        }
        return c.getPending() == null ? c.getId() : c.getPending().getName();
    }

    private static String label(NotificationSettingsView v, Long universeSourceId) {
        if (universeSourceId == null) {
            return v.sources().size() == 1 ? v.sources().get(0).label() : null;
        }
        return v.sources().stream().filter(s -> universeSourceId.equals(s.universeSourceId()))
                .map(s -> s.label() + " (" + universeSourceId + ")").findFirst().orElse(String.valueOf(universeSourceId));
    }

    private static List<String> sourceList(NotificationSettingsView v) {
        return v.sources().stream().map(s -> s.universeSourceId() + " " + s.label() + (s.active() ? "" : " (inactive)"))
                .toList();
    }

    private static Map<String, Object> row(NotificationSettings.Recipient r, NotificationSettings.Condition c,
                                           NotificationSettingsView v) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("recipientId", r.getId());
        out.put("recipientName", r.getName());
        NotificationSettings.Definition a = c.getActive();
        if (a != null) {
            Map<String, Object> active = new LinkedHashMap<>();
            active.put("name", a.getName());
            active.put("sql", a.getSql());
            active.put("source", label(v, a.getUniverseSourceId()));
            active.put("requestedBy", a.getRequestedBy());
            active.put("approvedBy", a.getApprovedBy());
            active.put("approvedAt", String.valueOf(a.getApprovedAt()));
            out.put("active", active);
        }
        NotificationSettings.Pending p = c.getPending();
        if (p != null) {
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("change", p.getChange());
            if (p.getChange() != NotificationSettings.Change.DELETE) {
                pending.put("name", p.getName());
                pending.put("sql", p.getSql());
                pending.put("source", label(v, p.getUniverseSourceId()));
            }
            pending.put("requestedBy", p.getRequestedBy());
            pending.put("requestedAt", String.valueOf(p.getRequestedAt()));
            pending.put("mine", Objects.equals(v.me(), p.getRequestedBy()));
            out.put("pending", pending);
        }
        return out;
    }
}
