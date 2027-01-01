package com.daquv.quvi.service.decision;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TrainingRunStatus;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.DecisionTrainingRunRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-23, test 서버의 첫 Training Run 이 예제 하나도 읽기 전에 "Executing an update/delete query" 로
 * 실패했다. run 은 transaction 밖의 executor 에서 도는데 heartbeat update 가 transaction 을 열지 않았다.
 *
 * <p>잠그는 주장: transaction 밖에서 부른 heartbeat 가 run 의 heartbeat 시각을 고친다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class DecisionRunHeartbeatTest extends BaseIntegrationTest {

    @Autowired
    private DecisionTrainingRunRepository runs;

    @Test
    void aHeartbeatOutsideATransactionIsWritten() {
        DecisionTrainingRun run = runs.save(DecisionTrainingRun.builder().universeId(9301L)
                .nodeType(NodeType.LABEL_REVIEW).versionId(1L).status(TrainingRunStatus.RUNNING)
                .heldOutShare(0.2).createdAt(LocalDateTime.now()).heartbeatAt(LocalDateTime.now().minusHours(1))
                .build());
        try {
            LocalDateTime at = LocalDateTime.now().withNano(0);

            assertThat(runs.heartbeat(run.getId(), at)).isEqualTo(1);

            assertThat(runs.findById(run.getId()).orElseThrow().getHeartbeatAt()).isEqualTo(at);
        } finally {
            runs.deleteById(run.getId());
        }
    }
}
