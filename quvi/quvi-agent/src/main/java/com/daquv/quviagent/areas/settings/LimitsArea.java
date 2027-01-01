package com.daquv.quviagent.areas.settings;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.limit.LimitVersions;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.CardSecrets;

/**
 * Organization Limit 의 이력(BND-C2) — 한 순간이나 한 번호의 한도가 무엇이었는지. 읽기만 한다: 한도는 각자의 영역에서 바꾸고, 바꾼 것은 고치지도
 * 지우지도 못한다. 모든 줄을 읽는 사람만 연다(AU-C12). 화면이 없다 — 대화에서만 읽는다.
 */
@Component
class LimitsArea implements SettingArea {

    private static final int RECENT = 50;

    private final LimitVersions versions;
    private final AuditLogAccess auditLog;

    LimitsArea(LimitVersions versions, AuditLogAccess auditLog) {
        this.versions = versions;
        this.auditLog = auditLog;
    }

    @Override
    public String name() {
        return "limits";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "What the organization's limits on agents were at a time: what each Group narrows, who was added to each customer "
                + "domain, the switches of boxes and of people, the commands always asked about, and the deployment's PC file "
                + "settings. Read only. Without id: the " + RECENT + " latest changes, newest first, each with its version number, "
                + "limit, target, who changed it and when. With id: every limit as it stood at a version number (such as the "
                + "limitVersion of an Audit Log line) or at a time with its offset (such as 2026-12-22T15:00:00+09:00)";
    }

    @Override
    public String screen() {
        return "Limits";
    }

    @Override
    public boolean mayRead(String person) {
        return auditLog.readsAll(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return false;
    }

    @Override
    public Set<String> ops() {
        return Set.of();
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(String person) {
        return versions.recent(RECENT).stream().map(LimitsArea::row).toList();
    }

    @Override
    public Object detail(String person, String id) {
        LimitVersions.State state;
        if (id.chars().allMatch(c -> c >= '0' && c <= '9') && id.length() <= 18) {
            state = versions.at(Long.parseLong(id));
            if (state == null) {
                throw SettingRefusal.invalid("no limit version " + id);
            }
        } else {
            state = versions.at(time(id));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", state.no());
        out.put("limits", state.standing().stream().map(v -> {
            Map<String, Object> row = row(v);
            row.put("content", v.content());
            return row;
        }).toList());
        out.put("notRecorded", state.notRecorded().stream().map(LimitsArea::row).toList());
        out.put("note", "limits: each limit as its last change up to then left it. notRecorded: limits whose first recorded change "
                + "came later (that change is shown), so what they were at that time is not known: say so, never that there was no "
                + "limit. A limit in neither list has not been changed since changes are recorded; its own area shows it.");
        return out;
    }

    private static Instant time(String id) {
        try {
            return OffsetDateTime.parse(id).toInstant();
        } catch (DateTimeParseException e) {
            throw SettingRefusal.invalid("id is a version number, or a time with its offset like 2026-12-22T15:00:00+09:00");
        }
    }

    private static Map<String, Object> row(LimitVersions.Version v) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(v.no()));
        row.put("limit", v.limit());
        row.put("target", v.target());
        row.put("changedBy", v.changedBy());
        row.put("changedAt", v.changedAt().toString());
        return row;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        throw readOnly();
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        throw readOnly();
    }

    private static SettingRefusal readOnly() {
        return SettingRefusal.invalid("the history of limits is read only; each limit is changed in its own area");
    }
}
