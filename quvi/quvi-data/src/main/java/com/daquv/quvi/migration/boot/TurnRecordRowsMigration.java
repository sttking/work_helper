package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.workflow.TurnRecords;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * turn 의 실행 단계가 아닌 기록 — 합성 Node 행({@value #ASSEMBLY_ROW}·{@value #RETRIEVAL_ROW}·{@value #FINAL_STATE_ROW}) — 을
 * 그 turn 의 Workflow 기록({@link TurnRecords})으로 한 번 옮기고 옛 행을 지운다. 행의 시작 시각이 기록 시각이 되고, 본문은 봉한
 * 그대로 text_store 행의 주인과 칸 이름만 바꾼다 — 체크포인트처럼 큰 본문을 JVM 으로 읽지 않는다. 다 옮기면 끝 표시를 남기고 그
 * 뒤 기동은 아무것도 읽지 않는다. 옮긴 뒤의 코드는 새 자리만 읽는다.
 *
 * <p>함정: 오류로 끝난 {@value #FINAL_STATE_ROW} 행은 본문({@code {"error":…}})을 옮기지 않고 빈 체크포인트로 둔다 — 옮기면 재개가
 * 그 글을 state 로 복원하고, 버리면 재개가 앞 시도의 체크포인트로 이어진다. 옛 코드도 그 turn 을 "체크포인트 없음" 으로 읽었다.
 *
 * <p>함정: 안 옮기면 업그레이드 전 turn 의 재개·Trace 상세의 "돌지 않은 Node" 줄·기록 보기가 그 turn 에서 사라지고, 옛 행은 실행
 * 단계로 읽힌다. 굳은 표식({@code signals} 칸)은 이 이행이 건드리지 않는다.
 *
 * <p>계약: node state 본문의 옛 키를 옮기는 보정({@link SemanticTableStoredKeyMigration})이 끝난 뒤에만 돈다 — 먼저 옮기면 그
 * 보정이 node 에서 더는 찾지 못해 체크포인트와 검색 기록이 옛 키로 남는다. 그 보정이 안 끝났으면 다음 기동으로 미룬다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 쓴 옛 행이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(80)
@RequiredArgsConstructor
public class TurnRecordRowsMigration implements ApplicationRunner {

    static final String MARKER_ID = "turn-record-rows";
    // 옛 합성 행의 node_name — 배포에 저장된 값이라 이 이행 밖에서는 더 쓰지 않는다.
    static final String ASSEMBLY_ROW = "pipelinePlan";
    static final String RETRIEVAL_ROW = "retrieval";
    static final String FINAL_STATE_ROW = "finalState";
    private static final Map<String, TurnRecords.Kind> KIND_OF_ROW = Map.of(
            ASSEMBLY_ROW, TurnRecords.Kind.ASSEMBLY,
            RETRIEVAL_ROW, TurnRecords.Kind.RETRIEVAL,
            FINAL_STATE_ROW, TurnRecords.Kind.FINAL_STATE);

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 node_id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final TurnRecords turnRecords;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        if (!startupCorrections.done(SemanticTableStoredKeyMigration.MARKER_ID)
                || !startupCorrections.done(SemanticTableStoredKeyMigration.BODIES_MARKER_ID)) {
            log.warn("[TurnRecordRows] node state 의 옛 키를 옮기는 보정이 아직 끝나지 않아 다음 기동으로 미룬다");
            return;
        }
        try {
            int moved = migrate();
            if (moved > 0) {
                log.info("[TurnRecordRows] 합성 Node 행 {}건을 Workflow 기록으로 옮김", moved);
            }
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 옮긴 값과 지운 행이 함께 커밋돼, 끝난 쪽은 다시 읽히지 않는다.
            log.error("[TurnRecordRows] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 행 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<Object[]> page = page(after);
            if (page.isEmpty()) {
                break;
            }
            tx.executeWithoutResult(s -> movePage(page));
            moved += page.size();
            after = (String) page.get(page.size() - 1)[0];
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private List<Object[]> page(String after) {
        return entityManager.createQuery(
                        "SELECT n.nodeId, n.workflow.workflowId, n.nodeName, n.nodeStatus, n.nodeStart, n.nodeEnd "
                                + "FROM Node n WHERE n.nodeName IN :names AND n.nodeId > :after ORDER BY n.nodeId",
                        Object[].class)
                .setParameter("names", KIND_OF_ROW.keySet()).setParameter("after", after)
                .setMaxResults(PAGE).getResultList();
    }

    private void movePage(List<Object[]> page) {
        List<String> nodeIds = page.stream().map(row -> (String) row[0]).toList();
        for (Object[] row : page) {
            String nodeId = (String) row[0];
            String workflowId = (String) row[1];
            TurnRecords.Kind kind = KIND_OF_ROW.get((String) row[2]);
            LocalDateTime recordedAt = row[4] != null ? (LocalDateTime) row[4] : (LocalDateTime) row[5];
            if (recordedAt == null) {
                continue; // 시각 없는 행은 어느 시도의 것인지 말하지 못한다 — 아래에서 지운다
            }
            TurnRecords.Handle handle = turnRecords.vacant(workflowId, kind, recordedAt);
            boolean failedCheckpoint = kind == TurnRecords.Kind.FINAL_STATE && row[3] != Node.NodeStatus.completed;
            int moved = failedCheckpoint ? 0 : textStoreService.moveField(TextStoreEntityType.NODE, nodeId,
                    WorkflowTraceReader.NODE_STATE_FIELD, TextStoreEntityType.WORKFLOW, workflowId, handle.field());
            if (moved == 0 && kind == TurnRecords.Kind.FINAL_STATE) {
                turnRecords.rewrite(handle, NodeService.EMPTY_CHECKPOINT);
            }
        }
        textStoreService.deleteByEntityIds(TextStoreEntityType.NODE, nodeIds);
        entityManager.createQuery("DELETE FROM Node n WHERE n.nodeId IN :ids").setParameter("ids", nodeIds)
                .executeUpdate();
    }
}
