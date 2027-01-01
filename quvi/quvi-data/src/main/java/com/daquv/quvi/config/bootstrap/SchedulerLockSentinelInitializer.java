package com.daquv.quvi.config.bootstrap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 배경 작업 락의 sentinel 행이 없으면 기동 때 채운다. 이미 있는 행은 건드리지 않는다(lease 를 지우지 않는다). 옛 table 의 행이다 —
 * 정본({@code quvi_lease})은 키로 필요할 때 행이 생기지만, 롤링 배포 동안 옛 인스턴스가 이 행으로 서로를 막으므로 옛 table 이 걷힐
 * 때까지 채운다.
 *
 * <p>why — Document Index 행과 Query Guard 행은 changeset 의 {@code <insert>} 로만 들어간다. Liquibase 없이 설치하는
 * baseline(스키마만 덤프 + 모든 changeset 을 RAN 으로 표시)에서는 그 insert 가 한 번도 돌지 않아, 배경 작업의
 * single-flight 가 경고만 남기고 꺼지고 Query Guard 정기 cycle 은 매번 예외로 멈춘다. 나머지 행은 기동이 유일한 출처다.
 *
 * <p>함정 — 인스턴스 둘이 동시에 기동하면 둘 다 "없음" 을 보고 넣으려 한다. 늦은 쪽의 PK 충돌은 이미 선 것이라 삼킨다.
 * 그래서 {@code save}(할당 id 라 merge 가 되어 그 사이 선 행의 lease 를 덮는다)가 아니라 INSERT 로만 넣는다.
 * 행마다 따로 커밋해야 하나의 충돌이 나머지를 무르지 않으므로 이 메서드에 {@code @Transactional} 을 붙이지 말 것.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchedulerLockSentinelInitializer implements ApplicationRunner {

    // lock_id 는 changeset(v2.6.7 ek-scheduler-lock-by-name, v2.1.6 yaja-scheduler-lock)이 심은 값과 같아야 한다 —
    // 이미 심긴 배포와 baseline 배포가 같은 행을 갖게 한다.
    private static final long DOCUMENT_INDEX_LOCK_ID = 1L;
    // 2 는 비워 둔다 — 걷힌 GC tick 의 행(gc)이 배포에 남아 있을 수 있어 다른 이름으로 심으면 부딪힌다.
    // changeset 이 심지 않는 행 — 기동이 유일한 출처다.
    private static final long PROSPECTOR_LOCK_ID = 3L;
    private static final long CONVERSATION_TRIGGER_LOCK_ID = 5L;
    private static final long MCP_EVENT_LOCK_ID = 4L;
    private static final long NOTIFICATION_LOCK_ID = 6L;
    private static final long ANOMALY_WATCH_LOCK_ID = 8L;
    private static final long SL_DRIFT_WATCH_LOCK_ID = 9L;
    private static final long STARTER_HARVEST_LOCK_ID = 10L;
    private static final long WORKFLOW_DATA_CLEANUP_LOCK_ID = 11L;
    private static final long TOOL_POLICY_LOCK_ID = 12L;
    private static final long GUARDRAIL_POLICY_LOCK_ID = 13L;
    // 14 는 비워 둔다 — 걷힌 MCP OAuth 회전 울타리의 행(mcp-oauth-grant)이 배포에 남아 있어 다른 이름으로 심으면 부딪힌다.
    private static final long SUGGESTION_LOCK_ID = 15L;
    private static final long LIST_FOLDER_LOCK_ID = 16L;
    private static final long ATTRIBUTE_MAPPING_LOCK_ID = 17L;
    private static final long ANNOUNCEMENT_LOCK_ID = 18L;
    private static final long APPROVAL_POLL_LOCK_ID = 19L;
    private static final long PIPELINE_LOCK_ID = 20L;
    // 7 은 비워 둔다 — 걷힌 Survey tick 의 행(survey)이 배포에 남아 있어 다른 이름으로 심으면 부딪힌다.
    private static final long QUERY_GUARD_LOCK_ID = 1L;

    private final SchedulerLockRepository lockRepository;
    // Query Guard 가 꺼진 배포에는 repository bean 이 없다 — 그 배포는 cycle 도 돌지 않으니 채울 것이 없다.
    private final ObjectProvider<QueryGuardSchedulerLockRepository> queryGuardLockRepository;

    @Override
    public void run(ApplicationArguments args) {
        ensureLock(DOCUMENT_INDEX_LOCK_ID, SchedulerLock.LOCK_DOCUMENT_INDEX, true);
        ensureLock(PROSPECTOR_LOCK_ID, SchedulerLock.LOCK_PROSPECTOR);
        ensureLock(CONVERSATION_TRIGGER_LOCK_ID, SchedulerLock.LOCK_CONVERSATION_TRIGGER);
        ensureLock(MCP_EVENT_LOCK_ID, SchedulerLock.LOCK_MCP_EVENT);
        ensureLock(NOTIFICATION_LOCK_ID, SchedulerLock.LOCK_NOTIFICATION);
        ensureLock(ANOMALY_WATCH_LOCK_ID, SchedulerLock.LOCK_ANOMALY_WATCH);
        ensureLock(SL_DRIFT_WATCH_LOCK_ID, SchedulerLock.LOCK_SL_DRIFT_WATCH);
        ensureLock(STARTER_HARVEST_LOCK_ID, SchedulerLock.LOCK_STARTER_HARVEST);
        ensureLock(WORKFLOW_DATA_CLEANUP_LOCK_ID, SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP);
        ensureLock(TOOL_POLICY_LOCK_ID, SchedulerLock.LOCK_TOOL_POLICY);
        ensureLock(GUARDRAIL_POLICY_LOCK_ID, SchedulerLock.LOCK_GUARDRAIL_POLICY);
        ensureLock(SUGGESTION_LOCK_ID, SchedulerLock.LOCK_SUGGESTION);
        ensureLock(LIST_FOLDER_LOCK_ID, SchedulerLock.LOCK_LIST_FOLDER);
        ensureLock(ATTRIBUTE_MAPPING_LOCK_ID, SchedulerLock.LOCK_ATTRIBUTE_MAPPING);
        ensureLock(ANNOUNCEMENT_LOCK_ID, SchedulerLock.LOCK_ANNOUNCEMENT);
        ensureLock(APPROVAL_POLL_LOCK_ID, SchedulerLock.LOCK_APPROVAL_POLL);
        ensureLock(PIPELINE_LOCK_ID, SchedulerLock.LOCK_PIPELINE);
        QueryGuardSchedulerLockRepository queryGuard = queryGuardLockRepository.getIfAvailable();
        if (queryGuard != null && !queryGuard.existsById(QUERY_GUARD_LOCK_ID)) {
            insert("query-guard", true, () -> queryGuard.insertSentinel(QUERY_GUARD_LOCK_ID));
        }
    }

    private void ensureLock(long lockId, String lockName) {
        ensureLock(lockId, lockName, false);
    }

    private void ensureLock(long lockId, String lockName, boolean seededByChangeset) {
        if (lockRepository.existsById(lockId)) {
            return;
        }
        insert(lockName, seededByChangeset, () -> lockRepository.insertSentinel(lockId, lockName));
    }

    // 기동만 심는 행은 정상 Liquibase 배포의 첫 기동에도 비어 있다 — baseline 진단은 changeset 이 심는 행에만 붙인다.
    private void insert(String label, boolean seededByChangeset, Runnable save) {
        try {
            save.run();
            if (seededByChangeset) {
                log.info("[scheduler-lock] sentinel 행 '{}' 이 없어 채웠다 — Liquibase 없이 설치한 배포다.", label);
            } else {
                log.info("[scheduler-lock] sentinel 행 '{}' 을 채웠다.", label);
            }
        } catch (DataIntegrityViolationException raced) {
            log.debug("[scheduler-lock] sentinel 행 '{}' 은 다른 인스턴스가 먼저 채웠다.", label);
        }
    }
}
