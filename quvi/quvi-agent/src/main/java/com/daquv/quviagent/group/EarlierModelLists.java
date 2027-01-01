package com.daquv.quviagent.group;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.settings.EarlierSettingStep;

/**
 * 옛 quvi 의 모델 선택 제한을 Group 의 {@code MODEL_ALLOWED} 로 옮기는 쓰기 — 첫 기동의 모델 걸음이 Universe 마다 한 번 부른다(LLM-I27).
 * 계산은 부르는 쪽이 하고, 여기는 Group 과 표시를 한 트랜잭션에서 쓴다.
 *
 * <p>불변식: Universe 하나는 모두 쓰이거나 하나도 쓰이지 않는다 — 그 Universe 의 표시가 같은 트랜잭션에서 서므로 다시 부르면 아무것도 더하지
 * 않는다. 사람이 그 Universe 의 Group 에 이미 모델 목록을 정했으면, 또는 그 Group 을 지웠으면 건드리지 않는다. Group 은 모델 목록의 교집합으로
 * 쓰이므로(PID-I31) 한 사람이 둘 이상의 목록 Group 에 들지 않게 — 목록이 서로 다른 사람은 서로 다른 Group 에 든다.
 */
@Service
public class EarlierModelLists {

    private static final String ACTOR = "first-start";
    private static final String MARK_STEP = "modelLists";
    private static final int MAX_NAME = 255;

    /** @param people 이 목록을 받는 사람 — 옛 quvi 에서 그 Universe 에 속한 계정 */
    public record Restricted(Set<String> people, Set<String> modelIds) {
    }

    /** DONE 은 이 부름이 썼거나 쓸 것이 없다. LEFT 는 사람이 정했거나 지워서 건드리지 않았다. NOT_READY 는 아직 쓸 수 없다 — 다음 기동에 다시. */
    public enum Result { DONE, LEFT, NOT_READY }

    private final Groups groups;
    private final QuringGroupRepository groupRows;
    private final QuringGroupRestrictionRepository restrictions;
    private final GroupLimits limits;
    private final QuringGroupMemberRepository members;
    private final QuringGroupUniverseRepository links;
    private final DeploymentMarks marks;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    EarlierModelLists(Groups groups, QuringGroupRepository groupRows, QuringGroupRestrictionRepository restrictions,
                      GroupLimits limits,
                      QuringGroupMemberRepository members, QuringGroupUniverseRepository links, DeploymentMarks marks,
                      AuditLog audit, PlatformTransactionManager txm) {
        this.groups = groups;
        this.groupRows = groupRows;
        this.restrictions = restrictions;
        this.limits = limits;
        this.members = members;
        this.links = links;
        this.marks = marks;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    /**
     * @param wholeUniverse 목록이 하나이고 그 Universe 의 모든 사람이 받는다 — 그 Universe 의 Group 에 목록을 둔다. 아니면 목록마다 Group 을
     *                      새로 만든다
     */
    public Outcome apply(Long universeId, List<Restricted> lists, boolean wholeUniverse) {
        if (!marks.has(GroupFirstStart.MARK)) {
            return new Outcome(Result.NOT_READY, 0);
        }
        String mark = EarlierSettingStep.markOf(MARK_STEP) + "." + universeId;
        Outcome outcome = tx.execute(s -> {
            if (marks.has(mark)) {
                return new Outcome(Result.DONE, 0);
            }
            Outcome done = write(universeId, lists, wholeUniverse);
            marks.mark(mark, ACTOR);
            return done;
        });
        return outcome == null ? new Outcome(Result.NOT_READY, 0) : outcome;
    }

    /** @param groupsMade 이 부름이 쓴 Group 수 — 새로 만든 것과 목록을 둔 Universe 의 Group 을 모두 센다 */
    public record Outcome(Result result, int groupsMade) {
    }

    private Outcome write(Long universeId, List<Restricted> lists, boolean wholeUniverse) {
        Optional<QuringGroup> own = groups.madeFor(universeId);
        if (own.isEmpty()) {
            // 이 Universe 를 위해 만든 Group 이 지워졌거나 처음부터 없었다 — 사람이 지웠으면 다시 만들지 않는다(PID-I33).
            return new Outcome(Result.LEFT, 0);
        }
        QuringGroup universeGroup = own.get();
        if (restrictions.findByGroupId(universeGroup.getGroupId()).stream()
                .anyMatch(r -> r.getKind() == RestrictionKind.MODEL_ALLOWED)) {
            return new Outcome(Result.LEFT, 0);
        }
        if (lists.isEmpty()) {
            return new Outcome(Result.DONE, 0);
        }
        if (wholeUniverse && lists.size() == 1) {
            put(universeGroup.getGroupId(), lists.get(0).modelIds());
            recorded(universeGroup.getGroupId());
            return new Outcome(Result.DONE, 1);
        }
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        int number = 0;
        for (Restricted list : lists) {
            number++;
            String name = universeGroup.getName() + " · models " + number;
            QuringGroup made = groupRows.save(QuringGroup.builder()
                    .name(name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name)
                    .source(GroupSource.QURING).by(ACTOR).at(at).build());
            links.save(new QuringGroupUniverse(made.getGroupId(), universeId));
            for (String user : new TreeSet<>(list.people())) {
                members.save(new QuringGroupMember(made.getGroupId(), user, MemberSource.DIRECT, ACTOR, at));
            }
            put(made.getGroupId(), list.modelIds());
            recorded(made.getGroupId());
        }
        return new Outcome(Result.DONE, number);
    }

    private void put(Long groupId, Collection<String> modelIds) {
        limits.change(ACTOR, groupId, () -> {
            for (String id : new TreeSet<>(modelIds)) {
                restrictions.save(new QuringGroupRestriction(groupId, RestrictionKind.MODEL_ALLOWED, id));
            }
        });
    }

    private void recorded(Long groupId) {
        audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.GROUP_CHANGED,
                "group:" + groupId, null, "first-start", null, null));
    }
}
