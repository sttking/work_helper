package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.WorkflowRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>저장물이 든 출처 turn 은 출처이지 동일성이 아니다.</b> 두 가지를 잠근다:
 * 가리킬 turn 이 없는 저장(손으로 연 탭·표 미리보기)에서 {@code workflow_id} 가 비는 것은
 * 결측이 아니라 값이라는 것, 그리고 고쳐서 저장하면 출처는 <b>남고</b> 동일성만 깨진다는 것.
 *
 * <p>후자를 놓치면 편집 저장이 통째로 버려진다 — 그러면 모이는 것은 기계가 이미 맞힌 것뿐이고,
 * 수확 가능한 쌍 중 가장 좋은 것(그 turn 의 발화 + 사람이 고친 SQL)이 사라진다.
 *
 * <p>신호는 저장이 커밋돼야 남는다 — 롤백된 저장의 신호가 남으면 없는 저장이 새 Eval Case Suggestion 의 순서를
 * 움직인다. 테스트-관리 트랜잭션을 끈다: 신호는 저장의 커밋 뒤에 적혀서, 롤백으로 끝나는 테스트에서는 보이지 않는다.
 *
 * Rule: SG-I16
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class SavedSqlSourceTurnTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_711L;
    private static final String USER = "u-source-turn";
    private static final String WORKFLOW_ID = "wf-saved-sql";

    @Autowired private SavedSqlService savedSqlService;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private SignalEventRepository signalEventRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private WorkflowRepository workflowRepository;

    @BeforeEach
    void standInUniverse() {
        clearLedger();
        User user = User.builder()
                .userId(USER).userPwd("pw").userNm(USER).build();
        user.assignUniverse(UNIVERSE);
        quviUserRepository.save(user);
        // 출처로 적히는 것은 저장하는 사람 자신의 turn 이다.
        Workflow turn = Workflow.builder().workflowId(WORKFLOW_ID).userId(USER).workflowStart(LocalDateTime.now()).build();
        turn.setUniverseId(UNIVERSE);
        workflowRepository.save(turn);
    }

    @AfterEach
    void cleanup() {
        clearLedger();
    }

    @Test
    void aSaveWithNoAnswerBehindItCarriesNoTurn() {
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("손으로 쓴 질의", "SELECT 1", null, null, false, null), USER);

        assertThat(bookmarkOf(saved).getWorkflowId()).isNull();
        assertThat(signalEventRepository.countByUniverseId(UNIVERSE)).isZero();
    }

    @Test
    void aSaveThatRollsBackLeavesNoSignal() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Long id = tx.execute(status -> {
            SavedSqlResponse saved = savedSqlService.save(
                    new SavedSqlSaveRequest("롤백될 저장", "SELECT 3", WORKFLOW_ID, null, false, null), USER);
            status.setRollbackOnly();
            return saved.id();
        });

        assertThat(bookmarkRepository.findById(id)).isEmpty();
        assertThat(kindsRecorded()).isEmpty();
    }

    @Test
    void savingTheAnswersOwnStatementIsAPositiveSignal() {
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("그대로", "SELECT 1", WORKFLOW_ID, null, false, null), USER);

        SavedSql bookmark = bookmarkOf(saved);
        assertThat(bookmark.getWorkflowId()).isEqualTo(WORKFLOW_ID);
        assertThat(bookmark.getSqlEdited()).isFalse();
        assertThat(kindsRecorded()).containsExactly(SignalKind.SAVED_SQL);
    }

    @Test
    void anEditedSaveKeepsTheTurnAndFlagsThatItDiverged() {
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("고쳐서", "SELECT 2", WORKFLOW_ID, null, true, null), USER);

        SavedSql bookmark = bookmarkOf(saved);
        assertThat(bookmark.getWorkflowId()).isEqualTo(WORKFLOW_ID);
        assertThat(bookmark.getSqlEdited()).isTrue();
        assertThat(kindsRecorded()).containsExactly(SignalKind.SAVED_SQL_EDITED);
    }

    @Test
    void rewritingAnUneditedSaveFlagsThatItDiverged() {
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("그대로", "SELECT 1", WORKFLOW_ID, null, false, null), USER);

        savedSqlService.update(saved.id(),
                new SavedSqlSaveRequest("이름만 바꿈", "SELECT 1", null, null, null, null), USER);
        assertThat(bookmarkOf(saved).getSqlEdited()).isFalse();

        savedSqlService.update(saved.id(),
                new SavedSqlSaveRequest("이름만 바꿈", "SELECT 2", null, null, null, null), USER);
        SavedSql bookmark = bookmarkOf(saved);
        assertThat(bookmark.getWorkflowId()).isEqualTo(WORKFLOW_ID);
        assertThat(bookmark.getSqlEdited()).isTrue();
        // 어느 turn 을 볼지는 신호 장부가 정한다 — 플래그만 갈리면 "고친 turn" 범위가 이 turn 을 보지 못한다.
        assertThat(kindsRecorded()).containsExactlyInAnyOrder(SignalKind.SAVED_SQL, SignalKind.SAVED_SQL_EDITED);

        savedSqlService.update(saved.id(),
                new SavedSqlSaveRequest("이름만 바꿈", "SELECT 3", null, null, null, null), USER);
        assertThat(kindsRecorded()).containsExactlyInAnyOrder(SignalKind.SAVED_SQL, SignalKind.SAVED_SQL_EDITED);
    }

    @Test
    void rewritingAnEditedSaveRecordsNoSecondSignal() {
        SavedSqlResponse saved = savedSqlService.save(
                new SavedSqlSaveRequest("고쳐서", "SELECT 2", WORKFLOW_ID, null, true, null), USER);

        savedSqlService.update(saved.id(),
                new SavedSqlSaveRequest("또 고침", "SELECT 3", null, null, null, null), USER);
        assertThat(kindsRecorded()).containsExactly(SignalKind.SAVED_SQL_EDITED);
    }

    private SavedSql bookmarkOf(SavedSqlResponse saved) {
        return bookmarkRepository.findById(saved.id()).orElseThrow();
    }

    private List<SignalKind> kindsRecorded() {
        return signalEventRepository.findByWorkflowId(WORKFLOW_ID).stream()
                .map(SignalEvent::getKind)
                .toList();
    }

    private void clearLedger() {
        signalEventRepository.deleteByUniverseId(UNIVERSE);
    }
}
