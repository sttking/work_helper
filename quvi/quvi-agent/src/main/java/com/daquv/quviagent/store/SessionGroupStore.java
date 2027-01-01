package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 사람별 Session 그룹 저장소. 그룹은 만든 사람만 보고 고치며, 그룹을 지워도 대화는 남는다. */
@Component
public final class SessionGroupStore {

    public static final int NAME_MAX = 60;

    private final QuringSessionGroupRepository groups;
    private final QuringSessionMemberRepository members;
    private final QuringSessionRepository sessions;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    SessionGroupStore(QuringSessionGroupRepository groups, QuringSessionMemberRepository members,
                      QuringSessionRepository sessions, PlatformTransactionManager transactionManager) {
        this(groups, members, sessions, transactionManager, Clock.systemUTC());
    }

    SessionGroupStore(QuringSessionGroupRepository groups, QuringSessionMemberRepository members,
                      QuringSessionRepository sessions, PlatformTransactionManager transactionManager, Clock clock) {
        this.groups = groups;
        this.members = members;
        this.sessions = sessions;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public record GroupInfo(String id, String name, long createdAt, long updatedAt) {
    }

    public List<GroupInfo> list(String person) {
        return groups.findByMember(person).stream().map(SessionGroupStore::toInfo).toList();
    }

    public GroupInfo create(String person, String rawName) {
        String name = normalizeName(rawName);
        LocalDateTime at = now();
        QuringSessionGroup saved = tx.execute(status -> groups.save(QuringSessionGroup.builder()
                .groupId("sg_" + UUID.randomUUID().toString().replace("-", ""))
                .memberId(person)
                .name(name)
                .createdAt(at)
                .updatedAt(at)
                .build()));
        return toInfo(saved);
    }

    public Optional<GroupInfo> rename(String groupId, String person, String rawName) {
        String name = normalizeName(rawName);
        return Optional.ofNullable(tx.execute(status -> {
            QuringSessionGroup g = groups.findOwned(groupId, person).orElse(null);
            if (g == null) {
                return null;
            }
            g.setName(name);
            g.setUpdatedAt(now());
            return toInfo(groups.save(g));
        }));
    }

    public boolean delete(String groupId, String person) {
        Boolean removed = tx.execute(status -> {
            QuringSessionGroup g = groups.findOwned(groupId, person).orElse(null);
            if (g == null) {
                return false;
            }
            members.clearGroup(person, groupId);
            groups.delete(g);
            return true;
        });
        return Boolean.TRUE.equals(removed);
    }

    /**
     * 그 사람의 대화 한 줄을 그룹에 넣거나 뺀다({@code groupId} 가 비어 있으면 뺀다).
     *
     * @return 대화나 그룹이 없거나 내 것이 아니면 빈 값
     */
    public Optional<String> assign(String sessionId, String person, String groupId) {
        String target = groupId == null || groupId.isBlank() ? null : groupId.trim();
        Boolean ok = tx.execute(status -> {
            if (target != null && groups.findOwned(target, person).isEmpty()) {
                return false;
            }
            QuringSession s = sessions.findById(sessionId).orElse(null);
            if (s == null || s.getDeletedAt() != null) {
                return false;
            }
            QuringSessionMember member = members.findOne(sessionId, person).orElse(null);
            if (member == null || !"person".equals(member.getKind()) || member.getLeftAt() != null) {
                return false;
            }
            members.setGroup(sessionId, person, target);
            return true;
        });
        return Boolean.TRUE.equals(ok) ? Optional.of(target == null ? "" : target) : Optional.empty();
    }

    public static String normalizeName(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("group name is required");
        }
        String trimmed = raw.trim().replaceAll("\\s+", " ");
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("group name is required");
        }
        return trimmed.length() > NAME_MAX ? trimmed.substring(0, NAME_MAX) : trimmed;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static GroupInfo toInfo(QuringSessionGroup g) {
        return new GroupInfo(g.getGroupId(), g.getName(),
                g.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                g.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }
}
