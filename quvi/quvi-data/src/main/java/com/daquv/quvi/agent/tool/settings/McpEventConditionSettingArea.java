package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.mcpevent.McpEventConditionService;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * MCP Events 화면의 event 조건 — 정의는 요청으로만 바뀌고 요청자가 아닌 운영자가 승인한다. 켬/끔은 승인 밖이고 승인된 조건만 켠다.
 *
 * <p>미리보기·조건 시험({@link #test})은 화면의 폼처럼 저장된 행(또는 새 요청의 처음 값) 위에 준 칸을 얹어 돌리고 아무것도 저장하지 않는다.
 *
 * <p>함정: 저장된 SQL 은 복사만 한다 — 조건이 저장된 SQL 을 가리키면 소유자가 고치는 순간 승인받은 조건이 승인 없이 다른 SQL 이 된다.
 */
@Component
public class McpEventConditionSettingArea implements SettingArea {

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;
    private static final List<String> NOTIFY = List.of("BECOMES_MET", "NEW_ROWS");
    private static final List<String> PAYLOAD = List.of("COUNT", "ROWS");
    private static final List<String> PARAMETER_TYPES = List.of("NUMBER", "TEXT", "DATE");
    private static final String PREVIEW = "preview";
    private static final String QUERY = "query";
    // 고르기 목록의 한 줄 — 본문은 복사할 때 통째로 온다.
    private static final int SAVED_SQL_PREVIEW = 300;

    // 요청이 싣는 정의의 칸 — 이 순서로 카드에 선다.
    private static final List<String> DEFINITION = List.of("name", "description", "sql", "universeSourceId",
            "parameters", "everyMinutes", "cron", "notifyOn", "keyColumn", "payload", "enabled");

    private static final Map<String, Set<String>> FIELDS_OF_OP = Map.of(
            SettingEdit.ADD, withDefinition("memo", "fromSavedSql"),
            // 켬/끔은 승인 밖이라 고침 요청에 싣지 않는다 — 서비스도 고침 요청의 켬/끔을 버린다.
            SettingEdit.UPDATE, withoutEnabled(withDefinition("memo")),
            SettingEdit.DELETE, Set.of("memo"),
            SettingEdit.ENABLE, Set.of(),
            SettingEdit.DISABLE, Set.of(),
            SettingEdit.APPROVE, Set.of("revision"),
            SettingEdit.REJECT, Set.of("revision", "note"));

    private final McpEventConditionService service;
    private final SavedSqlService savedSqlService;
    private final boolean enabled;

    public McpEventConditionSettingArea(McpEventConditionService service, SavedSqlService savedSqlService,
                                        @Value("${quvi.mcp-event.enabled:false}") boolean enabled) {
        this.service = service;
        this.savedSqlService = savedSqlService;
        this.enabled = enabled;
    }

    private static Set<String> withDefinition(String... more) {
        Set<String> out = new LinkedHashSet<>(DEFINITION);
        out.addAll(List.of(more));
        return out;
    }

    private static Set<String> withoutEnabled(Set<String> fields) {
        fields.remove("enabled");
        return fields;
    }

    @Override
    public String name() {
        return "eventConditions";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "MCP Event conditions of this Universe: request a new condition, an edit or a deletion, approve or reject "
                + "another operator's pending request, and turn an approved condition on or off.";
    }

    @Override
    public String screen() {
        return "MCP Events screen";
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Set<String> ops() {
        return new LinkedHashSet<>(List.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE, SettingEdit.ENABLE,
                SettingEdit.DISABLE, SettingEdit.APPROVE, SettingEdit.REJECT));
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string").requiredOnAdd().note("The event name MCP clients subscribe by: "
                        + "a-z, 0-9, '.' and '_', at most 64, unique in the Universe. It cannot change after the first "
                        + "request."),
                SettingField.of("description", "string").requiredOnAdd().note("What the event means, shown to MCP "
                        + "clients in events/list. With fromSavedSql it defaults to the Saved SQL's title."),
                SettingField.of("sql", "string").note("One read-only SELECT; any row means the condition is met. Each "
                        + ":name in it is a subscription argument declared in parameters. Required on add unless "
                        + "fromSavedSql is given."),
                SettingField.of("fromSavedSql", "integer").note("add only: the id of a Saved SQL from value.savedSql. "
                        + "Its SQL, its DB Source and its title (as description) are copied into the request; the "
                        + "condition never follows later edits of that Saved SQL. Fields you pass yourself win over "
                        + "the copy."),
                SettingField.of("universeSourceId", "integer").note("The DB Source the SQL runs on: a "
                        + "universeSourceId from value.sources. On add it defaults to value.defaultSourceId, or the "
                        + "first active source, as the screen's form does."),
                SettingField.of("parameters", "array").note("One object per :name slot of the SQL: {name, type "
                        + "(NUMBER, TEXT or DATE; default NUMBER), description, defaultValue}. A parameter without "
                        + "defaultValue must be filled by every subscriber. On update the list you pass replaces the "
                        + "whole list."),
                SettingField.of("everyMinutes", "integer").note("Check interval in whole minutes, at least 1 "
                        + "(default 10 on add). Give this or cron; giving one clears the other."),
                SettingField.of("cron", "string").note("Six Spring cron fields (second minute hour day month weekday), "
                        + "read as wall-clock time in " + ProductZone.ID + ". Checks run on a one-minute tick, so "
                        + "never more often than that."),
                SettingField.of("notifyOn", "string").oneOf(NOTIFY).note("BECOMES_MET (default) notifies once when "
                        + "the condition goes from not met to met; NEW_ROWS notifies each row whose keyColumn value "
                        + "was not seen before."),
                SettingField.of("keyColumn", "string").note("Required with NEW_ROWS and dropped otherwise: the result "
                        + "column that tells rows apart."),
                SettingField.of("payload", "string").oneOf(PAYLOAD).note("What a notification carries: the row "
                        + "count (COUNT, default) or the rows too (ROWS)."),
                SettingField.of("enabled", "boolean").note("add only: whether the condition is on once its "
                        + "registration is approved (default true). Later on/off is op enable or disable."),
                SettingField.of("memo", "string").note("add, update, delete: one line the approving operator reads."),
                SettingField.of("revision", "integer").note("approve and reject (required there): pending.revision "
                        + "of the condition as ReadQuFeed shows it, so the press decides the request the card "
                        + "showed."),
                SettingField.of("note", "string").note("reject only: why, for the requester to read."));
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(
                PREVIEW, "Checks a definition without running it: the :name slots its SQL binds, the events/list entry "
                        + "MCP clients would see, and the problem saving it would be refused for (none when it would "
                        + "be taken). id = a condition to start from, or none for a new one; values = the add/update "
                        + "fields to try over it.",
                QUERY, "Runs the condition's SELECT once on its DB Source as you, as the screen's Test does, and "
                        + "reports the row count, whether it was cut short, the result columns and the time taken, or "
                        + "why it could not run. No row values. id and values as for preview; :name slots take "
                        + "their defaultValue.");
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!PREVIEW.equals(test) && !QUERY.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        Set<String> taken = new LinkedHashSet<>(DEFINITION);
        if (blank(id)) taken.add("fromSavedSql");
        List<String> foreign = values.keySet().stream().filter(k -> !taken.contains(k)).toList();
        if (!foreign.isEmpty()) {
            throw SettingRefusal.invalid("test " + test + " does not take " + foreign + "; it takes " + taken + ".");
        }
        SettingEdit edit = new SettingEdit(test, id, values);
        JsonNode view = service.list(scope.userId());
        JsonNode base = blank(id) ? addBase(scope, view, edit) : rowOf(view, id);
        McpEventConditionRequest request = requestOf(view, edit, base);
        if (PREVIEW.equals(test)) {
            return service.preview(request);
        }
        McpEventConditionRequest run = new McpEventConditionRequest(request.name(), request.description(),
                request.sql(), request.parameters(), request.everyMinutes(), request.cron(), request.notifyOn(),
                request.keyColumn(), request.payload(), request.enabled(), request.universeSourceId(), null,
                // 화면의 Test 는 늘 빈 인자로 돈다 — slot 은 defaultValue 를 받는다.
                Map.of());
        if (blank(run.sql())) {
            throw SettingRefusal.missing("sql is required to run the condition, or fromSavedSql to copy a Saved SQL's "
                    + "text.");
        }
        ObjectNode out = MAPPER.createObjectNode();
        ObjectNode result;
        try {
            result = service.test(run, scope.userId());
        } catch (BusinessException e) {
            if (e.getHttpStatus() == null || e.getHttpStatus().is5xxServerError()) throw e;
            out.put("ran", false);
            out.put("failure", e.getMessage());
            return out;
        }
        out.put("ran", true);
        out.setAll(result);
        // 화면과 같은 경고 — 키 칸이 결과 열에 없으면 저장은 되어도 새 행을 가려내지 못해 알림이 오지 않는다.
        if ("NEW_ROWS".equals(run.notifyOn()) && !blank(run.keyColumn()) && !result.path("columns").isEmpty()) {
            boolean found = false;
            for (JsonNode c : result.path("columns")) found |= run.keyColumn().equals(c.asText());
            if (!found) {
                out.put("warning", "keyColumn " + run.keyColumn() + " is not a result column, so new rows cannot be "
                        + "told apart and no notification would come. Columns: " + result.path("columns") + ".");
            }
        }
        return out;
    }

    @Override
    public Object read(SettingScope scope) {
        ObjectNode out = service.list(scope.userId());
        ArrayNode saved = out.putArray("savedSql");
        for (SavedSqlResponse s : savedSqlService.list(scope.userId())) {
            ObjectNode row = saved.addObject();
            row.put("id", s.id());
            row.put("title", s.title());
            if (s.universeSourceId() == null) row.putNull("universeSourceId");
            else row.put("universeSourceId", s.universeSourceId());
            row.put("shared", s.shared());
            row.put("mine", s.mine());
            String sql = oneLine(s.sql());
            row.put("sql", sql.length() > SAVED_SQL_PREVIEW ? sql.substring(0, SAVED_SQL_PREVIEW) + "…" : sql);
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        refuseForeignFields(edit);
        JsonNode view = service.list(scope.userId());
        boolean approval = view.path("approvalRequired").asBoolean(true);
        if (SettingEdit.ADD.equals(edit.op())) {
            return planAdd(scope, view, edit, approval);
        }
        JsonNode row = rowOf(view, edit.id());
        String name = row.path("name").asText();
        return switch (edit.op()) {
            case SettingEdit.UPDATE -> planUpdate(scope, view, row, edit, approval);
            case SettingEdit.DELETE -> planDelete(row, approval);
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> planSwitch(row, SettingEdit.ENABLE.equals(edit.op()));
            case SettingEdit.APPROVE -> planApprove(scope, view, row, edit, approval);
            case SettingEdit.REJECT -> planReject(scope, row, edit);
            default -> throw SettingRefusal.invalid("op " + edit.op() + " is not taken for " + name);
        };
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = scope.userId();
        JsonNode view = service.list(userId);
        if (SettingEdit.ADD.equals(edit.op())) {
            return service.requestRegister(requestOf(view, edit, addBase(scope, view, edit)), userId);
        }
        JsonNode row = rowOf(view, edit.id());
        return switch (edit.op()) {
            case SettingEdit.UPDATE -> service.requestUpdate(edit.id(), requestOf(view, edit, row), userId);
            case SettingEdit.DELETE -> service.requestDelete(edit.id(), edit.text("memo"), userId);
            case SettingEdit.ENABLE -> service.setEnabled(edit.id(), true, userId);
            case SettingEdit.DISABLE -> service.setEnabled(edit.id(), false, userId);
            case SettingEdit.APPROVE -> service.approve(edit.id(), pendingRevision(row, edit), userId);
            case SettingEdit.REJECT -> service.reject(edit.id(), pendingRevision(row, edit), edit.text("note"), userId);
            default -> throw SettingRefusal.invalid("op " + edit.op() + " is not taken");
        };
    }

    private SettingPlan planAdd(SettingScope scope, JsonNode view, SettingEdit edit, boolean approval) {
        if (blank(edit.text("name"))) {
            throw SettingRefusal.missing("name is required on add: the event name, a-z, 0-9, '.' and '_' (at most 64).");
        }
        McpEventConditionRequest request = requestOf(view, edit, addBase(scope, view, edit));
        if (blank(request.sql())) {
            throw SettingRefusal.missing("sql is required on add, or fromSavedSql to copy a Saved SQL's text.");
        }
        if (blank(request.description())) {
            throw SettingRefusal.missing("description is required on add: what the event means, shown to MCP clients.");
        }
        for (JsonNode c : view.path("conditions")) {
            if (c.path("name").asText().equals(request.name())) {
                throw SettingRefusal.invalid("An event named " + request.name() + " already exists in this Universe "
                        + "(id " + c.path("id").asText() + "); event names are unique.");
            }
        }
        refuseWhatTheServiceRefuses(request);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        JsonNode after = MAPPER.valueToTree(request);
        for (String f : DEFINITION) {
            change(changes, view, f, null, after.get(f));
        }
        memoChange(edit, changes);
        return SettingPlan.of(request.name(), changes)
                .lead(approval ? lead("addRequest", request.name()) : null)
                .effect(Said.all(Said.of(approval ? "effect.eventConditions.addRequest"
                                : request.enabled() ? "effect.eventConditions.addOn" : "effect.eventConditions.addOff"),
                        Said.of("effect.eventConditions.sqlChecked"),
                        edit.has("fromSavedSql") ? Said.of("effect.eventConditions.savedSqlCopied") : null));
    }

    private SettingPlan planUpdate(SettingScope scope, JsonNode view, JsonNode row, SettingEdit edit,
                                   boolean approval) {
        String name = row.path("name").asText();
        if (edit.has("name") && !name.equals(edit.text("name"))) {
            throw SettingRefusal.invalid("The event name cannot change after it is requested — subscriptions hold it. "
                    + "Request a new condition under the new name instead.");
        }
        refuseIfPending(row);
        McpEventConditionRequest request = requestOf(view, edit, row);
        refuseWhatTheServiceRefuses(request);
        JsonNode after = MAPPER.valueToTree(request);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        for (String f : DEFINITION) {
            if (!"enabled".equals(f)) change(changes, view, f, row.get(f), after.get(f));
        }
        if (changes.isEmpty()) {
            return SettingPlan.of(name, changes);
        }
        memoChange(edit, changes);
        boolean ends = changes.stream().anyMatch(c -> "parameters".equals(c.target()))
                && row.path("subscriptions").asInt() > 0;
        return SettingPlan.of(name, changes).lead(approval ? lead("updateRequest", name) : null)
                .effect(Said.all(Said.of(approval ? "effect.eventConditions.updateRequest"
                                : "effect.eventConditions.updateNow"),
                        ends ? Said.of("effect.eventConditions.misfitsEnd") : null));
    }

    private SettingPlan planDelete(JsonNode row, boolean approval) {
        String name = row.path("name").asText();
        boolean approved = "ACTIVE".equals(row.path("state").asText());
        int subscriptions = row.path("subscriptions").asInt();
        if (!approved) {
            return SettingPlan.of(name, List.of(conditionTo(name, "value.deleted")))
                    .effect(Said.of("effect.eventConditions.deleteUnapproved"));
        }
        refuseIfPending(row);
        return SettingPlan.of(name, List.of(conditionTo(name, approval ? "value.deletionRequested" : "value.deleted")))
                .lead(approval ? lead("deleteRequest", name) : null)
                .effect(Said.all(Said.of(approval ? "effect.eventConditions.deleteRequest"
                                : "effect.eventConditions.deleteNow"),
                        subscriptions == 0 ? null
                                : Said.of("effect.eventConditions.subscriptionsEnd", "n", subscriptions)));
    }

    private SettingPlan planSwitch(JsonNode row, boolean on) {
        String name = row.path("name").asText();
        if (on && !"ACTIVE".equals(row.path("state").asText())) {
            throw SettingRefusal.invalid("A condition is turned on after its registration is approved; " + name
                    + " is " + row.path("state").asText() + ".");
        }
        if (row.path("enabled").asBoolean() == on) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, name + " is already " + (on ? "on" : "off")
                    + " — nothing to change.");
        }
        return SettingPlan.of(name, List.of(ConfirmRequiredData.Change.of("enabled", !on, on)))
                .effect(Said.of(on ? "effect.eventConditions.enable" : "effect.eventConditions.disable"));
    }

    private SettingPlan planApprove(SettingScope scope, JsonNode view, JsonNode row, SettingEdit edit,
                                    boolean approval) {
        String name = row.path("name").asText();
        JsonNode pending = pendingOf(row, edit);
        String requester = pending.path("requestedBy").asText();
        if (approval && scope.userId().equals(requester)) {
            throw new SettingRefusal(ToolResponse.NOT_AUTHORIZED, "A request is approved by an operator other than its "
                    + "requester, and " + requester + " made this one. Another Universe Admin approves it, or the "
                    + "requester rejects it to withdraw — nothing was changed.");
        }
        String kind = pending.path("kind").asText();
        JsonNode definition = pending.path("definition");
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(requestTo(pending, "value.request.approved"));
        Said effect;
        String lead = null;
        switch (kind) {
            case "REGISTER" -> {
                for (String f : DEFINITION) change(changes, view, f, null, definition.get(f));
                effect = Said.of(definition.path("enabled").asBoolean() ? "effect.eventConditions.approveOn"
                        : "effect.eventConditions.approveOff");
            }
            case "UPDATE" -> {
                for (String f : DEFINITION) {
                    if (!"enabled".equals(f)) change(changes, view, f, row.get(f), definition.get(f));
                }
                effect = Said.of("effect.eventConditions.approveUpdate");
            }
            default -> {
                changes.add(conditionTo(name, "value.deleted"));
                int subscriptions = row.path("subscriptions").asInt();
                effect = subscriptions == 0 ? Said.of("effect.eventConditions.approveDelete")
                        : Said.of("effect.eventConditions.approveDeleteSubscribed", "n", subscriptions);
                lead = "approveDelete";
            }
        }
        return SettingPlan.of(name, changes).lead(lead == null ? null : lead(lead, name)).effect(effect);
    }

    private SettingPlan planReject(SettingScope scope, JsonNode row, SettingEdit edit) {
        String name = row.path("name").asText();
        JsonNode pending = pendingOf(row, edit);
        String requester = pending.path("requestedBy").asText();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        boolean mine = scope.userId().equals(requester);
        changes.add(requestTo(pending, mine ? "value.request.withdrawn" : "value.request.rejected"));
        if (!blank(edit.text("note"))) changes.add(ConfirmRequiredData.Change.of("note", null, edit.text("note")));
        return SettingPlan.of(name, changes).lead(mine ? lead("withdraw", name) : null)
                .effect(Said.all(Said.of("effect.request.definitionStays"),
                        mine ? null : Said.of("effect.request.noteRead")));
    }

    // 화면의 새 요청 폼이 처음 여는 값 — 저장된 SQL 을 고르면 그 본문·DB Source·제목이 복사로 들어온다.
    private ObjectNode addBase(SettingScope scope, JsonNode view, SettingEdit edit) {
        ObjectNode base = MAPPER.createObjectNode();
        base.put("everyMinutes", 10);
        base.put("notifyOn", "BECOMES_MET");
        base.put("payload", "COUNT");
        base.put("enabled", true);
        base.putArray("parameters");
        Long source = firstSource(view);
        if (edit.has("fromSavedSql")) {
            Long savedId = integerOf(edit, "fromSavedSql");
            SavedSqlResponse saved = savedSqlService.list(scope.userId()).stream()
                    .filter(s -> s.id().equals(savedId)).findFirst()
                    .orElseThrow(() -> SettingRefusal.notFound("Saved SQL you can see", String.valueOf(savedId)));
            base.put("sql", saved.sql());
            base.put("description", saved.title());
            // 저장할 때의 DB Source 가 이 Universe 에 없거나 꺼졌으면 기본 자리로 — 화면과 같다.
            if (saved.universeSourceId() != null && activeSource(view, saved.universeSourceId())) {
                source = saved.universeSourceId();
            }
        }
        if (source == null) base.putNull("universeSourceId");
        else base.put("universeSourceId", source);
        return base;
    }

    private static McpEventConditionRequest requestOf(JsonNode view, SettingEdit edit, JsonNode base) {
        ObjectNode d = base.deepCopy();
        for (String f : DEFINITION) {
            if (edit.has(f)) d.set(f, MAPPER.valueToTree(edit.value(f)));
        }
        // 주기는 화면처럼 한 가지만 — 한쪽을 주면 다른 쪽은 비운다.
        if (edit.value("cron") != null && !edit.has("everyMinutes")) d.putNull("everyMinutes");
        if (edit.value("everyMinutes") != null && !edit.has("cron")) d.putNull("cron");
        String notifyOn = oneOf("notifyOn", text(d, "notifyOn"), NOTIFY);
        String payload = oneOf("payload", text(d, "payload"), PAYLOAD);
        if (!"NEW_ROWS".equals(notifyOn)) d.putNull("keyColumn");
        Long source = integerNode(d, "universeSourceId");
        if (source != null && !sourceOf(view, source)) {
            throw SettingRefusal.invalid("universeSourceId " + source + " is not a DB Source of this Universe. Sources: "
                    + sourceList(view));
        }
        return new McpEventConditionRequest(text(d, "name"), text(d, "description"), text(d, "sql"),
                parametersOf(d.get("parameters")), intOrNull(integerNode(d, "everyMinutes")), text(d, "cron"),
                notifyOn, text(d, "keyColumn"), payload, d.path("enabled").asBoolean(), source, edit.text("memo"), null);
    }

    // 저장이 거절할 정의(이름·SQL 모양·인자·주기·키 칸)는 미리보기의 판정이 그대로 말한다 — 문장을 돌리지 않는다.
    private void refuseWhatTheServiceRefuses(McpEventConditionRequest request) {
        JsonNode problem = service.preview(request).get("problem");
        if (problem != null && !problem.isNull()) {
            throw SettingRefusal.invalid("The condition would be refused: " + problem.asText() + ".");
        }
    }

    private void refuseForeignFields(SettingEdit edit) {
        Set<String> taken = FIELDS_OF_OP.getOrDefault(edit.op(), Set.of());
        List<String> foreign = edit.values().keySet().stream().filter(k -> !taken.contains(k)).toList();
        if (!foreign.isEmpty()) {
            String hint = foreign.contains("enabled") ? " Turn a condition on or off with op enable or disable." : "";
            throw SettingRefusal.invalid("op " + edit.op() + " does not take " + foreign + "; it takes "
                    + (taken.isEmpty() ? "no values" : taken) + "." + hint);
        }
    }

    private static JsonNode rowOf(JsonNode view, String id) {
        if (blank(id)) {
            throw SettingRefusal.missing("id is required: a condition id from ReadQuFeed area eventConditions.");
        }
        for (JsonNode c : view.path("conditions")) {
            if (id.equals(c.path("id").asText())) return c;
        }
        throw SettingRefusal.notFound("event condition", id);
    }

    private static void refuseIfPending(JsonNode row) {
        JsonNode p = row.get("pending");
        if (p != null && !p.isNull()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.path("name").asText() + " already has a "
                    + "pending " + p.path("kind").asText().toLowerCase(Locale.ROOT) + " request (revision "
                    + p.path("revision").asInt() + " by " + p.path("requestedBy").asText() + ") — it is approved or "
                    + "rejected first.");
        }
    }

    private static JsonNode pendingOf(JsonNode row, SettingEdit edit) {
        JsonNode p = row.get("pending");
        if (p == null || p.isNull()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.path("name").asText()
                    + " has no pending request to decide.");
        }
        if (!edit.has("revision")) {
            throw SettingRefusal.missing("revision is required: the pending request now is revision "
                    + p.path("revision").asInt() + " (" + p.path("kind").asText() + " by "
                    + p.path("requestedBy").asText() + ").");
        }
        long revision = integerOf(edit, "revision");
        if (revision != p.path("revision").asInt()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "Revision " + revision + " is not the pending "
                    + "request of " + row.path("name").asText() + "; the pending one is revision "
                    + p.path("revision").asInt() + " (" + p.path("kind").asText() + " by "
                    + p.path("requestedBy").asText() + "). Read ReadQuFeed again before deciding.");
        }
        return p;
    }

    private static int pendingRevision(JsonNode row, SettingEdit edit) {
        return pendingOf(row, edit).path("revision").asInt();
    }

    private static void memoChange(SettingEdit edit, List<ConfirmRequiredData.Change> changes) {
        if (!blank(edit.text("memo"))) changes.add(ConfirmRequiredData.Change.of("memo", null, edit.text("memo")));
    }

    private static List<McpEventCondition.Parameter> parametersOf(JsonNode node) {
        List<McpEventCondition.Parameter> out = new ArrayList<>();
        if (node == null || node.isNull()) return out;
        if (!node.isArray()) {
            throw SettingRefusal.invalid("parameters is a list of {name, type, description, defaultValue}.");
        }
        for (JsonNode p : node) {
            if (!p.isObject() || blank(text(p, "name"))) {
                throw SettingRefusal.invalid("each parameter is an object with a name: {name, type, description, "
                        + "defaultValue}.");
            }
            String type = oneOf("parameter type", p.hasNonNull("type") ? p.get("type").asText() : "NUMBER",
                    PARAMETER_TYPES);
            out.add(new McpEventCondition.Parameter(text(p, "name"), McpEventCondition.ParameterType.valueOf(type),
                    text(p, "description"), text(p, "defaultValue")));
        }
        return out;
    }

    private static String oneOf(String field, String value, List<String> allowed) {
        if (value == null || value.isBlank()) return null;
        String upper = value.strip().toUpperCase(Locale.ROOT);
        if (!allowed.contains(upper)) {
            throw SettingRefusal.invalid(field + " `" + value + "` is not one of " + allowed + ".");
        }
        return upper;
    }

    private static Long integerOf(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) return n.longValue();
        throw SettingRefusal.invalid(field + " is a whole number.");
    }

    private static Long integerNode(JsonNode d, String field) {
        JsonNode v = d.get(field);
        if (v == null || v.isNull()) return null;
        if (!v.isIntegralNumber()) throw SettingRefusal.invalid(field + " is a whole number.");
        return v.asLong();
    }

    private static Integer intOrNull(Long v) {
        return v == null ? null : Math.toIntExact(v);
    }

    private static Long firstSource(JsonNode view) {
        JsonNode def = view.get("defaultSourceId");
        if (def != null && !def.isNull() && activeSource(view, def.asLong())) return def.asLong();
        for (JsonNode s : view.path("sources")) {
            if (s.path("active").asBoolean(true)) return s.path("universeSourceId").asLong();
        }
        return null;
    }

    private static boolean sourceOf(JsonNode view, long id) {
        for (JsonNode s : view.path("sources")) {
            if (s.path("universeSourceId").asLong() == id) return true;
        }
        return false;
    }

    private static boolean activeSource(JsonNode view, long id) {
        for (JsonNode s : view.path("sources")) {
            if (s.path("universeSourceId").asLong() == id) return s.path("active").asBoolean(true);
        }
        return false;
    }

    private static List<String> sourceList(JsonNode view) {
        List<String> out = new ArrayList<>();
        view.path("sources").forEach(s -> out.add(s.path("universeSourceId").asLong() + " "
                + s.path("label").asText("")));
        return out;
    }

    private static Said lead(String what, String name) {
        String key = "lead.eventConditions." + what;
        return Said.of(key, "target", name);
    }

    private static ConfirmRequiredData.Change conditionTo(String name, String word) {
        return ConfirmRequiredData.Change.named("event condition", Said.of("item.conditionId"), name,
                CardValue.word(word));
    }

    private static ConfirmRequiredData.Change requestTo(JsonNode pending, String word) {
        return ConfirmRequiredData.Change.of("request", CardValue.word("value.request.pendingBy",
                "kind", CardValue.code("request.kind", pending.path("kind").asText()).said(),
                "by", pending.path("requestedBy").asText(), "revision", pending.path("revision").asInt()),
                CardValue.word(word));
    }

    private static void change(List<ConfirmRequiredData.Change> out, JsonNode view, String field, JsonNode from,
                               JsonNode to) {
        Said name = NotificationAreaValues.item("name".equals(field) ? "eventConditions.name" : field);
        NotificationAreaValues.change(out, field, name, cell(view, field, from), cell(view, field, to));
    }

    // 카드의 칸 하나를 사람이 읽는 글로.
    private static CardValue cell(JsonNode view, String field, JsonNode v) {
        if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) return CardValue.NONE;
        switch (field) {
            case "universeSourceId" -> {
                for (JsonNode s : view.path("sources")) {
                    if (s.path("universeSourceId").asLong() == v.asLong()) {
                        return CardValue.of(s.path("label").asText("") + " (" + v.asLong() + ")");
                    }
                }
                return CardValue.of(v.asLong());
            }
            case "parameters" -> {
                if (!v.isArray() || v.isEmpty()) return CardValue.word("value.arguments.none");
                List<Said> out = new ArrayList<>();
                v.forEach(p -> out.add(parameter(p)));
                return CardValue.said(Said.list(out));
            }
            case "everyMinutes" -> {
                return NotificationAreaValues.counted(v.asText(), "value.everyMinutes");
            }
            case "cron" -> {
                return CardValue.cron(v.asText().strip());
            }
            case "notifyOn", "payload" -> {
                return CardValue.code(field, v.asText().strip());
            }
            case "enabled" -> {
                return CardValue.on(v.asBoolean());
            }
            default -> {
                return CardValue.of(v.isTextual() ? v.asText().strip() : v.toString());
            }
        }
    }

    private static Said parameter(JsonNode p) {
        String def = text(p, "defaultValue");
        String about = text(p, "description");
        return Said.of("value.parameter", "name", text(p, "name"), "about", Said.list(Stream.of(
                CardValue.code("parameterType", text(p, "type")).said(),
                def == null ? Said.of("value.parameter.required") : Said.of("value.parameter.default", "value", def),
                about == null || about.isBlank() ? null : Said.data(about.strip())).filter(Objects::nonNull).toList()));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String oneLine(String sql) {
        return sql == null ? "" : sql.replaceAll("\\s+", " ").strip();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
