package com.daquv.quviagent.group;

import java.time.Instant;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.DeploymentMarks;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 의 사람과 Universe 가 있는 DB 에서 quring 이 처음 뜰 때 Universe 하나당 quring group 하나를 만든다 — 그 Universe 의 이름으로,
 * 그 Universe 에 닿게, 지금 그 Universe 를 고른 계정을 직접 구성원으로, 그 Universe 의 Assignment Condition 을 가입 조건으로. 그래서
 * 전환 직후에는 모두가 서던 Universe 에 그대로 선다.
 *
 * <p>불변식: 한 배포에 한 번이다 — 끝나면 배포 표시가 서고, 그 뒤로는 다시 돌지 않는다(나중에 생긴 Universe 는 Group 을 얻지 않는다).
 * 돌더라도 그 Universe 를 위해 만든 Group 이 있으면(이름이 바뀌었거나 지워졌어도) 만들지 않는다. 인스턴스가 여럿이면 lease 를 쥔 하나만
 * 돈다. quvi-data 의 Universe 를 읽지 못하면 표시를 세우지 않고 다음 기동에 다시 본다.
 */
@Slf4j
@Component
class GroupFirstStart implements ApplicationRunner {

    static final String ACTOR = "first-start";
    static final String MARK = "group.firstStart";
    private static final String LEASE = "group-first-start";
    private static final long LEASE_SECONDS = 600;

    private final QuviUniverses universes;
    private final Groups groups;
    private final Accounts accounts;
    private final DeploymentMarks marks;
    private final ObjectProvider<LeaseService> leases;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    GroupFirstStart(QuviUniverses universes, Groups groups, Accounts accounts, DeploymentMarks marks,
                    ObjectProvider<LeaseService> leases, AuditLog audit, PlatformTransactionManager txm) {
        this.universes = universes;
        this.groups = groups;
        this.accounts = accounts;
        this.marks = marks;
        this.leases = leases;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (marks.has(MARK)) {
            return;
        }
        LeaseService lease = leases.getIfAvailable();
        if (lease == null) {
            makeOnce();
        } else if (!lease.runExclusive(LEASE, LEASE_SECONDS, this::makeOnce)) {
            log.info("[group] another instance is making the first start's Groups");
        }
    }

    /** @return 만든 Group 수 — 이미 돌았으면 0 */
    int makeOnce() {
        Integer made;
        boolean[] ran = new boolean[1];
        try {
            made = tx.execute(s -> {
                if (marks.has(MARK)) {
                    return 0;
                }
                ran[0] = true;
                int count = 0;
                for (QuviUniverses.Universe u : universes.read()) {
                    if (groups.everMadeFor(u.id())) {
                        continue;
                    }
                    QuringGroup g = groups.makeForUniverse(u.id(), u.name(), u.assignmentCondition(),
                            accounts.liveIdsChoosing(u.id()));
                    audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.GROUP_CHANGED,
                            "group:" + g.getGroupId(), null, "first-start", null, null));
                    count++;
                }
                marks.mark(MARK, ACTOR);
                return count;
            });
        } catch (DataAccessException e) {
            log.warn("[group] the first start could not read quvi's Universes; it tries again at the next start: {}",
                    e.getClass().getSimpleName());
            return 0;
        }
        if (made != null && made > 0) {
            log.info("[group] the first start made {} Group(s), one per Universe", made);
        }
        if (ran[0]) {
            logUnmoved();
        }
        return made == null ? 0 : made;
    }

    // 표시가 선 뒤에 따로 읽는다 — 이 읽기가 실패해도 첫 기동을 되돌리지 않는다(DB 에 따라 실패한 문장이 트랜잭션을 깨뜨린다).
    private void logUnmoved() {
        try {
            QuviUniverses.Unmoved unmoved = universes.countUnmoved();
            if (unmoved.any()) {
                log.info("[group] quvi's earlier settings not carried: {} Universe(s) had the Prospector on — it is not moved,"
                        + " so set up its work as a TURN_ENDED trigger with a Product skill; {} Universe(s) had their own"
                        + " Conversation Trigger limits — one fixed limit replaces them", unmoved.prospectorOn(),
                        unmoved.triggerLimitsSet());
            }
        } catch (DataAccessException e) {
            log.warn("[group] the first start could not count quvi's earlier settings it does not carry: {}",
                    e.getClass().getSimpleName());
        }
    }
}
