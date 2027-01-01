package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Universe 의 Semantic Table Owner. 그 Universe 안의 운영이라 범위 게이트를 받는다 — 남의 범위의 오너는 그리로 서야
 * 고친다. 필요한 승인 수는 여기 없다 — 둘째 사람을 요구할지는 Universe 설정이 아니라 역할(Approver·Maintainer)이
 * 정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlTableOwnerService implements UserDeletionParticipant {

    private final UniverseRepository universeRepository;
    private final SlTableOwnerRepository ownerRepository;
    private final SemanticTableRepository tableRepository;
    private final UserRepository userRepository;
    private final UserRoleService userRoleService;
    private final SettingService settingService;
    private final UniverseScopeGuard scopeGuard;
    private final UniverseService universeService;
    private final SlVersionQueryService queryService;
    private final CheckpointVersionService versions;
    private final SemanticTablePhysicalTables physicalTables;

    public record OwnerView(String userId, String userNm, String kind) {
    }

    /** {@code dbName}·{@code schemaName} 은 저장된 값 그대로다 — 비어 있으면 그 소스의 기본값이다. */
    public record TableOwners(Long sourceId, String dbName, String schemaName, String tableName, String semanticTableName,
                              List<OwnerView> owners) {
    }

    public record Governance(Long universeId, List<TableOwners> tables) {
    }

    public record OwnerInput(String userId, String kind) {
    }

    /**
     * 활성 main 의 Semantic Table 마다 그 오너. main 에 없는 Semantic Table 의 오너 행(지워진 Semantic Table)도 목록 끝에 남긴다 — 같은
     * 테이블의 Semantic Table 이 다시 들어오면 그 오너가 다시 걸리기 때문에, 보여 주지 않으면 숨은 요건이 된다.
     */
    @Transactional(readOnly = true)
    public Governance governanceOf(Long universeId) {
        scopeGuard.requireUniverse(universeId);
        if (!universeRepository.existsById(universeId)) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        List<SlTableOwner> rows = ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId);
        Map<SemanticTablePhysicalTables.Coordinate, List<OwnerView>> ownersByTable = new LinkedHashMap<>();
        for (SlTableOwner row : rows) {
            String userNm = userRepository.findLive(row.getUserId()).map(User::getUserNm).orElse(row.getUserId());
            ownersByTable.computeIfAbsent(tableOf(defaults, row), k -> new ArrayList<>())
                    .add(new OwnerView(row.getUserId(), userNm, row.getKind().name()));
        }
        List<TableOwners> semanticTables = new ArrayList<>();
        Set<SemanticTablePhysicalTables.Coordinate> seen = new LinkedHashSet<>();
        queryService.findMainVersion(universeId).ifPresent(main -> {
            for (SemanticTable semanticTable : tableRepository.findByVersionIdOrderByNameAsc(main.getVersionId())) {
                SemanticTablePhysicalTables.Coordinate table = defaults.of(semanticTable);
                if (seen.add(table)) {
                    semanticTables.add(new TableOwners(semanticTable.getUniverseSourceId(), semanticTable.getDbName(), semanticTable.getSchemaName(),
                            semanticTable.getTableName(), semanticTable.getName(), ownersByTable.getOrDefault(table, List.of())));
                }
            }
        });
        for (SlTableOwner row : rows) {
            SemanticTablePhysicalTables.Coordinate table = tableOf(defaults, row);
            if (seen.add(table)) {
                semanticTables.add(new TableOwners(row.getUniverseSourceId(), row.getDbName(), row.getSchemaName(),
                        row.getTableName(), null, ownersByTable.getOrDefault(table, List.of())));
            }
        }
        return new Governance(universeId, semanticTables);
    }

    /** 오너 행이 가리키는 물리 테이블 — Semantic Table 과 같은 규칙으로 견준다. */
    public static SemanticTablePhysicalTables.Coordinate tableOf(SemanticTablePhysicalTables.Defaults defaults, SlTableOwner row) {
        return defaults.of(row.getUniverseSourceId(), row.getDbName(), row.getSchemaName(), row.getTableName());
    }

    private static List<Map<String, Object>> ownerState(List<SlTableOwner> owners) {
        return owners.stream()
                .sorted(Comparator.comparing(SlTableOwner::getUserId))
                .map(o -> VersionState.of("userId", o.getUserId(), "kind", o.getKind() == null ? null : o.getKind().name()))
                .toList();
    }

    /**
     * Semantic Table 하나의 오너를 통째로 갈아 끼운다. 빈 목록이면 그 Semantic Table 의 오너가 없어진다. 빈 {@code dbName}·
     * {@code schemaName} 은 그 소스의 기본값이다 — 기본값을 적어 보내도 비워 둔 오너 행과 같은 테이블이다.
     *
     * <p>오너는 그 Universe 에 서 있고, 판정 표면에 닿을 수 있어야 한다(Semantic Layer 역할이나 Universe Admin) — 승인할
     * 길이 없는 사람을 오너로 두면 그 Semantic Table 이 바뀌는 PR 은 영영 merge 되지 않는다.
     */
    @Transactional
    public Governance replaceOwners(Long universeId, Long sourceId, String dbName, String schemaName, String tableName,
                                    List<OwnerInput> owners) {
        return replaceOwners(null, universeId, sourceId, dbName, schemaName, tableName, owners);
    }

    /**
     * {@link #replaceOwners(Long, Long, String, String, String, List)} 와 같은 저장이되 Resources Version 의 {@code itemKey}
     * 항목에 남는다. 좌표는 되돌릴 모습의 것이다.
     */
    @Transactional
    public Governance restoreOwners(String itemKey, Long universeId, Long sourceId, String dbName, String schemaName,
                                    String tableName, List<OwnerInput> owners) {
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Entry latest = versions.latest(VersionItemKind.TABLE_OWNER.chain(), itemKey).orElse(null);
        // 비워 둔 database·schema 로 남은 옛 모습은 소스의 기본값이 바뀐 뒤 다른 테이블을 가리킨다 — 그대로 쓰면 이 항목의
        // 테이블이 아니라 남의 테이블의 오너를 갈아 끼운다.
        if (latest != null && !tableOf(defaults, sourceId, latest)
                .equals(defaults.of(sourceId, dbName, schemaName, tableName))) {
            Map<String, Object> now = stateOf(latest);
            return replaceOwners(itemKey, universeId, sourceId, text(now.get("dbName")), text(now.get("schemaName")),
                    tableNameOf(sourceId, latest), owners);
        }
        return replaceOwners(itemKey, universeId, sourceId, dbName, schemaName, tableName, owners);
    }

    private Governance replaceOwners(String itemKey, Long universeId, Long sourceId, String dbName, String schemaName,
                                     String tableName, List<OwnerInput> owners) {
        // 오너 행에는 유일 키가 없다 — 읽기 전에 Universe 행을 잠그지 않으면 같은 테이블을 동시에 저장한 두 사람이 같은 옛 행을
        // 읽고 각자 새 행을 넣어 같은 오너가 두 줄이 되고, 진 쪽의 Resources Version 앞 모습도 실제와 어긋난다.
        universeRepository.lockForTableOwnerWrite(universeId);
        scopeGuard.requireUniverse(universeId);
        AuthContext.requireUniverseAdminAccess();
        if (sourceId == null || tableName == null || tableName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Semantic Table 의 소스와 테이블 이름이 필요합니다.");
        }
        String table = tableName.strip();
        String db = Strings.stripToNull(dbName);
        String schema = Strings.stripToNull(schemaName);
        String actor = AuthContext.getCurrentUserId();
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        SemanticTablePhysicalTables.Coordinate target = defaults.of(sourceId, db, schema, table);
        List<SlTableOwner> previous = ownerRepository
                .findByUniverseIdAndUniverseSourceIdAndTableNameIgnoreCase(universeId, sourceId, table).stream()
                .filter(row -> tableOf(defaults, row).equals(target))
                .toList();
        List<Entry> items = versions.latestOfKind(VersionItemKind.TABLE_OWNER);
        // 철자는 저장된 행, 없으면 항목의 마지막 모습을 따른다 — 요청 철자로 쓰면 대소문자만 다른 저장이 다른 모습으로 남는다.
        String keyTable = previous.isEmpty()
                ? recordedItem(items, defaults, universeId, target).map(e -> tableNameOf(sourceId, e)).orElse(table)
                : previous.get(0).getTableName();
        List<SlTableOwner> incoming = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (OwnerInput input : owners == null ? List.<OwnerInput>of() : owners) {
            if (input == null || input.userId() == null || !seen.add(input.userId())) {
                continue;
            }
            User user = userRepository.findLive(input.userId())
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            "사용자를 찾을 수 없습니다: " + input.userId()));
            if (!Objects.equals(settingService.universeIdOf(user.getUserId()), universeId)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        user.getUserId() + " 님은 이 Universe 에 속해 있지 않습니다.");
            }
            if (!canJudgePr(userRoleService.rolesOf(user))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        user.getUserId() + " 님은 PR 을 판정할 수 없습니다 — Semantic Layer 역할(Editor 이상)이나 "
                                + "Universe Admin 이 있어야 Semantic Table Owner 가 될 수 있습니다.");
            }
            incoming.add(SlTableOwner.builder()
                    .universeId(universeId)
                    .universeSourceId(sourceId)
                    .dbName(db)
                    .schemaName(schema)
                    .tableName(keyTable)
                    .userId(user.getUserId())
                    .kind(parseKind(input.kind()))
                    .createdBy(actor)
                    .build());
        }
        // 오너 행은 이 Universe 의 DB Source binding 의 자식이고 DB FK 가 없다 — 없거나 남의 Universe 의 binding 을 가리키는
        // 행은 기본 좌표가 빈 값으로 풀려 조용히 아무 테이블도 지키지 않는다. 비우기는 새 행을 만들지 않으니 그대로 둔다.
        if (!incoming.isEmpty() && !Objects.equals(universeId, universeService.universeIdOfBinding(sourceId))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "소스가 이 Universe 의 DB Source 가 아니라 Semantic Table Owner 를 둘 수 없습니다: " + sourceId);
        }
        // 앞 모습의 좌표는 저장된 행의 것이다 — 요청의 좌표로 적으면 비운 schema 를 적은 schema 로만 바꾼 저장이 남지 않고, 항목의
        // 마지막 모습이 소스의 기본값이 바뀐 뒤 다른 테이블을 가리킨다.
        Map<String, Object> before = previous.isEmpty() ? itemState(sourceId, db, schema, keyTable, previous)
                : itemState(sourceId, previous.get(0).getDbName(), previous.get(0).getSchemaName(), keyTable, previous);
        ownerRepository.deleteAll(previous);
        ownerRepository.flush();
        ownerRepository.saveAll(incoming);
        versions.record(versionItem(itemKey != null ? itemKey : itemKey(items, defaults, universeId, target, keyTable),
                        defaults, universeId, target, db, schema, table),
                before, itemState(sourceId, db, schema, keyTable, incoming));
        log.info("Semantic Table Owner 갈아 끼움: universeId={}, table={}, owners={}, by={}",
                universeId, target, seen, actor);
        return governanceOf(universeId);
    }

    /**
     * 오너가 PR 을 판정할 수 있는 역할인가({@code roles} 는 펼친 역할). 오너를 둘 때와 오너의 판정을 셀 때 같은 잣대다.
     */
    public static boolean canJudgePr(Set<QuviRole> roles) {
        return roles.contains(QuviRole.SL_EDITOR) || roles.contains(QuviRole.UNIVERSE_ADMIN);
    }

    /**
     * 범위가 해체될 때 그 범위의 Semantic Table Owner 를 지운다. 오너가 있던 semantic table 마다 지운 것으로 남긴다 — 이 축보다 오래됐거나 그 뒤로 고친
     * 적 없는 항목도 직전 모습이 남는다(처음 기록이면 출처 모르는 모습이 먼저 선다).
     */
    @Transactional
    public void deleteFor(Long universeId) {
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Map<SemanticTablePhysicalTables.Coordinate, List<SlTableOwner>> byTable = new LinkedHashMap<>();
        for (SlTableOwner row : ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId)) {
            byTable.computeIfAbsent(tableOf(defaults, row), k -> new ArrayList<>()).add(row);
        }
        List<Entry> items = byTable.isEmpty() ? List.of() : versions.latestOfKind(VersionItemKind.TABLE_OWNER);
        byTable.forEach((target, rows) -> {
            SlTableOwner first = rows.get(0);
            Long sourceId = first.getUniverseSourceId();
            String table = first.getTableName();
            versions.record(versionItem(itemKey(items, defaults, universeId, target, table), defaults, universeId, target,
                            first.getDbName(), first.getSchemaName(), table),
                    itemState(sourceId, first.getDbName(), first.getSchemaName(), table, rows), null);
        });
        ownerRepository.deleteByUniverseId(universeId);
    }

    /**
     * 지워지는 사람을 모든 Semantic Table Owner 에서 뺀다. 그 사람이 오너였던 semantic table 마다 앞 모습(그 사람 포함)과 뒤 모습(뺀
     * 것)을 남긴다 — 행만 지우면 사슬과 시점 보기가 지운 사람을 여전히 오너로 보인다.
     */
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        List<SlTableOwner> held = ownerRepository.findByUserId(userId);
        if (held.isEmpty()) {
            return;
        }
        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Map<String, SlTableOwner> tables = new LinkedHashMap<>();
        for (SlTableOwner row : held) {
            tables.putIfAbsent(row.getUniverseId() + "|" + tableOf(defaults, row), row);
        }
        List<Entry> items = versions.latestOfKind(VersionItemKind.TABLE_OWNER);
        for (SlTableOwner first : tables.values()) {
            Long universeId = first.getUniverseId();
            Long sourceId = first.getUniverseSourceId();
            String table = first.getTableName();
            SemanticTablePhysicalTables.Coordinate target = tableOf(defaults, first);
            List<SlTableOwner> owners = ownerRepository
                    .findByUniverseIdAndUniverseSourceIdAndTableNameIgnoreCase(universeId, sourceId, table).stream()
                    .filter(row -> tableOf(defaults, row).equals(target))
                    .toList();
            List<SlTableOwner> remaining = owners.stream().filter(o -> !userId.equals(o.getUserId())).toList();
            versions.record(versionItem(itemKey(items, defaults, universeId, target, table), defaults, universeId, target,
                            first.getDbName(), first.getSchemaName(), table),
                    itemState(sourceId, first.getDbName(), first.getSchemaName(), table, owners),
                    itemState(sourceId, first.getDbName(), first.getSchemaName(), table, remaining));
        }
        ownerRepository.deleteByUserId(userId);
    }

    /**
     * 그 물리 테이블의 Resources Version 항목 key. 이미 기록된 항목이 있으면 그 key 다 — key 의 글자는 항목이 처음 설 때의
     * 기본 schema 와 철자를 담고 있어, 다시 지으면 소스의 기본값이 바뀐 뒤 같은 테이블에 항목이 하나 더 선다.
     *
     * <p>새 항목은 소스의 기본 database·schema 에 있으면 {@code owner:<u>:<소스>:<table>}, 아니면 뒤에
     * {@code @<database>.<schema>} 를 단다.
     */
    private static String itemKey(List<Entry> items, SemanticTablePhysicalTables.Defaults defaults, Long universeId,
                                  SemanticTablePhysicalTables.Coordinate target, String table) {
        Optional<Entry> recorded = recordedItem(items, defaults, universeId, target);
        if (recorded.isPresent()) {
            return recorded.get().key();
        }
        Set<String> taken = items.stream().map(Entry::key).collect(Collectors.toSet());
        // 되돌리기는 테이블을 key 가 아니라 state 에서 읽는다 — table 이름에 ':'·'@' 가 있어도 갈라 읽을 일이 없다.
        String plain = keyPrefix(universeId, target.universeSourceId()) + table;
        if (target.equals(defaults.of(target.universeSourceId(), null, null, table)) && !taken.contains(plain)) {
            return plain;
        }
        // 기본값이 바뀌면 지금 지은 key 를 다른 테이블의 항목이 이미 쓰고 있을 수 있다 — 겹쳐 쓰면 두 테이블의 이력이 섞인다.
        String elsewhere = plain + "@" + Objects.toString(target.database(), "") + "." + Objects.toString(target.schema(), "");
        String key = elsewhere;
        for (int n = 2; taken.contains(key); n++) {
            key = elsewhere + "#" + n;
        }
        return key;
    }

    /** 그 물리 테이블의 항목 — 예전에 둘로 갈린 테이블이면 나중에 남은 쪽이다. */
    private static Optional<Entry> recordedItem(List<Entry> items, SemanticTablePhysicalTables.Defaults defaults,
                                                Long universeId, SemanticTablePhysicalTables.Coordinate target) {
        Long sourceId = target.universeSourceId();
        String prefix = keyPrefix(universeId, sourceId);
        return items.stream()
                .filter(e -> e.key().startsWith(prefix) && tableOf(defaults, sourceId, e).equals(target))
                .max(Comparator.comparing(Entry::id));
    }

    private static String keyPrefix(Long universeId, Long sourceId) {
        return "owner:" + universeId + ":" + sourceId + ":";
    }

    private static SemanticTablePhysicalTables.Coordinate tableOf(SemanticTablePhysicalTables.Defaults defaults,
                                                                  Long sourceId, Entry item) {
        Map<String, Object> state = stateOf(item);
        return defaults.of(sourceId, text(state.get("dbName")), text(state.get("schemaName")), tableNameOf(sourceId, item));
    }

    // 테이블 이름이 없는 옛 모습은 key 의 나머지가 그 이름이다.
    private static String tableNameOf(Long sourceId, Entry item) {
        String recorded = text(stateOf(item).get("tableName"));
        return recorded != null ? recorded : item.key().substring(keyPrefix(item.universeId(), sourceId).length());
    }

    private static Map<String, Object> stateOf(Entry item) {
        return item.after() != null ? item.after() : item.before();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private VersionItem versionItem(String key, SemanticTablePhysicalTables.Defaults defaults, Long universeId,
                                    SemanticTablePhysicalTables.Coordinate target, String db, String schema, String table) {
        String universeName = universeRepository.findById(universeId).map(u -> u.getName()).orElse("#" + universeId);
        boolean atDefault = target.equals(defaults.of(target.universeSourceId(), null, null, table));
        String label = atDefault ? table : qualified(db, schema, table);
        return VersionItem.of(VersionItemKind.TABLE_OWNER, key,
                universeName + " · " + label + " · Semantic Table Owner", universeId);
    }

    private static Map<String, Object> itemState(Long sourceId, String db, String schema, String table,
                                                 List<SlTableOwner> owners) {
        return VersionState.of("sourceId", sourceId, "dbName", db, "schemaName", schema, "tableName", table,
                "owners", ownerState(owners));
    }

    private static String qualified(String db, String schema, String table) {
        return Stream.of(db, schema, table).filter(Objects::nonNull).collect(Collectors.joining("."));
    }

    private static SlOwnerKind parseKind(String kind) {
        if (kind == null || kind.isBlank()) {
            return SlOwnerKind.BUSINESS;
        }
        try {
            return SlOwnerKind.valueOf(kind.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "오너 구분은 BUSINESS·IT 중 하나입니다.");
        }
    }
}
