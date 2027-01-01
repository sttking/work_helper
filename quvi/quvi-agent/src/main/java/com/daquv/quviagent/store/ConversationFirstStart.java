package com.daquv.quviagent.store;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.settings.DeploymentMarks;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 의 대화 기록이 있는 DB 에서 quring 이 처음 뜰 때 사람의 목록에 서던 대화를 한 번 옮긴다(PID-A5). 기동을 막지 않도록
 * 따로 돈다 — 대화가 많은 배포에서 첫 목록이 열리는 시각을 늦추지 않는다.
 *
 * <p>불변식: 모든 대화가 옮겨지거나 이미 있으면 배포 표시가 서고, 그 뒤로는 다시 돌지 않는다(그 뒤 quvi-data 에 쌓인 대화는 옮기지
 * 않는다). 한 대화라도 옮기지 못했거나 quvi-data 의 표를 읽지 못했으면 표시를 세우지 않고 다음 기동에 다시 본다 — 이미 옮긴 대화는 건드리지
 * 않는다. 인스턴스가 여럿이면 lease 를 쥔 하나만 돈다.
 */
@Slf4j
@Component
class ConversationFirstStart implements ApplicationRunner {

    static final String ACTOR = "first-start";
    static final String MARK = "conversation.firstImport";
    private static final String LEASE = "conversation-first-import";
    private static final long LEASE_SECONDS = 1800;

    private final ConversationImport conversations;
    private final DeploymentMarks marks;
    private final ObjectProvider<LeaseService> leases;

    ConversationFirstStart(ConversationImport conversations, DeploymentMarks marks,
                           ObjectProvider<LeaseService> leases) {
        this.conversations = conversations;
        this.marks = marks;
        this.leases = leases;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (marks.has(MARK)) {
            return;
        }
        Thread worker = new Thread(this::startOnce, "conversation-first-import");
        worker.setDaemon(true);
        worker.start();
    }

    void startOnce() {
        LeaseService lease = leases.getIfAvailable();
        if (lease == null) {
            importOnce();
        } else if (!lease.runExclusive(LEASE, LEASE_SECONDS, this::importOnce)) {
            log.info("[conversation-import] another instance is importing the earlier conversations");
        }
    }

    /** @return 옮긴 결과 — 이미 돌았으면 모두 0 */
    ConversationImport.Outcome importOnce() {
        if (marks.has(MARK)) {
            return new ConversationImport.Outcome(0, 0, 0, 0);
        }
        ConversationImport.Outcome outcome;
        try {
            outcome = conversations.run();
        } catch (DataAccessException e) {
            log.warn("[conversation-import] quvi's conversation tables could not be read; it tries again at the next"
                    + " start: {}", e.getClass().getSimpleName());
            return new ConversationImport.Outcome(0, 0, 0, 0);
        }
        if (outcome.failed() == 0) {
            marks.mark(MARK, ACTOR);
        }
        log.info("[conversation-import] imported {} conversation(s), {} already there, {} empty, {} failed",
                outcome.imported(), outcome.present(), outcome.empty(), outcome.failed());
        return outcome;
    }
}
