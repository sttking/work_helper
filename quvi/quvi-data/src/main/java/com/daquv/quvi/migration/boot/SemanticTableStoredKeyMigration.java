package com.daquv.quvi.migration.boot;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Model·Element 를 Table·Column 으로 바꾼 값 가운데 저장된 것을 새 이름으로 옮긴다 — text_store 의 종류 이름, Retrieval 설정의
 * domain, 열린 PR 이 고정해 둔 선택(entryKey 접두와 그 지문), text_store 본문 JSON 의 키. 다 옮기면 끝났다는 표시를 남기고,
 * 그 뒤 기동은 아무것도 읽지 않는다. 옮긴 뒤 코드는 새 값만 안다.
 *
 * <p>changeset 이 아닌 이유: 행만 고치는 changeset 은 쓰지 않고(DL-I3), NL2SQL checkpoint 는 at-rest 키로 봉해져 앱만 연다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 옛 값이 없는 행·본문은 쓰지 않는다. 도중에 실패하면 표시가 없어 다음 기동이 처음부터 다시
 * 훑는다. 기록의 tool 결과(ListTables 의 옛 {@code models} 등)는 지난 대화의 원문이라 옮기지 않는다. 화면 발화 본문도
 * 손대지 않는다 — 그 모양은 화면의 것이라 core 는 받은 문자열을 그대로 돌려주고, 옛 키는 화면이 읽는다. Audit Log 의 옛 대상
 * 문구({@code model }·{@code element })도 옮기지 않는다 — 쌓기만 하는 기록이라 고쳐 쓰는 순간 기록이 아니고, 옛 문구는 Target
 * 조각 검색이 읽을 때 함께 찾는다.
 */
@Slf4j
@Component
@Order(30)
public class SemanticTableStoredKeyMigration implements ApplicationRunner {

    static final String MARKER_ID = "semantic-table-keys";
    // 본문은 표시를 따로 둔다 — 첫 판은 빈 문자열부터 훑어 Oracle 에서 본문을 하나도 읽지 않고 MARKER_ID 를 세웠다.
    static final String BODIES_MARKER_ID = "semantic-table-keys-bodies";
    private static final int PAGE = 200;
    // 어떤 entity_id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 "> :after" 가 아무것도 고르지 않는다.
    private static final String BEFORE_ANY_ID = " ";

    /** 본문 JSON 을 든 자리 하나 — 코어 text_store 의 (종류, 필드). */
    private interface Store {
        List<String> idsAfter(String after);

        Map<String, String> readBatch(List<String> ids);

        void write(String id, String text);
    }

    private record Target(Store store, boolean sealed, UnaryOperator<JsonNode> move) {}

    private static final String[][] TEXT_STORE_TYPES = {{"GRAPH_ELEMENT", "GRAPH_COLUMN"}, {"GRAPH_MODEL", "GRAPH_TABLE"}};
    // 지문은 PrSelectionMatcher 의 것을 그대로 쓴다 — 다르면 옮긴 선택이 조용히 매칭에 실패한다.
    private static final String[][] ENTRY_KEY_PREFIXES = {
            {"model:", "table:"}, {"element:", "column:"}, {"setting:modelTopK", "setting:tableTopK"}};

    private final TextStoreRepository textStoreRepository;
    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final StoredValueCipher storedValueCipher;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    public SemanticTableStoredKeyMigration(TextStoreRepository textStoreRepository, TextStoreService textStoreService,
                                           StartupCorrections startupCorrections,
                                           StoredValueCipher storedValueCipher,
                                           PlatformTransactionManager transactionManager) {
        this.textStoreRepository = textStoreRepository;
        this.textStoreService = textStoreService;
        this.startupCorrections = startupCorrections;
        this.storedValueCipher = storedValueCipher;
        this.transactionManager = transactionManager;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean rowsDone = startupCorrections.done(MARKER_ID);
        boolean bodiesDone = startupCorrections.done(BODIES_MARKER_ID);
        if (!rowsDone || !bodiesDone) {
            moveCore(new TransactionTemplate(transactionManager), rowsDone, bodiesDone);
        }
    }

    private void moveCore(TransactionTemplate tx, boolean rowsDone, boolean bodiesDone) {
        List<Target> targets = List.of(
                new Target(core(TextStoreEntityType.VERSION_SETTING, "body"), false,
                        SemanticTableStoredKeyMigration::renameVersionSettingKeys),
                new Target(core(TextStoreEntityType.SL_DRIFT_WATCH, "state"), false,
                        SemanticTableStoredKeyMigration::moveDriftFlags),
                new Target(core(TextStoreEntityType.RESOURCES_VERSION, "body"), false,
                        n -> replaceText(n, "kind", "MODEL_OWNER", "TABLE_OWNER")),
                new Target(core(TextStoreEntityType.WORKFLOW, "analysisEvidence"), false,
                        SemanticTableStoredKeyMigration::moveEvidence),
                new Target(core(TextStoreEntityType.NODE, "nodeStateJson"), true,
                        SemanticTableStoredKeyMigration::moveCheckpoint));
        try {
            int rows = rowsDone ? 0 : tx.execute(s -> moveRowValues());
            int[] counts = bodiesDone ? new int[2] : moveAll(tx, targets);
            // 훑을 것이 하나도 없던 배포(새 설치)는 표시를 남기지 않는다 — 다음 기동도 빈 표를 훑을 뿐이다.
            if (rowsDone || rows > 0 || counts[0] > 0) {
                mark(tx, MARKER_ID);
                mark(tx, BODIES_MARKER_ID);
            }
            log.info("[SemanticTableStoredKey] 완료 - rows={} bodies={}", rows, counts[1]);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다. 그 사이 옛 키의 본문은 새 코드가 못 읽는 값으로 남는다.
            log.warn("[SemanticTableStoredKey] 옮기지 못함 — 다음 기동이 다시 시도한다: {}", e.toString());
        }
    }

    private void mark(TransactionTemplate tx, String markerId) {
        tx.executeWithoutResult(s -> startupCorrections.markDone(markerId));
    }

    private Store core(TextStoreEntityType type, String field) {
        return new Store() {
            @Override
            public List<String> idsAfter(String after) {
                return textStoreRepository.findEntityIdsAfter(type.code(), field, after, PageRequest.of(0, PAGE));
            }

            @Override
            public Map<String, String> readBatch(List<String> ids) {
                return textStoreService.readBatch(type, ids, field);
            }

            @Override
            public void write(String id, String text) {
                textStoreService.write(type, id, field, text);
            }
        };
    }

    private int moveRowValues() {
        int moved = 0;
        for (String[] t : TEXT_STORE_TYPES) {
            moved += entityManager.createNativeQuery(
                            "UPDATE quvi_text_store SET entity_type = ?1 WHERE entity_type = ?2")
                    .setParameter(1, t[1]).setParameter(2, t[0]).executeUpdate();
        }
        moved += entityManager.createNativeQuery(
                        "UPDATE quvi_retrieval_config SET domain = 'table' WHERE domain = 'model'")
                .executeUpdate();
        for (String[] p : ENTRY_KEY_PREFIXES) {
            moved += moveEntryKeys(p[0], p[1]);
        }
        return moved;
    }

    /**
     * 지문 없는 옛 행(v2.6.0 이전)은 원문만 바꾼다 — 그 행을 든 열린 PR 은 {@link PrSelectionTransitionClose} 가 취소한다.
     * 저장 때 500 바이트로 잘린 원문은 지문이 잘리기 전 원문의 것이라 새 지문을 셀 수 없다 — 그 행은 옮기지 않는다(그 PR 의 그
     * 선택은 미발견으로 보고된다).
     */
    @SuppressWarnings("unchecked")
    private int moveEntryKeys(String from, String to) {
        int moved = 0;
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT entry_id, entry_key, entry_key_hash FROM quvi_pr_selected_entry WHERE entry_key LIKE ?1")
                .setParameter(1, from + "%").getResultList();
        for (Object[] row : rows) {
            String key = (String) row[1];
            String hash = (String) row[2];
            if (key == null || !key.startsWith(from)
                    || hash != null && !hash.equals(PrSelectionMatcher.tokenOf(key))) {
                continue;
            }
            String next = to + key.substring(from.length());
            moved += entityManager.createNativeQuery(
                            "UPDATE quvi_pr_selected_entry SET entry_key = ?1, entry_key_hash = ?2 WHERE entry_id = ?3")
                    .setParameter(1, next).setParameter(2, hash == null ? null : PrSelectionMatcher.tokenOf(next))
                    .setParameter(3, ((Number) row[0]).longValue()).executeUpdate();
        }
        return moved;
    }

    /** @return {훑은 본문 수, 고쳐 쓴 본문 수} */
    private int[] moveAll(TransactionTemplate tx, List<Target> targets) {
        int scanned = 0;
        int moved = 0;
        for (Target target : targets) {
            String after = BEFORE_ANY_ID;
            while (true) {
                List<String> ids = target.store().idsAfter(after);
                if (ids.isEmpty()) {
                    break;
                }
                scanned += ids.size();
                Integer done = tx.execute(s -> moveBatch(target, ids));
                moved += done == null ? 0 : done;
                after = ids.get(ids.size() - 1);
            }
        }
        return new int[] {scanned, moved};
    }

    private int moveBatch(Target target, List<String> ids) {
        int moved = 0;
        Map<String, String> stored = target.store().readBatch(ids);
        for (Map.Entry<String, String> e : stored.entrySet()) {
            String json = target.sealed() ? storedValueCipher.open(e.getValue()) : e.getValue();
            if (json == null || json.isBlank()) {
                continue;
            }
            JsonNode root;
            try {
                root = JsonMappers.DEFAULT.readTree(json);
            } catch (Exception notJson) {
                continue;
            }
            String before = root.toString();
            JsonNode after = target.move().apply(root);
            if (after.toString().equals(before)) {
                continue;
            }
            String text = after.toString();
            target.store().write(e.getKey(), target.sealed() ? storedValueCipher.seal(text) : text);
            moved++;
        }
        return moved;
    }

    static JsonNode moveDriftFlags(JsonNode root) {
        walk(root, node -> {
            if (node instanceof ObjectNode o && o.has("kind")) {
                renameField(o, "modelName", "semanticTableName");
                renameField(o, "elementName", "semanticColumnName");
            }
        });
        return root;
    }

    /** 분석 근거 묶음(Expression·Join 과 함께 실린 {@code models})과 그 줄임 수. */
    static JsonNode moveEvidence(JsonNode root) {
        walk(root, node -> {
            if (node instanceof ObjectNode o && o.has("models")
                    && (o.has("expressions") || o.has("joins") || o.has("models_omitted"))) {
                renameField(o, "models", "tables");
                renameField(o, "models_omitted", "tables_omitted");
            }
        });
        return root;
    }

    static JsonNode moveCheckpoint(JsonNode root) {
        moveEvidence(root);
        walk(root, node -> {
            if (!(node instanceof ObjectNode o)) {
                return;
            }
            renameField(o, "selectedModels", "selectedTables");
            renameField(o, "candidateModels", "candidateTables");
            renameField(o, "referencedModels", "referencedTables");
            moveAccessRules(o);
            if (o.get("calls") instanceof ArrayNode calls) {
                calls.forEach(c -> replaceText(c, "domain", "model", "table"));
            }
        });
        return root;
    }

    // 적용된 Access Rule 의 공개 모양에는 physical table 칸이 없다 — {@code table} 이 이미 있으면 새 모양이다.
    private static void moveAccessRules(ObjectNode o) {
        for (String key : List.of("accessRules", "access_rules")) {
            if (o.get(key) instanceof ArrayNode rules) {
                rules.forEach(r -> {
                    if (r instanceof ObjectNode rule && !rule.has("table")) {
                        renameField(rule, "model", "table");
                    }
                });
            }
        }
    }

    /** version 설정 본문의 옛 키를 새 키로 — 그 본문을 다른 자리로 옮기는 보정도 같은 변환을 건다. */
    static JsonNode renameVersionSettingKeys(JsonNode node) {
        return renameField(node, "modelTopK", "tableTopK");
    }

    private static JsonNode renameField(JsonNode node, String from, String to) {
        if (node instanceof ObjectNode o && o.has(from) && !o.has(to)) {
            JsonNode value = o.remove(from);
            o.set(to, value);
        }
        return node;
    }

    private static JsonNode replaceText(JsonNode root, String field, String from, String to) {
        walk(root, node -> {
            if (node instanceof ObjectNode o && from.equals(o.path(field).asText(null))) {
                o.set(field, TextNode.valueOf(to));
            }
        });
        return root;
    }

    private static void walk(JsonNode node, Consumer<JsonNode> visit) {
        if (node == null) {
            return;
        }
        visit.accept(node);
        for (Iterator<JsonNode> it = node.elements(); it.hasNext(); ) {
            walk(it.next(), visit);
        }
    }
}
