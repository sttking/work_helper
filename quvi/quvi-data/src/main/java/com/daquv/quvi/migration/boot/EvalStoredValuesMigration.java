package com.daquv.quvi.migration.boot;

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Agent Test → Eval 로 이름이 바뀐 저장 값을 한 번 새 이름으로 옮긴다 — text_store 의 종류 이름(SQL_TEST·TEST_RUN·
 * TEST_RUN_RESULT·TEST_RUN_RESULT_TOOL_CALL_STEP·TEST_PROFILE), Workflow 의 진입 유형 {@code AGENT_TEST}, 열린 PR 이 고정해 둔
 * 선택의 entryKey 접두({@code test_case:}). 표·컬럼 이름은 v3.4.2 changeset 이 옮겼다. 다 옮기면 끝났다는 표시를 남기고, 그 뒤 코드는
 * 새 값만 안다.
 *
 * <p>계약 — 재실행해도 결과가 같다. 같은 칸이 두 이름에 다 있으면 새 이름의 것이 이긴다. 옮기지 못하면 기동을 멈춘다 — 이대로
 * 뜨면 새 코드가 Eval Case 의 질문·Gold SQL 을 못 찾는다.
 *
 * <p>함정: 이 보정은 옛 text_store 칸을 읽어 컬럼으로 옮기는 보정들(Eval Case·Eval Run 의 *ColumnsMigration)보다 먼저 돌아야 한다
 * — 그 보정들은 새 이름의 종류로 옛 칸을 찾는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 이름으로 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
@RequiredArgsConstructor
public class EvalStoredValuesMigration implements ApplicationRunner {

    static final String MARKER_ID = "eval-stored-values";

    /** {옛 종류, 새 종류} — 옛 이름은 문자열로만 둔다(enum 에서는 바꿨다). */
    static final List<String[]> TEXT_STORE_KINDS = List.of(
            new String[] {"SQL_TEST", TextStoreEntityType.EVAL_CASE.code()},
            new String[] {"TEST_RUN", TextStoreEntityType.EVAL_RUN.code()},
            new String[] {"TEST_RUN_RESULT", TextStoreEntityType.EVAL_RUN_RESULT.code()},
            new String[] {"TEST_RUN_RESULT_TOOL_CALL_STEP", TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP.code()},
            new String[] {"TEST_PROFILE", TextStoreEntityType.EVAL_PROFILE.code()});

    static final String FORMER_WORKFLOW_TYPE = "AGENT_TEST";
    static final String FORMER_ENTRY_PREFIX = "test_case:";

    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int[] moved = new TransactionTemplate(transactionManager).execute(s -> {
                int[] rows = migrate();
                startupCorrections.markDone(MARKER_ID);
                return rows;
            });
            log.info("[EvalStoredValues] 완료 - textStore={} workflows={} prEntries={}", moved[0], moved[1], moved[2]);
        } catch (RuntimeException e) {
            throw new IllegalStateException("[EvalStoredValues] 저장 값을 Eval 이름으로 옮기지 못해 기동을 멈춘다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int[] migrate() {
        int textStore = 0;
        for (String[] kind : TEXT_STORE_KINDS) {
            textStore += moveKind(kind[0], kind[1]);
        }
        int workflows = entityManager.createNativeQuery(
                        "UPDATE quvi_workflow SET workflow_type = ?1 WHERE workflow_type = ?2")
                .setParameter(1, WorkflowType.EVAL).setParameter(2, FORMER_WORKFLOW_TYPE).executeUpdate();
        // Issue 이 Eval Case 를 가리키는 연결의 종류 값 — 컬럼은 enum 이름을 그대로 담는다.
        workflows += entityManager.createNativeQuery(
                        "UPDATE quvi_issue_link SET link_type_cd = ?1 WHERE link_type_cd = ?2")
                .setParameter(1, "EVAL_CASE").setParameter(2, "TEST_CASE").executeUpdate();
        return new int[] {textStore, workflows, moveEntryKeys()};
    }

    @SuppressWarnings("unchecked")
    private int moveKind(String from, String to) {
        // entity_type 은 PK 의 일부라, 새 이름으로 이미 쓴 칸의 옛 조각을 두면 UPDATE 가 PK 에 부딪혀 이 보정이 기동마다 실패한다.
        List<Object[]> shadowed = entityManager.createNativeQuery(
                        "SELECT DISTINCT o.entity_id, o.field_name FROM quvi_text_store o WHERE o.entity_type = ?1"
                                + " AND EXISTS (SELECT 1 FROM quvi_text_store n WHERE n.entity_type = ?2"
                                + " AND n.entity_id = o.entity_id AND n.field_name = o.field_name)")
                .setParameter(1, from).setParameter(2, to).getResultList();
        for (Object[] row : shadowed) {
            textStoreRepository.deleteByEntityTypeAndEntityIdAndFieldName(from, (String) row[0], (String) row[1]);
        }
        return entityManager.createNativeQuery("UPDATE quvi_text_store SET entity_type = ?1 WHERE entity_type = ?2")
                .setParameter(1, to).setParameter(2, from).executeUpdate();
    }

    // 지문은 PrSelectionMatcher 의 것을 그대로 쓴다 — DiffCategoryValueMigration 과 같은 이유다.
    @SuppressWarnings("unchecked")
    private int moveEntryKeys() {
        String to = DiffCategory.EVAL_CASE.getValue() + ":";
        int moved = 0;
        // LIKE 의 '_' 는 아무 한 글자와 맞는다 — 고르는 것은 아래 startsWith 다.
        List<Object[]> rows = entityManager.createNativeQuery(
                        "SELECT entry_id, entry_key, entry_key_hash FROM quvi_pr_selected_entry WHERE entry_key LIKE ?1")
                .setParameter(1, FORMER_ENTRY_PREFIX + "%").getResultList();
        for (Object[] row : rows) {
            String key = (String) row[1];
            String hash = (String) row[2];
            if (key == null || !key.startsWith(FORMER_ENTRY_PREFIX)
                    || hash != null && !hash.equals(PrSelectionMatcher.tokenOf(key))) {
                continue;
            }
            String next = to + key.substring(FORMER_ENTRY_PREFIX.length());
            moved += entityManager.createNativeQuery(
                            "UPDATE quvi_pr_selected_entry SET entry_key = ?1, entry_key_hash = ?2 WHERE entry_id = ?3")
                    .setParameter(1, next).setParameter(2, hash == null ? null : PrSelectionMatcher.tokenOf(next))
                    .setParameter(3, ((Number) row[0]).longValue()).executeUpdate();
        }
        return moved;
    }
}
