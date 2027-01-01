package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import com.daquv.quvi.util.InListChunks;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Code Mapping 을 Version 축에 올린다 — version 이 없던 옛 행을 Universe 의 <b>모든</b> version 에 나눠 싣는다.
 * 값을 옮기는 일이라 changeset 이 아니라 기동 러너다. 옛 행(version_id 가 빈 mapping)이 남은 Universe 에서만 돈다.
 *
 * <ul>
 *   <li>mapping 정의와 수기 값은 active main·branch·PR 이 열린 branch·지난 main 커밋 전부로 복사한다. 지난 커밋도
 *       받는 이유: revert 의 대상이라, 비어 있으면 revert 가 Code Mapping 을 통째로 비운다.</li>
 *   <li>수집 값과 수집 상태는 (Universe, 수집 쿼리, 담당자) 의 수집 한 벌로 옮긴다 — version 들이 함께 쓴다.
 *       수집 쿼리가 없는 mapping 의 수집 값은 key 가 없어 옮기지 못한다(읽히지도 않는다).</li>
 *   <li>그 뒤 옛 행을 지운다. version 이 하나도 없는 Universe 의 옛 행은 그대로 두고, 그 Universe 에 첫 main 이 생길 때
 *       옮긴다({@link LegacyVersionAxisAdoption}).</li>
 * </ul>
 *
 * <p>순서: 시퀀스 보정({@code SequenceSyncRunner}, order 0) 뒤, Code Mapping 캐시를 데우는 러너(기본 순서) 앞.
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class CodeMappingVersionAxisMigration implements ApplicationRunner {

    private static final String TABLE = "quvi_code_mapping";
    private static final String STATUS_COLUMN = "last_collection_status";

    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final CodeCollectionRepository codeCollectionRepository;
    private final CodeAutoValueRepository codeAutoValueRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final ApplicationEventPublisher eventPublisher;
    private final EntityManager entityManager;

    /** 옛 행에 붙어 있던 수집 상태 — 엔티티에서 걷혔으므로 JDBC 로만 읽는다. */
    record LegacyStatus(LocalDateTime collectedAt, String status, String message) {}

    @Override
    public void run(ApplicationArguments args) {
        migrateAll();
    }

    /** 멱등 — 옮길 옛 행이 없으면 아무것도 안 한다. */
    public void migrateAll() {
        List<CodeMapping> legacy = codeMappingRepository.findByVersionIdIsNullOrderByUniverseIdAscIdAsc();
        if (legacy.isEmpty()) return;
        Map<Long, LegacyStatus> statuses;
        try {
            statuses = readLegacyStatuses();
        } catch (RuntimeException e) {
            log.error("[CodeMapping] 옛 수집 상태를 읽지 못해 version 축 이동을 미룬다 — 다음 기동에 다시 시도한다", e);
            return;
        }
        Map<Long, List<CodeMapping>> byUniverse = legacy.stream()
                .collect(Collectors.groupingBy(CodeMapping::getUniverseId, LinkedHashMap::new, Collectors.toList()));
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        // Universe 하나가 트랜잭션 하나다 — 한 범위의 실패가 다른 범위의 이동을 되돌리지 않고, 다음 기동이 남은 것부터 잇는다.
        byUniverse.forEach((universeId, mappings) -> {
            try {
                tx.executeWithoutResult(status -> migrateRows(universeId, mappings, statuses));
            } catch (RuntimeException e) {
                log.error("[CodeMapping] version 축 이동 실패 — 다음 기동에 다시 시도한다: universeId={}", universeId, e);
            }
        });
    }

    /** 한 Universe 의 옛 행을 옮긴다. 트랜잭션은 호출자가 연다. */
    public void migrateUniverse(Long universeId) {
        List<CodeMapping> mappings = codeMappingRepository.findByUniverseIdAndVersionIdIsNullOrderByIdAsc(universeId);
        if (mappings.isEmpty()) return;
        migrateRows(universeId, mappings, readLegacyStatuses());
    }

    private void migrateRows(Long universeId, List<CodeMapping> mappings, Map<Long, LegacyStatus> statuses) {
        List<LayerVersion> versions = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId);
        if (versions.isEmpty()) {
            log.warn("[CodeMapping] version 이 없는 Universe 라 옛 Code Mapping {}건을 옮기지 못했다: universeId={}",
                    mappings.size(), universeId);
            return;
        }
        Map<Long, List<CodeValue>> valuesByMapping = InListChunks
                .query(mappings.stream().map(CodeMapping::getId).toList(), codeValueRepository::findByCodeMappingIdIn)
                .stream().collect(Collectors.groupingBy(CodeValue::getCodeMappingId));

        Set<String> filledFingerprints = new HashSet<>();
        int droppedAuto = 0;
        for (CodeMapping legacy : mappings) {
            List<CodeValue> values = valuesByMapping.getOrDefault(legacy.getId(), List.of());
            List<CodeValue> manual = values.stream().filter(v -> !CodeAutoValueStore.AUTO.equals(v.getSource())).toList();
            List<CodeValue> auto = values.stream().filter(v -> CodeAutoValueStore.AUTO.equals(v.getSource())).toList();

            for (LayerVersion version : versions) {
                CodeMapping copy = codeMappingRepository.save(CodeMapping.builder()
                        .universeId(universeId)
                        .versionId(version.getVersionId())
                        .columnHint(legacy.getColumnHint())
                        .description(legacy.getDescription())
                        .collectionQuery(legacy.getCollectionQuery())
                        .collectionOperatorUserId(legacy.getCollectionOperatorUserId())
                        .schedule(legacy.getSchedule())
                        .build());
                List<CodeValue> copies = new ArrayList<>(manual.size());
                for (CodeValue v : manual) {
                    copies.add(CodeValue.builder()
                            .codeMappingId(copy.getId())
                            .name(v.getName())
                            .codeValue(v.getCodeValue())
                            .source(CodeAutoValueStore.MANUAL)
                            .build());
                }
                codeValueRepository.saveAll(copies);
                // 사본은 mapping × version(지난 main 커밋 전부) 만큼 생긴다 — 쓰고 떼어 내지 않으면 한 트랜잭션에 쌓여,
                // 루프의 조회가 거는 auto flush 마다 그때까지의 사본 전부를 dirty check 한다. clear 가 아니라 detach 인 이유:
                // 옛 행은 아래에서 지워야 하니 관리 상태로 남아야 한다.
                entityManager.flush();
                entityManager.detach(copy);
                copies.forEach(entityManager::detach);
            }

            String fingerprint = CodeAutoValueStore.fingerprintOf(legacy);
            if (fingerprint == null) {
                droppedAuto += auto.size();
            } else if (filledFingerprints.add(fingerprint)) {
                // 같은 쿼리·담당자를 든 옛 mapping 이 여럿이면 같은 수집 결과다 — 처음 것 하나만 옮긴다.
                moveCollection(universeId, fingerprint, auto, statuses.get(legacy.getId()));
            }

            codeValueRepository.deleteAll(values);
            codeMappingRepository.delete(legacy);
        }
        log.info("[CodeMapping] version 축으로 옮김: universeId={}, mappings={}, versions={}, 옮기지 못한 수집 값={}",
                universeId, mappings.size(), versions.size(), droppedAuto);
        eventPublisher.publishEvent(new SemanticCacheEvents.UniverseChanged(universeId));
    }

    private void moveCollection(Long universeId, String fingerprint, List<CodeValue> auto, LegacyStatus status) {
        CodeCollection collection = codeCollectionRepository.findByUniverseIdAndQueryFingerprint(universeId, fingerprint)
                .orElseGet(() -> CodeCollection.builder().universeId(universeId).queryFingerprint(fingerprint).build());
        if (status != null) {
            collection.setLastCollectedAt(status.collectedAt());
            collection.setLastCollectionStatus(status.status());
            collection.setLastCollectionMessage(status.message());
        }
        collection = codeCollectionRepository.save(collection);
        if (auto.isEmpty() || codeAutoValueRepository.countByCollectionId(collection.getId()) > 0) return;
        List<CodeAutoValue> rows = new ArrayList<>(auto.size());
        for (CodeValue v : auto) {
            rows.add(CodeAutoValue.builder()
                    .collectionId(collection.getId())
                    .name(v.getName())
                    .codeValue(v.getCodeValue())
                    .build());
        }
        codeAutoValueRepository.saveAll(rows);
    }

    /**
     * 옛 수집 상태 column 이 없는 DB(새 설치·entity 로 schema 를 만드는 test)에서는 빈 map. 그 밖의 실패는 던진다 —
     * 상태 없이 옮기면 옛 행이 지워져 수집 상태를 되찾을 길이 없다.
     */
    Map<Long, LegacyStatus> readLegacyStatuses() {
        Map<Long, LegacyStatus> out = new HashMap<>();
        try (Connection conn = dataSource.getConnection()) {
            if (!columnExists(conn.getMetaData(), TABLE, STATUS_COLUMN)) return out;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, last_collected_at, last_collection_status, last_collection_message"
                            + " FROM " + TABLE + " WHERE version_id IS NULL");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp at = rs.getTimestamp(2);
                    out.put(rs.getLong(1), new LegacyStatus(
                            at == null ? null : at.toLocalDateTime(), rs.getString(3), rs.getString(4)));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("옛 Code Mapping 수집 상태를 읽지 못했다", e);
        }
        return out;
    }

    /** 식별자 케이스는 DBMS 마다 갈린다(PostgreSQL 소문자·Oracle/H2 대문자) — 둘 다 물어본다. */
    private static boolean columnExists(DatabaseMetaData meta, String table, String column) throws SQLException {
        for (String[] candidate : List.of(new String[] {table, column},
                new String[] {table.toUpperCase(Locale.ROOT), column.toUpperCase(Locale.ROOT)})) {
            try (ResultSet rs = meta.getColumns(null, null, candidate[0], candidate[1])) {
                if (rs.next()) return true;
            }
        }
        return false;
    }
}
