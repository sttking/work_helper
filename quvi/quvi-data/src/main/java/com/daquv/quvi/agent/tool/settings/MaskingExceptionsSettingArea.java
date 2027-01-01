package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService.Choice;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService.Table;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 이 Universe 의 Masking Exception — Semantic Layer 화면의 표와 같은 service 로 (관리 화면 묶음, 역할) 칸 하나씩 바꾼다.
 * 읽기는 그 표를 여는 curation reader, 쓰기는 System Admin 만이다.
 */
@Component
@RequiredArgsConstructor
public class MaskingExceptionsSettingArea implements SettingArea {

    static final String GROUP = "group";
    static final String ROLE = "role";
    static final String CHOICE = "choice";

    private static final List<String> GROUPS = Arrays.stream(AdminScreenGroup.values()).map(Enum::name).toList();
    private static final List<String> CHOICES = Arrays.stream(Choice.values()).map(Enum::name).toList();

    private final MaskingExceptionService service;

    @Override
    public String name() {
        return "maskingExceptions";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SEMANTIC_LAYER;
    }

    @Override
    public String summary() {
        return "Masking Exceptions of this Universe: per admin screen group and role, whether people see SQL results "
                + "on those screens original or masked, instead of what Masking decides (System Admin changes them).";
    }

    @Override
    public String screen() {
        return "Semantic Layer screen (Masking Exception)";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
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
        return List.of(
                SettingField.of(GROUP, "string").oneOf(GROUPS).note("The admin screen group; set changes one cell, "
                        + "so group and role are both needed"),
                SettingField.of(ROLE, "string").note("A role the group opens — the group's roles in ListTables area maskingExceptions "
                        + "value.groups"),
                SettingField.of(CHOICE, "string").oneOf(CHOICES).note("null clears the cell, back to the role's "
                        + "default judgement"));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> view = new LinkedHashMap<>(service.view(service.read(scope.universeId()),
                AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)));
        // 영역 응답이 editable 을 따로 싣는다 — 두 벌이 갈리지 않게 뺀다.
        view.remove("editable");
        return view;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Cell cell = cell(edit);
        Table now = service.read(scope.universeId());
        Choice from = current(now, cell.group(), cell.role());
        Said name = Said.of("item.maskingExceptions.cell",
                "group", CardValue.code(GROUP, cell.group()).said(), "role", CardValue.code(ROLE, cell.role()).said());
        List<ConfirmRequiredData.Change> changes = from == cell.choice() ? List.of()
                : List.of(ConfirmRequiredData.Change.named(cell.group() + " · " + cell.role(), name, shown(from),
                shown(cell.choice())));
        return SettingPlan.of(name, changes).effect(Said.of("effect.maskingExceptions"))
                .warning(now.unreadable() ? Said.of("warn.maskingExceptions.unreadable") : null);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Cell cell = cell(edit);
        Map<String, Map<String, String>> next = new LinkedHashMap<>();
        service.read(scope.universeId()).cells().forEach((group, row) -> {
            Map<String, String> wired = new LinkedHashMap<>();
            row.forEach((role, choice) -> wired.put(role.name(), choice.name()));
            next.put(group.name(), wired);
        });
        Map<String, String> row = next.computeIfAbsent(cell.group().name(), g -> new LinkedHashMap<>());
        if (cell.choice() == null) {
            row.remove(cell.role().name());
        } else {
            row.put(cell.role().name(), cell.choice().name());
        }
        Map<String, Object> view = new LinkedHashMap<>(service.view(service.save(scope.universeId(), next), true));
        view.remove("editable");
        return view;
    }

    private record Cell(AdminScreenGroup group, QuviRole role, Choice choice) {
    }

    private static Cell cell(SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("maskingExceptions is one table; set takes group and role, not an id.");
        }
        String groupName = upper(edit.text(GROUP));
        String roleName = upper(edit.text(ROLE));
        if (groupName == null || roleName == null || !edit.has(CHOICE)) {
            throw SettingRefusal.missing("set takes group, role and choice (null clears the cell). Nothing was "
                    + "changed.");
        }
        if (!GROUPS.contains(groupName)) {
            throw SettingRefusal.invalid("group is one of " + GROUPS + ", not " + groupName + ". Nothing was changed.");
        }
        AdminScreenGroup group = AdminScreenGroup.valueOf(groupName);
        QuviRole role = QuviRole.parse(roleName).filter(group::opens).orElseThrow(() -> SettingRefusal.invalid(
                groupName + " is opened by " + group.openedBy().stream().map(Enum::name).toList() + ", not "
                        + roleName + ", so a cell for it would do nothing. Nothing was changed."));
        String choiceName = upper(edit.text(CHOICE));
        if (choiceName != null && !CHOICES.contains(choiceName)) {
            throw SettingRefusal.invalid("choice is one of " + CHOICES + " or null, not " + choiceName
                    + ". Nothing was changed.");
        }
        return new Cell(group, role, choiceName == null ? null : Choice.valueOf(choiceName));
    }

    private static Choice current(Table table, AdminScreenGroup group, QuviRole role) {
        Map<QuviRole, Choice> row = table.cells().get(group);
        return row == null ? null : row.get(role);
    }

    private static CardValue shown(Choice choice) {
        return choice == null ? CardValue.word("value.choice.none") : CardValue.code(CHOICE, choice);
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.strip().toUpperCase(Locale.ROOT);
    }
}
