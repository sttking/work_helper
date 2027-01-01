package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.service.sl.SlTableOwnerService.OwnerInput;
import com.daquv.quvi.service.sl.SlTableOwnerService.OwnerView;
import com.daquv.quvi.service.sl.SlTableOwnerService.TableOwners;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 이 Universe 의 Semantic Table Owner — Universes 화면의 Semantic Layer 승인 창과 같은 service 로 Semantic Table 하나씩 갈아 끼운다. */
@Component
@RequiredArgsConstructor
public class TableOwnersSettingArea implements SettingArea {

    static final String OWNERS = "owners";

    private static final List<String> KINDS = Arrays.stream(SlOwnerKind.values()).map(Enum::name).toList();

    private final SlTableOwnerService ownerService;
    private final UniverseScopeGuard scopeGuard;
    private final UserRoleService userRoleService;
    private final SettingService settingService;

    @Override
    public String name() {
        return "tableOwners";
    }

    @Override
    public String summary() {
        return "Semantic Table Owners of this Universe: who must approve a Pull Request that changes each semantic "
                + "table (business or IT). update replaces one semantic table's owners.";
    }

    @Override
    public String screen() {
        return "Universes screen (Semantic Layer approval)";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(OWNERS, "array").note("The whole owner list of the semantic table, replacing "
                + "it: [{\"userId\": ..., \"kind\": one of " + KINDS + " (BUSINESS when left out)}]; [] leaves it with "
                + "no owner. An owner is a live account of this Universe holding a Semantic Layer role or Universe "
                + "Admin, so they can judge the Pull Request."));
    }

    @Override
    public Object read(SettingScope scope) {
        return ownerService.governanceOf(scope.universeId()).tables().stream().map(TableOwnersSettingArea::row)
                .toList();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        TableOwners table = find(scope, edit.id());
        List<OwnerInput> owners = owners(edit);
        List<String> refused = new ArrayList<>();
        for (OwnerInput o : owners) {
            String why = refusal(scope.universeId(), o.userId());
            if (why != null) {
                refused.add(o.userId() + " " + why);
            }
        }
        if (!refused.isEmpty()) {
            throw SettingRefusal.invalid("Not a possible Semantic Table Owner: " + String.join("; ", refused)
                    + ". An owner is a live account of this Universe with a Semantic Layer role or Universe Admin. "
                    + "Nothing was changed.");
        }
        CardValue from = shown(table.owners().stream().map(o -> new OwnerInput(o.userId(), o.kind())).toList());
        CardValue to = shown(owners);
        List<ConfirmRequiredData.Change> changes = Objects.equals(from.raw(), to.raw()) ? List.of()
                : List.of(ConfirmRequiredData.Change.of(OWNERS, from, to));
        return SettingPlan.of(label(table), changes)
                .effect(Said.all(Said.of("effect.universeAtOnce"), Said.of("effect.tableOwners.openPullRequests"),
                        Said.of(owners.isEmpty() ? "effect.tableOwners.none" : "effect.tableOwners.some")));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        scopeGuard.requireUniverse(scope.universeId());
        TableOwners table = find(scope, edit.id());
        SlTableOwnerService.Governance saved = ownerService.replaceOwners(scope.universeId(), table.sourceId(),
                table.dbName(), table.schemaName(), table.tableName(), owners(edit));
        String id = idOf(table);
        return saved.tables().stream().filter(t -> idOf(t).equals(id)).findFirst().map(TableOwnersSettingArea::row)
                .orElse(null);
    }

    // 화면의 판정과 같다 — 마지막 판정은 저장이 한다(SlTableOwnerService#replaceOwners).
    private String refusal(Long universeId, String userId) {
        Set<QuviRole> roles = userRoleService.rolesOfUserId(userId);
        if (!Objects.equals(settingService.universeIdOf(userId), universeId)) {
            return "is not a live account of this Universe";
        }
        if (!roles.contains(QuviRole.SL_EDITOR) && !roles.contains(QuviRole.UNIVERSE_ADMIN)) {
            return "holds neither a Semantic Layer role nor Universe Admin, so cannot judge a Pull Request";
        }
        return null;
    }

    private TableOwners find(SettingScope scope, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a semantic table id ReadResources returned for area "
                    + name() + ".");
        }
        return ownerService.governanceOf(scope.universeId()).tables().stream().filter(t -> idOf(t).equals(id))
                .findFirst().orElseThrow(() -> SettingRefusal.notFound("semantic table", id));
    }

    // 같은 사람을 두 번 적으면 저장은 앞의 것만 쓴다 — 카드도 그렇게 보인다.
    private static List<OwnerInput> owners(SettingEdit edit) {
        if (!edit.has(OWNERS)) {
            throw SettingRefusal.missing("update takes owners: the whole owner list ([] for none). Nothing was "
                    + "changed.");
        }
        if (!(edit.value(OWNERS) instanceof List<?> list)) {
            throw SettingRefusal.invalid("owners is an array of {\"userId\", \"kind\"}. Nothing was changed.");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<OwnerInput> out = new ArrayList<>();
        for (Object o : list) {
            String userId = o instanceof Map<?, ?> m && m.get("userId") instanceof String s && !s.isBlank()
                    ? s.strip() : null;
            if (userId == null) {
                throw SettingRefusal.invalid("Each owner is {\"userId\": ..., \"kind\": ...} with a userId. Nothing "
                        + "was changed.");
            }
            Object rawKind = ((Map<?, ?>) o).get("kind");
            String kind = rawKind == null || String.valueOf(rawKind).isBlank() ? SlOwnerKind.BUSINESS.name()
                    : String.valueOf(rawKind).strip().toUpperCase(Locale.ROOT);
            if (!KINDS.contains(kind)) {
                throw SettingRefusal.invalid("kind is one of " + KINDS + ", not " + rawKind + ". Nothing was changed.");
            }
            if (seen.add(userId)) {
                out.add(new OwnerInput(userId, kind));
            }
        }
        return out;
    }

    private static Map<String, Object> row(TableOwners t) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", idOf(t));
        row.put("semanticTableName", t.semanticTableName());
        row.put("universeSourceId", t.sourceId());
        row.put("dbName", t.dbName());
        row.put("schemaName", t.schemaName());
        row.put("tableName", t.tableName());
        List<Map<String, Object>> owners = new ArrayList<>();
        for (OwnerView o : t.owners()) {
            Map<String, Object> owner = new LinkedHashMap<>();
            owner.put("userId", o.userId());
            owner.put("userNm", o.userNm());
            owner.put("kind", o.kind());
            owners.add(owner);
        }
        row.put(OWNERS, owners);
        return row;
    }

    // 오너는 Version 을 가로지르는 좌표(소스·database·schema·테이블)로 Semantic Table 을 가리킨다 — 그 좌표를 이어 id 로 쓴다.
    private static String idOf(TableOwners t) {
        return t.sourceId() + "|" + Objects.toString(t.dbName(), "") + "|" + Objects.toString(t.schemaName(), "")
                + "|" + t.tableName();
    }

    private static Said label(TableOwners t) {
        String physical = Arrays.asList(t.dbName(), t.schemaName(), t.tableName()).stream().filter(Objects::nonNull)
                .collect(Collectors.joining("."));
        return t.semanticTableName() == null ? Said.of("target.tableOwners.notOnMain", "table", physical)
                : Said.data(t.semanticTableName() + " (" + physical + ")");
    }

    private static CardValue shown(List<OwnerInput> owners) {
        return CardValue.of(owners.stream().sorted(Comparator.comparing(OwnerInput::userId))
                .map(o -> CardValue.coded(o.userId() + " (" + o.kind() + ")", Said.of("value.tableOwner", "user",
                        o.userId(), "kind", CardValue.code("ownerKind", o.kind()).said()))).toList());
    }
}
