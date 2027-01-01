package com.daquv.quvi.migration.boot;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.WiringVersioning;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * node 이름 TABLE_SELECTOR 를 SCHEMA_LINKING 으로 바꾼 것을 저장 값에 옮긴다 — node 종류 컬럼, node 의 prompt·response format
 * 이름, Trace 의 node 이름, version 의 prompt·response format 분류 키, custom context 의 실릴 node(version 의 배선·개인 소유 행·
 * 개인 커밋의 snapshot), 열린 PR 이 고정해 둔 node 배선 선택. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옮긴
 * 뒤 저장분을 읽는 코드는 새 이름만 안다 — 옛 이름은 지난 버전이 내보낸 file 에서만 읽는다({@link NodeType#byExportedName}).
 *
 * <p>계약: seed 맞추기보다 먼저 돈다 — 늦으면 맞추기가 옛 이름의 표준 prompt 를 제품에 없는 행으로 보고 내리고, 새 이름의 행을 따로 심는다.
 * 다음 turn 이 잇는 대화의 text_store 키({@code tableSelectorConversation})는 옛 이름 그대로 쓴다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 끝 표시 뒤 그 instance 가 옛 이름으로 쓴 행이 남는다. 모든 instance 를 멈추고 새
 * 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@RequiredArgsConstructor
public class SchemaLinkingNodeRenameMigration implements ApplicationRunner {

    // 개인 소유 commit 의 칸 — 쓰는 것은 quring 이고 여기는 옛 node 이름만 고친다.
    private static final String COMMIT_LOG_FIELD = "log";
    private static final String COMMIT_SNAPSHOT_PREFIX = "snap:";

    static final String MARKER_ID = "schema-linking-node-name";
    // 옛 text_store 의 "done" 칸은 본문의 옛 이름을 옮기지 않던 이 이행의 표시다 — 그 칸을 보고 건너뛰면 그 배포의 본문이 옛 이름으로
    // 남는다. 단계마다 옛 이름이 없으면 쓰지 않으므로 그 배포가 한 번 더 돌아도 같다.
    private static final String LEGACY_MARKER_FIELD = "storedText";
    static final String OLD_CONTEXT = "table_selector";
    static final String NEW_CONTEXT = NodeType.SCHEMA_LINKING.getDefaultContextName();
    static final String OLD_NODE_NAME = "tableSelector";

    private static final Set<String> NODE_TYPE_TABLES = Set.of("quvi_node_config", "quvi_decision_example",
            "quvi_decision_training_run", "quvi_decision_head", "quvi_decoding_rule");

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final ContextScopeService contextScopeService;
    private final LayerVersionRepository layerVersionRepository;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID, LEGACY_MARKER_FIELD)) {
            return;
        }
        try {
            Integer rows = new TransactionTemplate(transactionManager).execute(status -> migrate());
            if (rows != null && rows > 0) {
                log.info("[SchemaLinkingRename] 옛 node 이름 {}곳을 새 이름으로 옮김", rows);
            }
        } catch (RuntimeException e) {
            // 기동을 멈춘다 — 이대로 뜨면 옛 이름의 Agent 설정을 새 코드가 찾지 못해 Schema Linking 이 말없이 꺼진다.
            // 표시가 없으니 다음 기동이 다시 시도한다.
            throw new IllegalStateException("[SchemaLinkingRename] 옛 node 이름을 옮기지 못해 기동을 멈춘다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int rows = 0;
        for (String table : NODE_TYPE_TABLES) {
            rows += update("UPDATE " + table + " SET node_type = :to WHERE node_type = :from",
                    NodeType.FORMER_SCHEMA_LINKING, NodeType.SCHEMA_LINKING.name());
        }
        rows += update("UPDATE quvi_node_config SET context_name = :to WHERE context_name = :from", OLD_CONTEXT, NEW_CONTEXT);
        rows += update("UPDATE quvi_prompt_main SET prompt_name = :to WHERE prompt_name = :from", OLD_CONTEXT, NEW_CONTEXT);
        rows += update("UPDATE quvi_response_format_main SET description = :to WHERE format_name = :from AND description = :from",
                OLD_CONTEXT, NEW_CONTEXT);
        rows += update("UPDATE quvi_response_format_main SET format_name = :to WHERE format_name = :from",
                OLD_CONTEXT, NEW_CONTEXT);
        rows += update("UPDATE quvi_node SET node_name = :to WHERE node_name = :from",
                OLD_NODE_NAME, NodeType.SCHEMA_LINKING.getNodeName());
        rows += renameScopeKeys();
        rows += renameStoredText();
        rows += renamePinnedSelections();
        startupCorrections.markDone(MARKER_ID);
        return rows;
    }

    private int update(String sql, String from, String to) {
        return entityManager.createNativeQuery(sql).setParameter("from", from).setParameter("to", to).executeUpdate();
    }

    // 운영자가 그 prompt·response format 에 정한 분류를 잃지 않게 — 키가 없으면 seed 맞추기가 제품 기본값을 심는다
    private int renameScopeKeys() {
        int moved = 0;
        for (LayerVersion version : layerVersionRepository.findAll()) {
            for (ContextScopeKind kind : new ContextScopeKind[] {ContextScopeKind.PROMPT, ContextScopeKind.RESPONSE_FORMAT}) {
                Map<String, Set<String>> names = contextScopeService.names(kind, version.getVersionId());
                if (!names.containsKey(OLD_CONTEXT)) {
                    continue;
                }
                if (!names.containsKey(NEW_CONTEXT)) {
                    contextScopeService.setNames(kind, version.getVersionId(), NEW_CONTEXT, names.get(OLD_CONTEXT));
                }
                contextScopeService.remove(kind, version.getVersionId(), OLD_CONTEXT);
                moved++;
            }
        }
        return moved;
    }

    private int renameStoredText() {
        String scopeField = ContextScopeKind.CUSTOM_CONTEXT_NODES.field();
        // 옛 Universe 단위 칸도 옮긴다 — 그 종류가 적힌 적 없는 version 은 기동이 옛 칸을 그대로 들여온다.
        int moved = rewriteAll(TextStoreEntityType.CONTEXT_SCOPE_VERSION, scopeField,
                SchemaLinkingNodeRenameMigration::renameInScope);
        moved += rewriteAll(TextStoreEntityType.CONTEXT_SCOPE, scopeField, SchemaLinkingNodeRenameMigration::renameInScope);
        moved += rewriteAll(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, CustomContextNodes.FIELD,
                SchemaLinkingNodeRenameMigration::renameInList);
        TextStoreEntityType commits = TextStoreEntityType.CUSTOM_CONTEXT_COMMIT;
        for (String owner : textStoreService.readAllByField(commits, COMMIT_LOG_FIELD).keySet()) {
            Map<String, String> snapshots = textStoreService.readByFieldPrefix(commits, owner,
                    COMMIT_SNAPSHOT_PREFIX);
            for (Map.Entry<String, String> snapshot : snapshots.entrySet()) {
                String next = renameInSnapshot(snapshot.getValue());
                if (!next.equals(snapshot.getValue())) {
                    textStoreService.write(commits, owner, snapshot.getKey(), next);
                    moved++;
                }
            }
        }
        return moved;
    }

    private int rewriteAll(TextStoreEntityType type, String field, UnaryOperator<String> rename) {
        int moved = 0;
        for (Map.Entry<String, String> e : textStoreService.readAllByField(type, field).entrySet()) {
            String next = rename.apply(e.getValue());
            if (!next.equals(e.getValue())) {
                textStoreService.write(type, e.getKey(), field, next);
                moved++;
            }
        }
        return moved;
    }

    // 지문은 PrSelectionMatcher 의 것을 그대로 쓴다 — 다르면 옮긴 선택이 조용히 매칭에 실패한다. 접두는 옛 category 값이다 — 이 이행은
    // DiffCategoryValueMigration 보다 먼저 돌아, 그때 선택은 아직 옛 값으로 저장돼 있다.
    @SuppressWarnings("unchecked")
    private int renamePinnedSelections() {
        String prefix = DiffCategoryValueMigration.FORMER_AGENT + ":" + WiringVersioning.NODE + ":";
        String from = prefix + NodeType.FORMER_SCHEMA_LINKING;
        String to = prefix + NodeType.SCHEMA_LINKING.name();
        int moved = 0;
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT entry_id, entry_key_hash FROM quvi_pr_selected_entry WHERE entry_key = :from")
                .setParameter("from", from).getResultList();
        for (Object[] row : rows) {
            String hash = (String) row[1];
            if (hash != null && !hash.equals(PrSelectionMatcher.tokenOf(from))) {
                continue;
            }
            moved += entityManager.createNativeQuery(
                            "UPDATE quvi_pr_selected_entry SET entry_key = :to, entry_key_hash = :hash WHERE entry_id = :id")
                    .setParameter("to", to).setParameter("hash", hash == null ? null : PrSelectionMatcher.tokenOf(to))
                    .setParameter("id", ((Number) row[0]).longValue()).executeUpdate();
        }
        return moved;
    }

    /** {@code SCHEMA_LINKING,SQL_AGENT} 꼴의 값. 옛 이름이 없으면 받은 글자 그대로다. */
    static String renameInList(String stored) {
        if (stored == null) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        boolean found = false;
        for (String token : stored.split(",")) {
            String name = token.trim();
            found |= NodeType.FORMER_SCHEMA_LINKING.equals(name);
            names.add(NodeType.FORMER_SCHEMA_LINKING.equals(name) ? NodeType.SCHEMA_LINKING.name() : name);
        }
        return found ? String.join(",", names) : stored;
    }

    // 읽지 못하는 본문은 건드리지 않는다 — 그 칸을 읽는 자리가 그 본문을 어떻게 다룰지 정한다. 이 이행이 기동을 멈출 일이 아니다.
    static String renameInScope(String json) {
        if (json == null || !json.contains(NodeType.FORMER_SCHEMA_LINKING)) {
            return json;
        }
        try {
            Map<String, List<String>> raw = JsonMappers.DEFAULT.readValue(json, new TypeReference<>() {});
            Map<String, List<String>> out = new LinkedHashMap<>();
            raw.forEach((title, names) -> out.put(title, names == null ? null : names.stream()
                    .map(n -> NodeType.FORMER_SCHEMA_LINKING.equals(n) ? NodeType.SCHEMA_LINKING.name() : n)
                    .distinct().toList()));
            return out.equals(raw) ? json : JsonMappers.DEFAULT.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            log.warn("[SchemaLinkingRename] 실릴 node 배선을 읽지 못해 그대로 둔다 - {}", e.toString());
            return json;
        }
    }

    /** 개인 커밋 snapshot — 항목 배열이고 항목마다 {@code nodes} 칸이 {@link #renameInList} 의 값이다. */
    static String renameInSnapshot(String json) {
        if (json == null || !json.contains(NodeType.FORMER_SCHEMA_LINKING)) {
            return json;
        }
        try {
            JsonNode root = JsonMappers.DEFAULT.readTree(json);
            boolean changed = false;
            for (JsonNode item : root) {
                if (item instanceof ObjectNode o && o.get(CustomContextNodes.FIELD) instanceof TextNode nodes) {
                    String next = renameInList(nodes.asText());
                    if (!next.equals(nodes.asText())) {
                        o.set(CustomContextNodes.FIELD, TextNode.valueOf(next));
                        changed = true;
                    }
                }
            }
            return changed ? JsonMappers.DEFAULT.writeValueAsString(root) : json;
        } catch (JsonProcessingException e) {
            log.warn("[SchemaLinkingRename] custom context 커밋을 읽지 못해 그대로 둔다 - {}", e.toString());
            return json;
        }
    }
}
