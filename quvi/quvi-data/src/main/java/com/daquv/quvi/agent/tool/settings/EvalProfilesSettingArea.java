package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.service.eval.EvalProfileService.ATTRIBUTE_NAME;
import static com.daquv.quvi.service.eval.EvalProfileService.MAX_ATTRIBUTES;
import static com.daquv.quvi.service.eval.EvalProfileService.MAX_VALUES;
import static com.daquv.quvi.service.eval.EvalProfileService.MAX_VALUE_LENGTH;
import static com.daquv.quvi.service.eval.EvalProfileService.NAME;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.eval.EvalProfileDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sql.access.PlaceholderFiller;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Eval 화면의 Eval Profile — Universe 의 이름 붙은 Request Attribute 묶음의 더하기·고치기·삭제. 값이 실행한 사람의 Request
 * Attribute 를 대신하므로 쓰기는 System Admin 만이고, 그 화면을 여는 다른 역할은 읽기만 한다.
 */
@Component
@RequiredArgsConstructor
public class EvalProfilesSettingArea implements SettingArea {

    private final EvalProfileService service;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "evalProfiles";
    }

    @Override
    public Set<String> formerNames() {
        return Set.of("testProfiles");
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.EVAL;
    }

    @Override
    public String summary() {
        return "The Universe's Eval Profiles: named sets of Request Attributes that Eval loads instead of the "
                + "runner's for an Eval Case that names one — add, change the values, delete.";
    }

    @Override
    public String screen() {
        return "Eval screen's Eval Profiles";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    // 값을 적는 것은 남의 부서를 자칭하는 일이다 — Access Rule 을 고치지 못하는 Universe Admin 도 막는다(AS-A4).
    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string").requiredOnAdd()
                        .note("Letters, digits and _, at most 30 characters. An Eval Case names the Eval Profile by it, "
                                + "so there is no rename: delete and add again."),
                SettingField.of("attributes", "object").requiredOnAdd()
                        .note("Request Attribute name -> one value (string or number) or a list of them; [] or null "
                                + "means \"no such value\". Replaces the whole set. At least 1 and at most "
                                + MAX_ATTRIBUTES + " names (letters, digits, _ . : -; two names differing only in case "
                                + "or separators are refused), at most " + MAX_VALUES + " values per name, "
                                + MAX_VALUE_LENGTH + " characters per value, no backslash or control character."));
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (EvalProfileDto p : service.list(scope.universeId())) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", p.name());
            row.put("name", p.name());
            row.put("attributes", p.attributes());
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profiles", rows);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Map<String, Map<String, Object>> current = new LinkedHashMap<>();
        service.list(scope.universeId()).forEach(p -> current.put(p.name(), p.attributes()));
        if (SettingEdit.ADD.equals(edit.op())) {
            if (edit.id() != null) {
                throw SettingRefusal.invalid("add takes no id — pass the new Eval Profile's name in values.name.");
            }
            String name = name(edit.value("name"));
            if (current.containsKey(name)) {
                throw SettingRefusal.invalid("Eval Profile " + name + " already exists; to change its values use "
                        + "update with id " + name + ".");
            }
            Map<String, Object> attributes = attributes(edit);
            List<Change> changes = new ArrayList<>();
            changes.add(Change.of("name", null, name));
            attributes.forEach((k, v) -> changes.add(attribute(k, null, shown(v))));
            return SettingPlan.of(name, changes).effect(Said.of("effect.evalProfiles.add"));
        }
        String name = edit.id() == null ? null : edit.id().strip();
        if (name == null || !current.containsKey(name)) {
            throw SettingRefusal.notFound("Eval Profile in this Universe", edit.id());
        }
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (!edit.values().isEmpty()) {
                throw SettingRefusal.invalid("delete takes only the id.");
            }
            long inUse = service.referencingCases(scope.universeId(), name);
            if (inUse > 0) {
                throw SettingRefusal.invalid(inUse + " Eval Case(s) on main or a Branch name Eval Profile " + name
                        + ". Change their Eval Profile first.");
            }
            return SettingPlan.of(name, List.of(Change.deleted(name))).effect(Said.of("effect.evalProfiles.delete"));
        }
        if (edit.has("name") && !name.equals(String.valueOf(edit.value("name")).strip())) {
            throw SettingRefusal.invalid("There is no rename: an Eval Case names the Eval Profile by its name. Delete "
                    + name + " and add the new name.");
        }
        if (!edit.has("attributes")) {
            throw SettingRefusal.missing("update takes attributes — the whole new set of Request Attributes.");
        }
        Map<String, Object> before = current.get(name);
        Map<String, Object> after = attributes(edit);
        Set<String> keys = new LinkedHashSet<>(before.keySet());
        keys.addAll(after.keySet());
        List<Change> changes = new ArrayList<>();
        for (String k : keys) {
            Object from = before.get(k);
            Object to = after.get(k);
            if (!Objects.equals(from, to)) {
                changes.add(attribute(k, from == null ? null : shown(from),
                        to == null ? CardValue.word("value.removed") : shown(to)));
            }
        }
        return SettingPlan.of(name, changes).effect(Said.of("effect.evalProfiles.update"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        if (SettingEdit.DELETE.equals(edit.op())) {
            String name = edit.id().strip();
            service.delete(universeId, name);
            return Map.of("deleted", name);
        }
        String name = SettingEdit.ADD.equals(edit.op()) ? edit.text("name").strip() : edit.id().strip();
        EvalProfileDto saved = service.save(universeId, name, attributesValue(edit));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.name());
        out.put("name", saved.name());
        out.put("attributes", saved.attributes());
        return out;
    }

    private static String name(Object raw) {
        String name = raw instanceof String s ? s.strip() : "";
        if (!NAME.matcher(name).matches()) {
            throw raw == null ? SettingRefusal.missing("name is required: letters, digits and _, at most 30 characters.")
                    : SettingRefusal.invalid("name is letters, digits and _, at most 30 characters: " + raw);
        }
        return name;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> attributesValue(SettingEdit edit) {
        return (Map<String, Object>) edit.value("attributes");
    }

    // EvalProfileService 의 normalizeAttributes 와 같은 판정과 같은 저장 모양(값 하나는 글자, 여럿은 글자 목록, null 은 빈 목록).
    private static Map<String, Object> attributes(SettingEdit edit) {
        Object raw = edit.value("attributes");
        if (raw != null && !(raw instanceof Map<?, ?>)) {
            throw SettingRefusal.invalid("attributes is an object: Request Attribute name -> value or list of values.");
        }
        Map<?, ?> map = (Map<?, ?>) raw;
        if (map == null || map.isEmpty()) {
            throw SettingRefusal.missing("attributes needs at least one Request Attribute.");
        }
        if (map.size() > MAX_ATTRIBUTES) {
            throw SettingRefusal.invalid("attributes has " + map.size() + " names; at most " + MAX_ATTRIBUTES + ".");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> folded = new HashSet<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String name = e.getKey() == null ? "" : String.valueOf(e.getKey()).strip();
            if (!ATTRIBUTE_NAME.matcher(name).matches()) {
                throw SettingRefusal.invalid("A Request Attribute name is letters, digits and _ . : - only: "
                        + e.getKey());
            }
            if (!folded.add(RequestAttributes.normalize(name))) {
                throw SettingRefusal.invalid("Request Attribute " + name + " differs from another name only in case "
                        + "or separators; they would fill as one.");
            }
            out.put(name, value(name, e.getValue()));
        }
        return out;
    }

    private static Object value(String name, Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection<?> list) {
            if (list.size() > MAX_VALUES) {
                throw SettingRefusal.invalid("Request Attribute " + name + " has " + list.size() + " values; at most "
                        + MAX_VALUES + ".");
            }
            List<String> out = new ArrayList<>(list.size());
            for (Object v : list) {
                out.add(scalar(name, v));
            }
            return out;
        }
        return scalar(name, value);
    }

    private static String scalar(String name, Object value) {
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw SettingRefusal.invalid("Request Attribute " + name + " takes a string or number, or a list of them.");
        }
        String text = value.toString();
        if (text.length() > MAX_VALUE_LENGTH) {
            throw SettingRefusal.invalid("A value of Request Attribute " + name + " is " + text.length()
                    + " characters; at most " + MAX_VALUE_LENGTH + ".");
        }
        if (!PlaceholderFiller.safe(text)) {
            throw SettingRefusal.invalid("A value of Request Attribute " + name + " has a backslash or control "
                    + "character, which would stay unfilled at run time.");
        }
        return text;
    }

    private static Change attribute(String name, CardValue from, CardValue to) {
        return Change.named(name, Said.of("item.requestAttribute", "name", name), from, to);
    }

    // 빈 목록은 「그런 값이 없다」는 값이고 값 하나짜리 목록은 값 하나와 다른 저장이다 — 카드에서도 갈린다.
    private static CardValue shown(Object value) {
        if (value instanceof Collection<?> list) {
            String joined = String.join(", ", list.stream().map(String::valueOf).toList());
            return new CardValue("[" + joined + "]", list.isEmpty() ? Said.of("value.noSuchValue")
                    : Said.of("value.valueList", "values", joined), false);
        }
        return "".equals(value) ? new CardValue("", Said.of("value.emptyText"), false) : CardValue.of(value);
    }
}
