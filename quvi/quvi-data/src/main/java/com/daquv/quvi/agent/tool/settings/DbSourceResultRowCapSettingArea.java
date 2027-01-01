package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.ResultRowCapService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * DB Source 마다의 결과 행 상한 — DB Sources 화면의 그 설정과 같은 {@link ResultRowCapService} 로, 그 화면처럼 System Admin 만
 * 읽고 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class DbSourceResultRowCapSettingArea implements SettingArea {

    static final String CAP = "cap";

    private final DbSourceService dbSourceService;
    private final ResultRowCapService resultRowCaps;
    private final UniverseService universeService;

    @Override
    public String name() {
        return "dbSourceResultRowCap";
    }

    @Override
    public String summary() {
        return "Result row cap per DB Source: a statement whose result has more rows than this is refused whole, "
                + "never cut; unlimited by default (System Admin).";
    }

    @Override
    public String screen() {
        return "DB Sources screen (Result row cap)";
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
        return List.of(SettingField.of(CAP, "integer").note("The most rows a result may have on this DB Source; null "
                + "makes it unlimited. A statement a person or an agent wrote whose result has more rows is refused "
                + "and no row of it is returned. Statements this server builds itself (table preview, profiling) are not "
                + "judged."));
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
            row.put(CAP, resultRowCaps.current(dto.getId()));
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        DbSource source = stored(edit);
        Long next = requested(edit);
        Long before = resultRowCaps.current(source.getId());
        List<Change> changes = new ArrayList<>();
        if (!Objects.equals(before, next)) {
            changes.add(Change.of(CAP, shown(before), shown(next)));
        }
        int universes = universeService.universeIdsForDbConnection(source.getId()).size();
        return SettingPlan.of(dbSourceService.labelsByConnectionId().getOrDefault(source.getId(),
                        "#" + source.getId()), changes)
                .effect(next == null ? Said.of("effect.dbSourceResultRowCap.unlimited", "universes", universes)
                        : Said.of("effect.dbSourceResultRowCap.capped", "n", next, "universes", universes));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        DbSource source = stored(edit);
        Long saved = resultRowCaps.save(source.getId(), requested(edit));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(source.getId()));
        row.put(CAP, saved);
        return row;
    }

    // 하나뿐인 칸이라 빠뜨린 것을 무제한으로 읽지 않는다 — 보안 요구로 건 상한이 값을 빠뜨린 카드 하나로 풀리면 안 된다.
    private static Long requested(SettingEdit edit) {
        if (!edit.has(CAP)) {
            throw SettingRefusal.missing("cap is required: the most rows a result may have, or null for unlimited.");
        }
        Object v = edit.value(CAP);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.longValue() < 1) {
            throw SettingRefusal.invalid(CAP + " is a whole number of at least 1, or null for unlimited. "
                    + "Nothing was changed.");
        }
        return n.longValue();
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

    private static CardValue shown(Long cap) {
        return cap == null ? CardValue.word("value.unlimited") : CardValue.word("value.rowCount", "n", cap);
    }
}
