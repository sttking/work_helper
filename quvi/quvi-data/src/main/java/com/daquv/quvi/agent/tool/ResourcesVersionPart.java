package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.dto.ResourcesHistoryArgs;
import com.daquv.quvi.agent.tool.settings.ResourcesVersionsSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.util.JsonMappers;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 설정 영역 하나의 Resources Version — 그 영역이 고치는 항목의 기록(설정 읽기의 view history)과, 한 건이 남긴 모습으로 항목 하나를
 * 되돌리는 카드(설정 카드의 op restore). 기록은 Resources Version 화면을 여는 사람이 그 화면이 각자에게 보이는 항목만 읽고(그 가림은
 * service 가 신원으로 한다), 되돌리기는 그 영역을 저장하는 역할이 누르며 항목마다의 역할은 ResourcesRestorer 가 누른 사람으로 다시 잰다.
 */
public class ResourcesVersionPart implements SettingAreaPart {

    static final String HISTORY = "history";
    static final String RESTORE = SettingEdit.RESTORE;

    private static final int DEFAULT_SIZE = 50;

    private final String area;
    private final String screen;
    private final Set<VersionItemKind> kinds;
    private final CheckpointVersionController controller;
    private final CheckpointVersionService versions;

    /** @param kinds 이 영역이 고치는 항목의 종류 — 되돌릴 수 있는 것이 없으면(API Key·Pipeline) 버튼이 서지 않는다 */
    public ResourcesVersionPart(String area, String screen, Set<VersionItemKind> kinds,
                                CheckpointVersionController controller, CheckpointVersionService versions) {
        this.area = area;
        this.screen = screen;
        this.kinds = Collections.unmodifiableSet(EnumSet.copyOf(kinds));
        this.controller = controller;
        this.versions = versions;
    }

    @Override
    public String area() {
        return area;
    }

    @Override
    public Set<QuviRole> viewReaders() {
        return ResourcesVersionsSettingArea.READERS;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(HISTORY, "Resources Version of this area's items — the record each change "
                + "left, as the Resources Version screen shows it to this person (another Universe's items only to a "
                + "System Admin or Access Admin, API Key and Pipeline items only to a System Admin or Auditor). Without "
                + "filters: entries newest first, each with entryId, number (such as r58), at, actor, kind, item, "
                + "itemKey, op (BASELINE is the shape an item had before its first recorded change, of unknown origin; "
                + "RESTORE carries restoredFrom), changed (field names whose value changed), secretsChanged (secret fields "
                + "that changed, never their values), restorable and whyNotRestorable, and nextPage while more remain. "
                + "With entryId: that entry with before and after (null means the item did not exist). With at: each "
                + "item's shape in its last entry up to then, with lastNumber and lastAt (state null with deleted true "
                + "means deleted by then). Every item's log together is area resourcesVersions, view history.",
                List.of(SettingField.of("entryId", "string").note("one entry, from a row of this view; alone"),
                        SettingField.of("at", "string").note("an ISO-8601 instant such as 2026-11-30T09:00:00Z; "
                                + "alone, or with text"),
                        SettingField.of("text", "string").note("part of an item's name or itemKey"),
                        SettingField.of("actor", "string").note("part of the login id of who made the change"),
                        SettingField.of("from", "string").note("first day, YYYY-MM-DD"),
                        SettingField.of("to", "string").note("last day, YYYY-MM-DD, inclusive"),
                        SettingField.of("page", "integer").note("the previous response's nextPage"),
                        SettingField.of("size", "integer").note("1 to 200, default " + DEFAULT_SIZE))));
    }

    @Override
    public List<SettingAction> buttons() {
        if (kinds.stream().noneMatch(VersionItemKind::restorable)) {
            return List.of();
        }
        return List.of(new SettingAction(RESTORE, "Set one item back to its shape in an earlier Resources Version, "
                + "through the item's own edit path under the roles of the person who presses it; it takes effect at "
                + "once and is recorded as a new Resources Version (itself restorable). One item per call; nothing "
                + "reverts the whole deployment to a time. Secrets (passwords, client secrets, secret headers) are "
                + "never set back. Where MCP Server approval is on, restoring an MCP Server requests that MCP Server "
                + "Version again, used once approved. The card shows each field's current and restored value. "
                + "Rejected before a card goes up: an entry this person cannot see, of another area's item, or "
                + "whyNotRestorable in view history.",
                List.of(SettingField.required("id", "string").note("entryId from this area's view history — the entry "
                        + "whose after shape the item goes back to"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        ResourcesHistoryArgs a = ReadToolResponse.bind(filters, ResourcesHistoryArgs.class);
        String entryId = blankToNull(a.entryId());
        if (entryId != null) {
            if (filters.values().stream().filter(Objects::nonNull).count() > 1) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "entryId reads one entry and "
                        + "takes no other filter.");
            }
            return ReadToolResponse.read(HISTORY, offset, () -> ResourcesVersionViews.entry(mine(entryId)));
        }
        if (blankToNull(a.at()) != null) {
            if (a.actor() != null || a.from() != null || a.to() != null || a.page() != null || a.size() != null) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "at reads the shapes in force "
                        + "then and takes only text besides.");
            }
            Instant at = instant(a.at());
            String text = blankToNull(a.text());
            return ReadToolResponse.read(HISTORY, offset, () -> {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("at", at.toString());
                out.put("items", versions.stateAt(VersionChain.RESOURCES, at, null).stream()
                        .filter(p -> kinds.contains(p.kind()))
                        .filter(p -> text == null || contains(p.label(), text) || contains(p.key(), text))
                        .map(ResourcesVersionViews::point).toList());
                return out;
            });
        }
        LocalDate from = date("from", a.from());
        LocalDate to = date("to", a.to());
        int page = a.page() == null ? 0 : Math.max(0, a.page());
        int size = a.size() == null ? DEFAULT_SIZE : a.size();
        return ReadToolResponse.read(HISTORY, offset, () -> {
            CheckpointVersionService.Page p = versions.list(VersionChain.RESOURCES, new CheckpointVersionService.Filter(
                    null, blankToNull(a.text()), blankToNull(a.actor()), from, to, kinds), page, size);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", p.total());
            out.put("page", p.page());
            out.put("size", p.size());
            out.put("items", p.items().stream().map(ResourcesVersionViews::row).toList());
            out.put("nextPage", (long) (p.page() + 1) * p.size() < p.total() ? p.page() + 1 : null);
            return out;
        });
    }

    @Override
    public String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        String entryId = blankToNull(args.id());
        if (entryId == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — an entryId from "
                    + SettingBundle.readOf(toolName) + " area " + area + ", view " + HISTORY);
        }
        if (state.confirms(args.confirm())) {
            return apply(entryId);
        }
        EntryView target = mine(entryId);
        Entry e = target.entry();
        if (!target.restorable()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Resources Version " + target.number()
                    + " cannot be restored: " + ResourcesVersionViews.whyNot(target.notRestorable()) + ".");
        }
        Map<String, Object> current = versions.latest(VersionChain.RESOURCES, e.key()).map(Entry::after).orElse(null);
        Said item = item(e);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.named(item, CardValue.word("value.restore.now"),
                CardValue.word("value.restore.asIn", "number", target.number())));
        changes.addAll(fieldChanges(e.kind(), current, e.after()));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(item.english()), changes,
                speech(item, e.kind(), target), screen, state, toolName,
                new EditSettingAreasArgs(null, area, RESTORE, entryId, null, null)));
    }

    private String apply(String entryId) {
        // 누른 사람으로 다시 잰다 — 보이는가, 이 영역의 항목인가. 되돌릴 수 있는가와 항목의 역할은 그 아래 restore 가 잰다.
        mine(entryId);
        EntryView now = dataOf(controller.restoreResource(entryId));
        Entry e = now.entry();
        Map<String, Object> data = new LinkedHashMap<>();
        String item = ResourcesVersionViews.kindName(e.kind()) + " " + e.label();
        if (entryId.equals(e.restoredFrom())) {
            data.put("message", item + " was set back; the restore is recorded as Resources Version " + now.number()
                    + ".");
        } else {
            // 승인이 켜진 배포의 MCP Server 는 그 MCP Server Version 을 다시 요청할 뿐이고, 새 건은 승인될 때 선다.
            data.put("message", item + ": the restore was requested and takes effect once it is approved; its "
                    + "Resources Version is recorded then.");
        }
        data.put("entryId", e.id());
        if (now.warnings() != null && !now.warnings().isEmpty()) data.put("warnings", now.warnings());
        return ToolResponse.success(data);
    }

    // 화면과 같은 컨트롤러로 읽는다 — 읽는 역할과 남의 Universe·API Key·Pipeline 항목을 가리는 것이 거기 있다.
    private EntryView mine(String entryId) {
        EntryView v = dataOf(controller.resource(entryId));
        if (!kinds.contains(v.entry().kind())) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "Resources Version " + v.number()
                    + " is of a " + ResourcesVersionViews.kindName(v.entry().kind()) + ", not an item of area " + area
                    + "; read and restore it in the area that changes it.");
        }
        return v;
    }

    private static CardSpeech speech(Said item, VersionItemKind kind, EntryView target) {
        return CardSpeech.of(Said.of("lead.restore", "item", item, "number", target.number()),
                Said.all(Said.of("effect.restore.recorded"), Said.of("effect.restore.secretsStay"),
                        kind == VersionItemKind.MCP_SERVER ? Said.of("effect.restore.mcpApproval") : null));
    }

    // 이름이 고정된 항목은 한국어 label 로 저장돼 있다 — 그 항목만 key 로 이름을 고르고, 그 밖은 저장된 label 이다.
    private static Said item(Entry e) {
        Said kind = Said.of("value.versionItemKind." + e.kind().name());
        if (e.kind() == VersionItemKind.TOOL_POLICY_DEFAULT) {
            return kind;
        }
        if (e.kind() == VersionItemKind.GUARDRAIL_MODE) {
            return e.universeId() == null ? kind
                    : Said.of("item.restore.inUniverse", "item", kind, "id", e.universeId());
        }
        return Said.of("item.restore.named", "kind", kind, "name", e.label());
    }

    // 칸마다 지금 값과 되돌릴 값 — 모습을 재지 않는 칸(MCP Server 의 revision)은 빼고, 같은 칸은 싣지 않는다.
    private static List<ConfirmRequiredData.Change> fieldChanges(VersionItemKind kind, Map<String, Object> current,
                                                                 Map<String, Object> target) {
        Map<String, Object> now = current == null ? Map.of() : current;
        Map<String, Object> then = target == null ? Map.of() : target;
        Set<String> fields = new LinkedHashSet<>(then.keySet());
        fields.addAll(now.keySet());
        fields.removeAll(kind.referenceFields());
        List<ConfirmRequiredData.Change> out = new ArrayList<>();
        for (String f : fields) {
            if (!Objects.equals(now.get(f), then.get(f))) {
                out.add(ConfirmRequiredData.Change.named(f, nameOf(f), value(f, now.get(f)), value(f, then.get(f))));
            }
        }
        return out;
    }

    // 문구가 없는 칸은 기록된 이름 그대로 선다 — 이력에는 지금 없는 칸도 있다.
    private static Said nameOf(String field) {
        String key = "item.restore." + field;
        return CardWords.has(key) ? Said.of(key) : Said.data(field);
    }

    private static CardValue value(String field, Object value) {
        if (value == null || value instanceof Collection<?> c && c.isEmpty()) {
            return CardValue.NONE;
        }
        if (value instanceof Collection<?> || value instanceof Map<?, ?>) {
            return CardValue.coded(JsonMappers.DEFAULT.valueToTree(value), spoken(field, value));
        }
        CardValue word = CardValue.code("restore." + field, value);
        return !word.coded() && value instanceof Boolean on ? CardValue.on(on) : word;
    }

    private static Said spoken(String field, Object value) {
        if (value instanceof Map<?, ?> m) {
            return Said.list(m.entrySet().stream().map(e -> Said.of("def.pair", "name",
                    nameOf(String.valueOf(e.getKey())), "value", spoken(String.valueOf(e.getKey()), e.getValue())))
                    .toList());
        }
        if (value instanceof Collection<?> many) {
            return Said.list(many.stream().map(v -> v instanceof Map<?, ?> || v instanceof Collection<?>
                    ? Said.of("def.grouped", "value", spoken(field, v)) : spoken(field, v)).toList());
        }
        CardValue one = value(field, value);
        return one.said() == null ? Said.of("value.none") : one.said();
    }

    private static boolean contains(String haystack, String needle) {
        return haystack != null && haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private static LocalDate date(String field, String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date like 2026-11-30");
        }
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    "at `" + value + "` is not an instant like 2026-11-30T09:00:00Z");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
