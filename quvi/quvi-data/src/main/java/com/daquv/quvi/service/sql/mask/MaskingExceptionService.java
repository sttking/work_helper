package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.SettingColumnsMigration;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Masking Exception — Universe 하나에 한 표: (관리 화면 묶음, 역할) 마다 원본 또는 가림. Semantic Column 마다 두지 않는다.
 *
 * <p>Universe 설정 행의 {@code masking_exception} 컬럼에 산다 — Version 을 따라가지 않아 저장하면 다음 읽기부터 모든
 * Branch 에 걸린다. 캐시하지 않는다: 이중화 배포에서 저장을 받지 않은 인스턴스가 옛 표로 가리면 안 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MaskingExceptionService {

    public enum Choice { ORIGINAL, MASK }

    /** (묶음 → 역할 → 선택). 칸이 없으면 그 역할의 기본 판정이다. */
    public record Table(Map<AdminScreenGroup, Map<QuviRole, Choice>> cells, boolean unreadable) {

        static final Table EMPTY = new Table(Map.of(), false);
        static final Table UNREADABLE = new Table(Map.of(), true);

        Choice cell(AdminScreenGroup group, QuviRole role) {
            Map<QuviRole, Choice> row = cells.get(group);
            return row == null ? null : row.get(role);
        }
    }

    // 컬럼 길이. 키가 모두 enum 이라 다 채워도 그 절반이 안 된다 — 넘는다면 묶음이나 역할이 늘어난 것이라 사용자에게 돌리지 않는다.
    public static final int MAX_JSON_BYTES = 500;
    private static final TypeReference<Map<String, Map<String, String>>> BODY = new TypeReference<>() {};

    private final UniverseConfigRepository universeConfigRepository;
    private final SettingService settingService;
    // 옛 칸에서 옮겨 오기 전의 표를 비었다고 읽지 않게 묻는 곳 — 생성자 밖에서 받는다. 없으면(Spring 밖 조립) 옛 칸을 보지 않는다.
    private SettingColumnsMigration oldPlace;

    @Autowired(required = false)
    void setOldPlace(SettingColumnsMigration oldPlace) {
        this.oldPlace = oldPlace;
    }

    @Transactional(readOnly = true)
    public Table read(Long universeId) {
        if (universeId == null) return Table.EMPTY;
        String json = universeConfigRepository.findById(universeId).map(UniverseConfig::getMaskingException).orElse(null);
        if (json == null || json.isBlank()) {
            if (oldPlace != null && oldPlace.maskingExceptionInOldPlace(universeId)) {
                log.warn("Masking Exception 이 아직 옛 자리에 있어 일반 사용자 판정으로 가림 (universeId={})", universeId);
                return Table.UNREADABLE;
            }
            return Table.EMPTY;
        }
        try {
            return new Table(parse(JsonMappers.DEFAULT.readValue(json, BODY)), false);
        } catch (Exception e) {
            // 표를 못 읽으면 누가 원본·가림이었는지 모른다 — 그 묶음의 모든 사람을 일반 사용자 판정으로 가린다.
            log.warn("Masking Exception 을 읽지 못해 일반 사용자 판정으로 가림 (universeId={}): {}",
                    universeId, e.getClass().getSimpleName());
            return Table.UNREADABLE;
        }
    }

    /** 빈 표면 지운다. 묶음을 열지 않는 역할·모르는 값은 저장 전에 거부한다. */
    @Transactional
    public Table save(Long universeId, Map<String, Map<String, String>> raw) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "지금 서 있는 Universe 가 설정되지 않았습니다.");
        }
        Map<AdminScreenGroup, Map<QuviRole, Choice>> cells;
        try {
            cells = parse(raw == null ? Map.of() : raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        }
        String json;
        try {
            json = cells.isEmpty() ? null : JsonMappers.DEFAULT.writeValueAsString(wire(cells));
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Masking Exception 을 저장할 수 없습니다.");
        }
        if (json != null && Utf8Text.exceedsBytes(json, MAX_JSON_BYTES)) {
            throw new IllegalStateException("Masking Exception table does not fit its column: " + json.length() + " chars");
        }
        if (json == null) {
            universeConfigRepository.findById(universeId).ifPresent(row -> {
                row.setMaskingException(null);
                universeConfigRepository.save(row);
            });
            return Table.EMPTY;
        }
        universeConfigRepository.editRow(universeId, row -> row.setMaskingException(json));
        return new Table(cells, false);
    }

    /** 화면이 그릴 모양 — 묶음마다 여는 역할과 지금 표. */
    public Map<String, Object> view(Table table, boolean editable) {
        List<Map<String, Object>> groups = new ArrayList<>();
        for (AdminScreenGroup group : AdminScreenGroup.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("group", group.name());
            row.put("roles", group.openedBy().stream().map(Enum::name).toList());
            groups.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("editable", editable);
        out.put("unreadable", table.unreadable());
        out.put("groups", groups);
        out.put("exceptions", wire(table.cells()));
        return out;
    }

    public MaskingView viewOf(AdminScreenGroup group, String userId, Collection<QuviRole> roles) {
        Long universeId = userId == null ? null : settingService.universeIdOf(userId);
        return resolve(read(universeId), group, roles);
    }

    @PostConstruct
    void register() {
        MaskingViewer.useExceptions(this::viewOf);
    }

    /**
     * 역할은 더해진다 — 이 묶음을 여는 역할 중 하나라도 원본이면 원본. 예외가 하나도 없으면 역할의 기본 판정이고, 있는데
     * 원본이 없으면(모두 가림) 일반 사용자 판정이다: 일반 사용자 판정이 Masking 이 걸린 모든 컬럼을 가린다.
     */
    static MaskingView resolve(Table table, AdminScreenGroup group, Collection<QuviRole> roles) {
        Set<QuviRole> openers = group.openersAmong(roles);
        if (table.unreadable() && !openers.isEmpty()) return MaskingView.CUSTOMER;
        boolean any = false;
        for (QuviRole role : openers) {
            Choice choice = table.cell(group, role);
            if (choice == Choice.ORIGINAL) return MaskingView.ORIGINAL;
            if (choice != null) any = true;
        }
        return any ? MaskingView.CUSTOMER : MaskingView.defaultOf(MaskingViewer.isOperator(roles));
    }

    private static Map<AdminScreenGroup, Map<QuviRole, Choice>> parse(Map<String, Map<String, String>> raw) {
        Map<AdminScreenGroup, Map<QuviRole, Choice>> out = new EnumMap<>(AdminScreenGroup.class);
        raw.forEach((groupName, row) -> {
            AdminScreenGroup group = enumOf(AdminScreenGroup.class, groupName, "관리 화면 묶음");
            if (row == null) return;
            Map<QuviRole, Choice> cells = new EnumMap<>(QuviRole.class);
            row.forEach((roleName, choiceName) -> {
                if (choiceName == null || choiceName.isBlank()) return;
                QuviRole role = enumOf(QuviRole.class, roleName, "역할");
                if (!group.opens(role)) {
                    throw new IllegalArgumentException(role.name() + " 은(는) " + group.name() + " 묶음을 열지 않습니다.");
                }
                cells.put(role, enumOf(Choice.class, choiceName, "선택"));
            });
            if (!cells.isEmpty()) out.put(group, cells);
        });
        return out;
    }

    private static Map<String, Map<String, String>> wire(Map<AdminScreenGroup, Map<QuviRole, Choice>> cells) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        cells.forEach((group, row) -> {
            Map<String, String> wired = new LinkedHashMap<>();
            row.forEach((role, choice) -> wired.put(role.name(), choice.name()));
            out.put(group.name(), wired);
        });
        return out;
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String name, String what) {
        try {
            return Enum.valueOf(type, name == null ? "" : name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("알 수 없는 " + what + ": " + name);
        }
    }
}
