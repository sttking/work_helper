package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DB Source 마다의 Execute as subject — DB Sources 화면의 그 설정과 같은 {@link ExecuteAsSettingService} 로, 그 화면처럼 System
 * Admin 만 읽고 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class DbSourceExecuteAsSettingArea implements SettingArea {

    static final String ENABLED = "enabled";
    static final String ROLE_TEMPLATE = "roleTemplate";
    static final String LOWERCASE = "lowercase";

    private final DbSourceService dbSourceService;
    private final ExecuteAsSettingService executeAs;
    private final UniverseService universeService;

    @Override
    public String name() {
        return "dbSourceExecuteAs";
    }

    @Override
    public String summary() {
        return "Execute as subject per DB Source: whether its queries switch the session to the DB role of the person "
                + "they run for, and how that role is named (System Admin).";
    }

    @Override
    public String screen() {
        return "DB Sources screen (Execute as subject)";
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
        return List.of(
                SettingField.of(ENABLED, "boolean"),
                SettingField.of(ROLE_TEMPLATE, "string").note("The DB role name, with " + ExecuteAsSettingDto.USER_ID_TOKEN
                        + " where the person's user id goes (e.g. r_" + ExecuteAsSettingDto.USER_ID_TOKEN + "); at most "
                        + ExecuteAsSettingService.ROLE_TEMPLATE_MAX_BYTES + " bytes"),
                SettingField.of(LOWERCASE, "boolean").note("Lower-cases the role name the template makes"));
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
            try {
                ExecuteAsSettingDto now = executeAs.current(dto.getId());
                row.put(ENABLED, now.isEnabled());
                row.put(ROLE_TEMPLATE, now.roleTemplate());
                row.put(LOWERCASE, now.isLowercase());
            } catch (BusinessException unreadable) {
                // 화면도 읽지 못한 설정을 꺼짐으로 접지 않는다 — 켜져 있을지 모른다.
                row.put("unreadable", unreadable.getMessage());
            }
            dbSourceService.findById(dto.getId()).map(DbSourceExecuteAsSettingArea::cannotTurnOn)
                    .ifPresent(why -> row.put("cannotTurnOn", why));
            rows.add(row);
        }
        return rows;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        DbSource source = stored(edit);
        ExecuteAsSettingDto before = currentOrNull(source);
        ExecuteAsSettingDto next = merged(before, edit);
        if (next.isEnabled()) {
            String cannot = cannotTurnOn(source);
            if (cannot != null) {
                throw SettingRefusal.invalid("Execute as subject cannot be on for this DB Source: " + cannot
                        + " Nothing was changed.");
            }
            String template = next.roleTemplate() == null ? "" : next.roleTemplate().strip();
            if (!template.contains(ExecuteAsSettingDto.USER_ID_TOKEN)) {
                throw SettingRefusal.invalid("roleTemplate must hold " + ExecuteAsSettingDto.USER_ID_TOKEN + " where "
                        + "the person's user id goes; without it every person runs as one role. Nothing was changed.");
            }
            if (template.getBytes(StandardCharsets.UTF_8).length > ExecuteAsSettingService.ROLE_TEMPLATE_MAX_BYTES) {
                throw SettingRefusal.invalid("roleTemplate is at most " + ExecuteAsSettingService.ROLE_TEMPLATE_MAX_BYTES
                        + " bytes. Nothing was changed.");
            }
        }
        List<Change> changes = new ArrayList<>();
        boolean wasOn = before != null && before.isEnabled();
        if (before == null || wasOn != next.isEnabled()) {
            changes.add(Change.named(ENABLED, Said.of("item.dbSourceExecuteAs.enabled"),
                    before == null ? CardValue.word("value.unreadable") : CardValue.on(wasOn), next.isEnabled()));
        }
        if (next.isEnabled()) {
            String fromTemplate = before == null || !wasOn ? "" : String.valueOf(before.roleTemplate());
            if (!fromTemplate.equals(next.roleTemplate().strip())) {
                changes.add(Change.of(ROLE_TEMPLATE, before == null || !wasOn ? null : before.roleTemplate(),
                        next.roleTemplate().strip()));
            }
            boolean fromLower = before != null && wasOn && before.isLowercase();
            if (fromLower != next.isLowercase()) {
                changes.add(Change.of(LOWERCASE, fromLower, next.isLowercase()));
            }
        }
        int universes = universeService.universeIdsForDbConnection(source.getId()).size();
        String label = dbSourceService.labelsByConnectionId().getOrDefault(source.getId(), "#" + source.getId());
        SettingPlan plan = SettingPlan.of(label, changes).effect(Said.of(next.isEnabled()
                ? "effect.dbSourceExecuteAs.on" : "effect.dbSourceExecuteAs.off", "universes", universes));
        return before != null && wasOn == next.isEnabled() ? plan : plan.lead(Said.of(next.isEnabled()
                ? "lead.dbSourceExecuteAs.on" : "lead.dbSourceExecuteAs.off", "target", label));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        DbSource source = stored(edit);
        // 보내지 않은 칸은 저장이 저장된 값으로 채운다 — 화면이 보내는 것과 같은 모양이다.
        ExecuteAsSettingDto saved = executeAs.save(source, new ExecuteAsSettingDto(
                edit.has(ENABLED) ? bool(edit, ENABLED) : null,
                edit.has(ROLE_TEMPLATE) ? edit.text(ROLE_TEMPLATE) : null,
                edit.has(LOWERCASE) ? bool(edit, LOWERCASE) : null));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(source.getId()));
        row.put(ENABLED, saved.isEnabled());
        row.put(ROLE_TEMPLATE, saved.roleTemplate());
        row.put(LOWERCASE, saved.isLowercase());
        return row;
    }

    // 저장의 판정(전송 방식이 session 주체를 바꿀 수 있는가, 방언에 전환 문장이 있는가)과 같은 두 물음이다.
    private static String cannotTurnOn(DbSource source) {
        DbTransport.Support transport = source.transport().support(DbTransport.Operation.SESSION_SUBJECT_SWITCH);
        if (!transport.available()) {
            return source.getConnectionType() + " connections cannot switch the session's subject.";
        }
        if (!ExecuteAsSettingService.supports(source.getDbType())) {
            return source.getDbType() + " has no statement that switches the session's role.";
        }
        return null;
    }

    private ExecuteAsSettingDto currentOrNull(DbSource source) {
        try {
            return executeAs.current(source.getId());
        } catch (BusinessException unreadable) {
            return null;
        }
    }

    // 저장과 같다: 주지 않은 칸은 저장된 값. 저장된 값을 읽지 못하면 켤지 끌지를 함께 받아야 한다.
    private static ExecuteAsSettingDto merged(ExecuteAsSettingDto before, SettingEdit edit) {
        Boolean enabled = edit.has(ENABLED) ? bool(edit, ENABLED) : null;
        String template = edit.has(ROLE_TEMPLATE) ? edit.text(ROLE_TEMPLATE) : null;
        Boolean lowercase = edit.has(LOWERCASE) ? bool(edit, LOWERCASE) : null;
        if (before == null) {
            if (enabled == null) {
                throw SettingRefusal.invalid("The stored Execute as subject setting cannot be read, so whether it is "
                        + "on cannot be kept: pass enabled too. Nothing was changed.");
            }
            return new ExecuteAsSettingDto(enabled, template, lowercase);
        }
        return new ExecuteAsSettingDto(enabled != null ? enabled : before.enabled(),
                template != null ? template : before.roleTemplate(),
                lowercase != null ? lowercase : before.lowercase());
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

    private static boolean bool(SettingEdit edit, String field) {
        if (!(edit.value(field) instanceof Boolean b)) {
            throw SettingRefusal.invalid(field + " is true or false. Nothing was changed.");
        }
        return b;
    }
}
