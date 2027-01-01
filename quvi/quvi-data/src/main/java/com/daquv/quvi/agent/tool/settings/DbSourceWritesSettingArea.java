package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DB Source 마다의 쓰기 설정 — DB Sources 화면의 그 설정과 같은 {@link WriteSettingService} 로, 그 화면처럼 System Admin 만 읽고
 * 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class DbSourceWritesSettingArea implements SettingArea {

    static final String ENABLED = "enabled";

    private final DbSourceService dbSourceService;
    private final WriteSettingService writes;
    private final UniverseService universeService;

    @Override
    public String name() {
        return "dbSourceWrites";
    }

    @Override
    public String summary() {
        return "Writes per DB Source: whether a statement that is not read-only may run on it once a person approves "
                + "it; off by default (System Admin).";
    }

    @Override
    public String screen() {
        return "DB Sources screen (Writes)";
    }

    @Override
    public Set<QuviRole> readers() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(ENABLED, "boolean").note("On lets ExecuteSql ask a person to approve a "
                + "statement that is not read-only on this DB Source; what it can change is still bounded by the DB "
                + "Source account's grants"));
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DbSourceResponseDto dto : dbSourceService.getConnections(scope.userId())) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", String.valueOf(dto.getId()));
            row.put("label", dto.getLabel());
            row.put("dbType", dto.getDbType());
            row.put("connectionType", dto.getConnectionType());
            row.put(ENABLED, writes.current(dto.getId()));
            dbSourceService.findById(dto.getId()).map(DbSourceWritesSettingArea::cannotTurnOn)
                    .ifPresent(why -> row.put("cannotTurnOn", why));
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        DbSource source = stored(edit);
        boolean next = enabled(edit);
        if (next) {
            String cannot = cannotTurnOn(source);
            if (cannot != null) {
                throw SettingRefusal.invalid("Writes cannot be on for this DB Source: " + cannot
                        + " Nothing was changed.");
            }
        }
        boolean before = writes.current(source.getId());
        List<Change> changes = new ArrayList<>();
        if (before != next) {
            changes.add(Change.named(ENABLED, Said.of("item.dbSourceWrites.enabled"), before, next));
        }
        int universes = universeService.universeIdsForDbConnection(source.getId()).size();
        String label = dbSourceService.labelsByConnectionId().getOrDefault(source.getId(), "#" + source.getId());
        return SettingPlan.of(label, changes)
                .lead(Said.of(next ? "lead.dbSourceWrites.on" : "lead.dbSourceWrites.off", "target", label))
                .effect(Said.of(next ? "effect.dbSourceWrites.on" : "effect.dbSourceWrites.off",
                        "universes", universes));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        DbSource source = stored(edit);
        writes.save(source.getId(), enabled(edit));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(source.getId()));
        row.put(ENABLED, writes.current(source.getId()));
        return row;
    }

    // 저장의 판정(위임 연결인가, 파일 기반인가)과 같은 두 물음이다.
    private static String cannotTurnOn(DbSource source) {
        if (!source.supports(DbTransport.Operation.WRITE_TRANSACTION)) {
            return source.isProxy()
                    ? "a PROXY connection runs statements under the gateway's own account and rules, so no account "
                            + "this server can name bounds a write."
                    : "this server does not run a write in one transaction over " + source.transport() + " (" + source.getDbType()
                            + ").";
        }
        if (source.usesFilePathCoordinate()) {
            return source.getDbType() + " is a file-based data source and opens read-only.";
        }
        return null;
    }

    // 하나뿐인 칸이라 빠뜨린 것을 저장된 값으로 채우지 않는다 — 켤지 끌지를 묻지 않은 카드는 바꿀 것이 없다.
    private static boolean enabled(SettingEdit edit) {
        if (!edit.has(ENABLED)) {
            throw SettingRefusal.missing("enabled is required: true to turn writes on, false to turn them off.");
        }
        if (!(edit.value(ENABLED) instanceof Boolean b)) {
            throw SettingRefusal.invalid(ENABLED + " is true or false. Nothing was changed.");
        }
        return b;
    }

    private DbSource stored(SettingEdit edit) {
        String id = edit.id();
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a DB Source id ReadResources returned for area " + name()
                    + ".");
        }
        try {
            return dbSourceService.findById(Long.valueOf(id.strip()))
                    .orElseThrow(() -> SettingRefusal.notFound("DB Source", id));
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound("DB Source", id);
        }
    }
}
