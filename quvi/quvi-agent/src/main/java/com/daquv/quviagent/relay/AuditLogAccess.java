package com.daquv.quviagent.relay;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.AuditApi;
import com.daquv.quviagent.group.Memberships;

/**
 * 누가 quring 의 Audit Log 의 어느 줄을 읽는가 — 화면·Orchestrator 의 도구·MCP 면이 여기서 같은 범위를 받는다. System Admin·Access
 * Admin·Auditor 는 모든 줄을, 그 어느 것도 없는 Universe Admin 은 Actor 가 자기와 Universe 하나라도 함께 닿는 사람인 줄만 읽는다
 * (Universe 가 없으면 없다). 함께 닿는지는 읽을 때의 Group 으로 판정한다. 읽기를 남길지는 부르는 쪽이 정한다.
 */
@Component
public class AuditLogAccess {

    /** 읽는 역할이 없는 사람에게 주는 거절 — 화면과 도구가 같은 글을 쓴다. */
    public static final String REFUSED = "reading the Audit Log needs System Admin, Access Admin, Auditor or Universe Admin";

    // 한 번에 읽는 줄·쪽 번호·조각 길이의 한도 — 화면과 도구가 같다.
    public static final int MAX_SIZE = 200;
    public static final int MAX_PAGE = 100_000;
    public static final int MAX_FRAGMENT = 100;

    private static final Set<Role> READ_ALL = Set.of(Role.SYSTEM_ADMIN, Role.ACCESS_ADMIN, Role.AUDITOR);

    private final Accounts accounts;
    private final Memberships memberships;
    private final AuditLogReader reader;

    AuditLogAccess(Accounts accounts, Memberships memberships, AuditLogReader reader) {
        this.accounts = accounts;
        this.memberships = memberships;
        this.reader = reader;
    }

    /**
     * @param from    포함, null 이면 처음부터
     * @param to      제외, null 이면 끝까지
     * @param actor   Actor 의 조각(대소문자 무시)
     * @param target  Target·대화·Workflow·확인 id 의 조각(대소문자 무시)
     * @param changes 기본 보기(바뀐 것·막힌 것)만
     */
    public record Query(Instant from, Instant to, String actor, AuditKind kind, String target, Boolean allowed,
                        boolean changes, int page, int size) {
    }

    /** 내보낼 줄 — {@link Query} 에서 쪽을 뺀 것. */
    public record Selection(Instant from, Instant to, String actor, AuditKind kind, String target, Boolean allowed,
                            boolean changes) {
    }

    /** 한 쪽의 줄과, 같은 조건의 세기. */
    public record Read(AuditApi.AuditPage page, AuditApi.AuditCounts counts) {
    }

    /** 지금 읽는 역할을 가진 쓸 수 있는 계정인가 — 범위(Universe 를 함께 닿는 사람)까지 세지는 않는다. */
    public boolean reads(String userId) {
        return accounts.usable(userId).map(a -> a.roles().stream()
                .anyMatch(r -> READ_ALL.contains(r) || r == Role.UNIVERSE_ADMIN)).orElse(false);
    }

    /** 모든 줄을 읽는 사람인가 — 누구에게나 걸리는 한도의 이력은 이 사람들만 읽는다(BND-C2). */
    public boolean readsAll(String userId) {
        return accounts.usable(userId).map(a -> a.roles().stream().anyMatch(READ_ALL::contains)).orElse(false);
    }

    /** @return 읽는 역할이 없거나 쓸 수 없는 계정이면 빈 것 — 거절이다 */
    public Optional<Read> read(String userId, Query q) {
        return scopeOf(userId).map(scope -> {
            AuditLogReader.Filter filter = new AuditLogReader.Filter(scope, q.from(), q.to(), q.actor(), q.kind(),
                    q.target(), q.allowed(), q.changes());
            return new Read(reader.page(filter, AuditLogReader.Sort.NEWEST_FIRST, q.page(), q.size()),
                    reader.counts(filter));
        });
    }

    Optional<AuditLogReader.Scope> scopeOf(String userId) {
        return accounts.usable(userId).flatMap(this::scopeOf);
    }

    private Optional<AuditLogReader.Scope> scopeOf(Account account) {
        if (account.roles().stream().anyMatch(READ_ALL::contains)) {
            return Optional.of(new AuditLogReader.Scope.All());
        }
        if (account.roles().contains(Role.UNIVERSE_ADMIN)) {
            if (account.universeIds().isEmpty()) {
                return Optional.of(new AuditLogReader.Scope.None());
            }
            Set<String> sharing = new HashSet<>();
            memberships.reachOfMany(accounts.liveIds()).forEach((user, reach) -> {
                if (reach.universeIds().stream().anyMatch(account::reaches)) {
                    sharing.add(user);
                }
            });
            return Optional.of(new AuditLogReader.Scope.Actors(sharing));
        }
        return Optional.empty();
    }
}
