package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 이름을 바꾼 키 가운데 저장된 기록 안에 남은 것을 새 이름으로 한 번 옮긴다 — NL2SQL 결과의 항목 색인·항목 meta 의
 * {@code noteCatalog}(→ {@code documentIndex}), node 행 override 의 {@code maxSqlErrorRetries}(→
 * {@code maxRepeatedFailures}, version 마다의 배선 행 전부), 적용된 Linear Probe 의 {@code importedBy}·{@code importedAt}
 * (→ {@code appliedBy}·{@code appliedAt}). 다 옮기면 끝났다는 표시를 남기고, 그 뒤 코드는 새 이름만 안다 — node override
 * 의 옛 이름만은 이름을 바꾸기 전에 저장된 Suggestion 때문에 읽기 별칭으로 남는다({@link NodeOverride}).
 *
 * <p>계약 — 재실행해도 결과가 같다. 옛 키가 없는 값은 쓰지 않는다. 새 키가 이미 있으면 옛 키만 걷는다. 도중에 실패하면 표시가
 * 없어 다음 기동이 처음부터 다시 훑는다. 항목 색인·meta 는 봉하지 않고 적는 field 라 at-rest 키 없이 고쳐 쓴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RenamedStoredKeyMigration implements ApplicationRunner {

    static final String MARKER_ID = "renamed-stored-keys";
    private static final int PAGE = 200;
    // 어떤 entity_id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 "> :after" 가 아무것도 고르지 않는다.
    private static final String BEFORE_ANY_ID = " ";

    // Nl2sqlResultStorageService 의 field 이름과 같아야 한다 — 다르면 아무것도 고르지 않고 표시만 선다.
    private static final String ITEM_INDEX_FIELD = "exec:index";
    private static final String ITEM_FIELD_PREFIX = "exec:";
    private static final String ITEM_META_SUFFIX = ":meta";
    // LinearProbes 의 저장 자리와 같아야 한다.
    private static final String PROBE_PREFIX = "judge-head:";
    private static final String PROBE_FIELD = "body";

    private static final String[][] RESULT_KEYS = {{"noteCatalog", "documentIndex"}};
    private static final String[][] OVERRIDE_KEYS = {{"maxSqlErrorRetries", "maxRepeatedFailures"}};
    private static final String[][] PROBE_KEYS = {{"importedBy", "appliedBy"}, {"importedAt", "appliedAt"}};

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final NodeConfigResolver nodeConfigResolver;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try {
            int results = moveResults(tx);
            Integer overrides = tx.execute(s -> moveOverrides());
            if (overrides != null && overrides > 0) {
                // 기동 중 앞선 보정이 resolve 해 둔 배선이 옛 칸을 읽은 채 남지 않게.
                nodeConfigResolver.evictAllCache();
            }
            Integer probes = tx.execute(s -> moveProbes());
            tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
            log.info("[RenamedStoredKey] 완료 - nl2sqlResultFields={} nodeOverrides={} linearProbes={}",
                    results, overrides, probes);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다. 그 사이 옛 키의 값은 새 코드가 읽지 못한다(빈 값, 또는 그 기록째 못 읽음).
            log.warn("[RenamedStoredKey] 옮기지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    private int moveResults(TransactionTemplate tx) {
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = resultIdsAfter(after);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer done = tx.execute(s -> moveResultBatch(ids));
            moved += done == null ? 0 : done;
            after = ids.get(ids.size() - 1);
        }
    }

    // 항목 meta 는 turn 이 확정되기 전(색인이 없는 turn)에도 남는다 — 색인 field 만으로 훑으면 그 turn 을 놓친다.
    @SuppressWarnings("unchecked")
    private List<String> resultIdsAfter(String after) {
        return entityManager.createNativeQuery(
                        "SELECT DISTINCT entity_id FROM quvi_text_store WHERE entity_type = ?1 AND entity_id > ?2"
                                + " AND (field_name = ?3 OR field_name LIKE ?4) ORDER BY entity_id")
                .setParameter(1, TextStoreEntityType.NL2SQL_RESULT.code())
                .setParameter(2, after)
                .setParameter(3, ITEM_INDEX_FIELD)
                .setParameter(4, ITEM_FIELD_PREFIX + "%" + ITEM_META_SUFFIX)
                .setMaxResults(PAGE)
                .getResultList();
    }

    private int moveResultBatch(List<String> ids) {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readBatch(TextStoreEntityType.NL2SQL_RESULT, ids, ITEM_INDEX_FIELD).entrySet()) {
            moved += rewrite(TextStoreEntityType.NL2SQL_RESULT, e.getKey(), ITEM_INDEX_FIELD, e.getValue(), RESULT_KEYS);
        }
        Map<String, Map<String, String>> metas = textStoreService.readBatchByFieldPrefixAndSuffix(
                TextStoreEntityType.NL2SQL_RESULT, ids, ITEM_FIELD_PREFIX, ITEM_META_SUFFIX);
        for (Map.Entry<String, Map<String, String>> turn : metas.entrySet()) {
            for (Map.Entry<String, String> field : turn.getValue().entrySet()) {
                moved += rewrite(TextStoreEntityType.NL2SQL_RESULT, turn.getKey(), field.getKey(), field.getValue(),
                        RESULT_KEYS);
            }
        }
        return moved;
    }

    @SuppressWarnings("unchecked")
    private int moveOverrides() {
        int moved = 0;
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT id, node_override FROM quvi_node_config WHERE node_override LIKE ?1")
                .setParameter(1, "%" + OVERRIDE_KEYS[0][0] + "%").getResultList();
        for (Object[] row : rows) {
            String next = renamed((String) row[1], OVERRIDE_KEYS);
            if (next == null) {
                continue;
            }
            moved += entityManager.createNativeQuery("UPDATE quvi_node_config SET node_override = ?1 WHERE id = ?2")
                    .setParameter(1, next).setParameter(2, ((Number) row[0]).longValue()).executeUpdate();
        }
        return moved;
    }

    private int moveProbes() {
        int moved = 0;
        List<String> ids = textStoreService.listEntityIdsByPrefix(TextStoreEntityType.GUARDRAIL, PROBE_PREFIX);
        for (Map.Entry<String, String> e
                : textStoreService.readBatch(TextStoreEntityType.GUARDRAIL, ids, PROBE_FIELD).entrySet()) {
            moved += rewrite(TextStoreEntityType.GUARDRAIL, e.getKey(), PROBE_FIELD, e.getValue(), PROBE_KEYS);
        }
        return moved;
    }

    private int rewrite(TextStoreEntityType type, String id, String field, String json, String[][] keys) {
        String next = renamed(json, keys);
        if (next == null) {
            return 0;
        }
        textStoreService.write(type, id, field, next);
        return 1;
    }

    /** 바꿀 것이 없거나 JSON 이 아니면 {@code null}. 최상위 객체, 또는 최상위 배열의 객체(항목 색인)만 본다. */
    static String renamed(String json, String[][] keys) {
        if (json == null || json.isBlank()) {
            return null;
        }
        boolean mentioned = false;
        for (String[] k : keys) {
            mentioned |= json.contains("\"" + k[0] + "\"");
        }
        if (!mentioned) {
            return null;
        }
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(json);
        } catch (Exception notJson) {
            return null;
        }
        boolean changed = false;
        if (root.isArray()) {
            for (JsonNode element : root) {
                changed |= renameFields(element, keys);
            }
        } else {
            changed = renameFields(root, keys);
        }
        return changed ? root.toString() : null;
    }

    private static boolean renameFields(JsonNode node, String[][] keys) {
        if (!(node instanceof ObjectNode o)) {
            return false;
        }
        boolean changed = false;
        for (String[] k : keys) {
            if (!o.has(k[0])) {
                continue;
            }
            JsonNode value = o.remove(k[0]);
            if (!o.has(k[1])) {
                o.set(k[1], value);
            }
            changed = true;
        }
        return changed;
    }
}
