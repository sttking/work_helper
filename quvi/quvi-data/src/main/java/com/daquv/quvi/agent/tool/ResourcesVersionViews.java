package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.PointItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 설정 영역의 view history·op restore 와 Universe 도구가 agent 에게 보이는 Resources Version 의 모양. 모습(before·after)은 기록된
 * 그대로라 비밀값이 없다 — 기록이 바뀐 비밀 칸의 이름만 싣는다.
 */
final class ResourcesVersionViews {

    private ResourcesVersionViews() {
    }

    /** 목록의 한 줄 — 모습 대신 바뀐 칸 이름만. 모습은 view entry 로 읽는다. */
    static Map<String, Object> row(EntryView v) {
        Entry e = v.entry();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("entryId", e.id());
        m.put("number", v.number());
        m.put("at", e.at());
        m.put("actor", e.actor());
        m.put("kind", e.kind());
        m.put("item", e.label());
        m.put("itemKey", e.key());
        if (e.universeId() != null) m.put("universeId", e.universeId());
        m.put("op", e.op());
        m.put("changed", changedFields(e.before(), e.after()));
        if (e.secrets() != null && !e.secrets().isEmpty()) m.put("secretsChanged", e.secrets());
        if (e.restoredFrom() != null) m.put("restoredFrom", e.restoredFrom());
        if (e.note() != null) m.put("note", e.note());
        m.put("restorable", v.restorable());
        if (!v.restorable()) m.put("whyNotRestorable", whyNot(v.notRestorable()));
        return m;
    }

    static Map<String, Object> entry(EntryView v) {
        Map<String, Object> m = row(v);
        m.put("before", v.entry().before());
        m.put("after", v.entry().after());
        return m;
    }

    static Map<String, Object> point(PointItem p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("itemKey", p.key());
        m.put("item", p.label());
        m.put("kind", p.kind());
        m.put("state", p.state());
        m.put("deleted", p.state() == null && !p.unreadable());
        if (p.unreadable()) m.put("unreadable", true);
        m.put("lastNumber", p.lastNumber());
        m.put("lastAt", p.lastAt());
        return m;
    }

    // RestoreBlock 의 key 마다 agent 에게 하는 말 — RestoreBlock 의 한국어 문구는 화면·거절용이다.
    static String whyNot(String key) {
        if (key == null) return null;
        return switch (key) {
            case "kind" -> "this kind is recorded only and never reverted (a Universe's assembly, name or dissolution, "
                    + "an API Key, or a Pipeline, whose earlier definition would run unconfirmed: it is saved again); "
                    + "it is changed on its own screen";
            case "deletedEntry" -> "this entry records a deletion, so it has no shape to revert to";
            case "latestUnreadable" -> "the item's last Resources Version cannot be read, so its current shape is "
                    + "unknown; it is changed on its own screen";
            case "itemDeleted" -> "the resource has been deleted, and a revert never re-creates a deleted resource";
            case "current" -> "the item already has this shape";
            case "secretOnly" -> "this entry changed only a secret, and a revert never sets a secret back";
            case "retypePassword" -> "the DB Source's password destination differs from now, so a person re-enters "
                    + "the password on the DB Source screen";
            default -> key;
        };
    }

    static String kindName(VersionItemKind kind) {
        return switch (kind) {
            case UNIVERSE -> "Universe";
            case UNIVERSE_ASSIGNMENT -> "Assignment Condition";
            case TABLE_OWNER -> "Semantic Table Owner";
            case DB_SOURCE -> "DB Source";
            case EXECUTE_AS -> "Execute as subject";
            case WRITES -> "Writes";
            case MCP_SERVER -> "MCP Server";
            case TOOL_POLICY -> "Tool Policy";
            case TOOL_POLICY_DEFAULT -> "Tool Policy default";
            case GUARDRAIL_RULE -> "Guardrail rule";
            case GUARDRAIL_MODE -> "Guardrail mode";
            case ATTRIBUTE_MAPPING -> "Request Attribute name mapping";
            case API_KEY -> "API Key";
            case PIPELINE -> "Pipeline";
            default -> kind.name();
        };
    }

    /** 두 모습에서 값이 다른 칸 — 없던 항목이면 값이 있는 칸 모두, 지운 항목이면 있던 칸 모두. */
    static List<String> changedFields(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> a = before == null ? Map.of() : before;
        Map<String, Object> b = after == null ? Map.of() : after;
        Set<String> keys = new LinkedHashSet<>(a.keySet());
        keys.addAll(b.keySet());
        List<String> out = new ArrayList<>();
        for (String k : keys) {
            if (!Objects.equals(a.get(k), b.get(k))) out.add(k);
        }
        return out;
    }
}
