package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Users 화면 IdP 탭의 Request Attribute 이름 매핑 — IdP·호출자가 보내는 이름을 quvi 안의 이름에 맞춘다. 화면처럼 Universe Admin·
 * System Admin 이 읽고 System Admin 만 바꾼다: 배포에 하나뿐이라 모든 Universe 의 Access Rule·Assignment Condition·IdP 역할 매핑이 이
 * 이름을 읽는다.
 */
@Component
@RequiredArgsConstructor
public class AttributeMappingSettingArea implements SettingArea {

    static final String ENTRIES = "entries";

    private final AttributeMappingService attributeMappingService;

    @Override
    public String name() {
        return "attributeMapping";
    }

    @Override
    public String summary() {
        return "The Request Attribute name mapping of the whole deployment: which name an IdP or caller sends is read "
                + "as which name in Access Rules, Assignment Conditions and IdP role mappings (System Admin). set "
                + "replaces the whole list.";
    }

    @Override
    public String screen() {
        return "Users screen (IdP tab)";
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(ENTRIES, "array").note("The whole list, replacing it: [{\"source\": the name "
                + "sent, \"name\": the name used here (stored camelCase), \"list\": true if it can carry several "
                + "values}]. Names are compared ignoring separators and case, so dept_cd already reaches deptCd "
                + "without a line; a line is needed only where the names really differ. Two lines may not fold to "
                + "the same source or name. [] removes the mapping."));
    }

    @Override
    public Object read(SettingScope scope) {
        return attributeMappingService.current().entries();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        List<AttributeMappingDto.Entry> entries = entries(edit);
        for (AttributeMappingDto.Entry e : entries) {
            if (e.source() == null || e.source().isBlank() || e.name() == null || e.name().isBlank()) {
                throw SettingRefusal.invalid("Each line needs both source and name. Nothing was changed.");
            }
        }
        String from = shown(attributeMappingService.current().entries());
        String to = shown(entries);
        List<Change> changes = from.equals(to) ? List.of() : rows(attributeMappingService.current().entries(), entries);
        return SettingPlan.of(Said.of("value.attributeMapping"), changes)
                .effect(Said.of("effect.attributeMapping.set"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        return attributeMappingService.save(new AttributeMappingDto(entries(edit))).entries();
    }

    private static List<AttributeMappingDto.Entry> entries(SettingEdit edit) {
        if (!edit.has(ENTRIES)) {
            throw SettingRefusal.missing("set takes entries: the whole list ([] for none).");
        }
        if (!(edit.value(ENTRIES) instanceof List<?> list)) {
            throw SettingRefusal.invalid("entries is an array of {\"source\", \"name\", \"list\"}. Nothing was "
                    + "changed.");
        }
        List<AttributeMappingDto.Entry> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                throw SettingRefusal.invalid("Each entry is {\"source\", \"name\", \"list\"}. Nothing was changed.");
            }
            out.add(new AttributeMappingDto.Entry(text(m.get("source")), text(m.get("name")),
                    Boolean.TRUE.equals(m.get("list"))));
        }
        return out;
    }

    // 보내는 이름마다 한 줄 — 같은 이름을 두 번 적은 목록도 두 값을 함께 보인다.
    private static List<Change> rows(List<AttributeMappingDto.Entry> before, List<AttributeMappingDto.Entry> after) {
        Map<String, List<CardValue>> was = bySource(before);
        Map<String, List<CardValue>> will = bySource(after);
        Set<String> sources = new TreeSet<>(was.keySet());
        sources.addAll(will.keySet());
        List<Change> out = new ArrayList<>();
        for (String source : sources) {
            Change row = Change.named(ENTRIES + " " + source, Said.of("item.attributeMapping.source", "source", source),
                    was.get(source), will.get(source));
            out.add(Objects.equals(row.from(), row.to()) ? row.unchanged() : row);
        }
        out.sort(Comparator.comparing(c -> Boolean.TRUE.equals(c.kept())));
        return out;
    }

    private static Map<String, List<CardValue>> bySource(List<AttributeMappingDto.Entry> entries) {
        return entries.stream().sorted(Comparator.comparing(AttributeMappingDto.Entry::name))
                .collect(Collectors.groupingBy(AttributeMappingDto.Entry::source, Collectors.mapping(e -> e.list()
                        ? CardValue.word("value.attributeSeveral", "name", e.name()) : CardValue.of(e.name()),
                        Collectors.toList())));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String shown(List<AttributeMappingDto.Entry> entries) {
        return entries.isEmpty() ? "(none)" : entries.stream()
                .map(e -> e.source() + " → " + e.name() + (e.list() ? " (list)" : "")).sorted()
                .collect(Collectors.joining("; "));
    }
}
