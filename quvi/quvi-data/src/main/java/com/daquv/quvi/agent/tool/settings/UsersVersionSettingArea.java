package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionChain;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Users Version — 계정 항목이 바뀐 기록을 Access Admin 과 Auditor 가 읽는다. 되돌리기는 없다: 되돌리려면 계정·역할을 써야 하고 그
 * 주인은 quring 이다.
 */
@Component
@RequiredArgsConstructor
public class UsersVersionSettingArea implements SettingArea {

    // 기록은 쌓이기만 한다 — 최근 것부터 이만큼을 읽힌다. 더 앞의 기록은 화면의 Users Version 탭이 거른다.
    static final int RECENT = 100;

    private static final Set<QuviRole> READERS = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR));

    private final CheckpointVersionService versions;

    @Override
    public String name() {
        return "usersVersions";
    }

    @Override
    public String summary() {
        return "Users Version: the latest " + RECENT + " records of changes to accounts, newest first, each with its before "
                + "and after. This server records only an account's Universe assignment now; the other records are from "
                + "before accounts, roles and Signup Codes moved to the agent server, whose own history holds the changes made there.";
    }

    @Override
    public String screen() {
        return "Users screen (Users Version tab)";
    }

    @Override
    public Set<QuviRole> readers() {
        return READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return Set.of();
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
    public Object read(SettingScope scope) {
        CheckpointVersionService.Page page = versions.list(VersionChain.USERS,
                new CheckpointVersionService.Filter(null, null, null, null, null), null, 0, RECENT);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.total());
        out.put("records", page.items().stream().map(UsersVersionSettingArea::row).toList());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        throw SettingRefusal.invalid(readOnly());
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        throw SettingRefusal.invalid(readOnly());
    }

    private static String readOnly() {
        return "usersVersions is read only; accounts and roles are changed, and set back, on the agent server.";
    }

    private static Map<String, Object> row(EntryView v) {
        Entry e = v.entry();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", e.id());
        row.put("number", v.number());
        row.put("at", e.at());
        row.put("actor", e.actor());
        row.put("kind", e.kind());
        row.put("item", e.label());
        row.put("op", e.op());
        row.put("before", e.before());
        row.put("after", e.after());
        if (e.secrets() != null && !e.secrets().isEmpty()) {
            row.put("secretsChanged", e.secrets());
        }
        row.put("restorable", v.restorable());
        if (v.notRestorable() != null) {
            row.put("notRestorable", v.notRestorable());
        }
        if (v.warnings() != null && !v.warnings().isEmpty()) {
            row.put("warnings", v.warnings());
        }
        return row;
    }
}
