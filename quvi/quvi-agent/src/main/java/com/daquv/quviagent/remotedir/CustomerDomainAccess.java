package com.daquv.quviagent.remotedir;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.remotedir.CustomerDomainStore.CustomerDomain;
import com.daquv.quviagent.remotedir.ReachFileReader.ReachRow;

/**
 * 누가 고객사 도메인을 쓸 수 있는가(RD-I29) — 도메인 관리자는 모두, 도메인 관리자가 그
 * 도메인에 더한 사람, 그리고 도메인이 자기 이름이 아닌 jump 프로젝트를 탈 때 reach 파일이 그 프로젝트의 {@code jump} 행을 준 사람.
 * 더는 로그인할 수 없는 계정은 아무것도 쓰지 못한다. 경로는 reach 파일의 것이다: 누구든 그 프로젝트의 {@code jump} 행이 있으면
 * jump 호스트를, 아니면 그 사람 PC 의 고객사 VPN 을 지난다.
 *
 * <p>불변식: reach 파일이 있는데 지금 읽히지 않으면 경로를 모르므로 아무도 어느 도메인도 쓰지 못한다(fail closed). 판정은 기억하지
 * 않고 물을 때마다 다시 읽는다.
 */
@Component
public class CustomerDomainAccess {

    public static final String ROUTE_JUMP = "jump";
    public static final String ROUTE_CUSTOMER_VPN = "customer_vpn";

    private final CustomerDomainStore domains;
    private final ReachFileReader reach;
    private final Accounts accounts;
    private final Permissions permissions;
    private final QuringDomainUserRepository users;

    CustomerDomainAccess(CustomerDomainStore domains, ReachFileReader reach, Accounts accounts, Permissions permissions,
                         QuringDomainUserRepository users) {
        this.domains = domains;
        this.reach = reach;
        this.accounts = accounts;
        this.permissions = permissions;
        this.users = users;
    }

    /** 한 사람이 지금 쓸 수 있는 도메인과 그 경로, 이름 순. */
    public record UsableDomain(CustomerDomain domain, String route, ReachRow row) {}

    public List<UsableDomain> usableBy(String userId) {
        return usableBy(userId, reach.read());
    }

    private List<UsableDomain> usableBy(String userId, ReachFileReader.Snapshot snapshot) {
        if (!snapshot.readable() || userId == null || userId.isBlank() || accounts.usable(userId).isEmpty()) {
            return List.of();
        }
        boolean manager = permissions.holds(userId, RemoteDirPermissions.DOMAIN_MANAGE);
        List<UsableDomain> out = new ArrayList<>();
        for (CustomerDomain d : domains.list()) {
            if (manager || opened(d, userId, snapshot)) {
                out.add(withRoute(d, snapshot));
            }
        }
        return List.copyOf(out);
    }

    public Optional<UsableDomain> usable(String name, String userId) {
        return usableBy(userId).stream().filter(u -> u.domain().name().equals(name)).findFirst();
    }

    /** 이 사람이 도메인을 쓸 수 없음이 분명한가 — reach 파일이 지금 읽히지 않아 모르는 것이면 {@code false}. */
    boolean closed(String name, String userId) {
        ReachFileReader.Snapshot snapshot = reach.read();
        return snapshot.readable() && usableBy(userId, snapshot).stream().noneMatch(u -> u.domain().name().equals(name));
    }

    /** 역할·목록·jump 프로젝트가 이 사람에게 도메인을 여는가 — 지금 로그인할 수 있는지와 경로는 보지 않는다. */
    boolean open(CustomerDomain d, String userId) {
        return permissions.holds(userId, RemoteDirPermissions.DOMAIN_MANAGE) || opened(d, userId, reach.read());
    }

    private boolean opened(CustomerDomain d, String userId, ReachFileReader.Snapshot snapshot) {
        return listed(d, userId) || grantedProject(d, userId, snapshot);
    }

    private boolean listed(CustomerDomain d, String userId) {
        return users.existsById(new QuringDomainUser.Key(d.name(), userId));
    }

    // 다른 jump 프로젝트를 타는 도메인은 그 프로젝트를 받은 모두가 쓴다 — 그 계정을 그들 중 하나가 등록했다. 자기 이름의 도메인은
    // quring 의 목록만 본다.
    private static boolean grantedProject(CustomerDomain d, String userId, ReachFileReader.Snapshot snapshot) {
        if (d.jumpProject().equals(d.name())) {
            return false;
        }
        return snapshot.rowsOf(userId).stream().anyMatch(r -> r.isJumpRoute() && d.jumpProject().equals(r.host()));
    }

    // 사람의 행: jump 경로면 그 프로젝트의 jump 행(jump 호스트와 거기서 연 주소), 아니면 도메인의 대상으로 만든 customer_vpn 행.
    // 어느 쪽이든 계정은 싣지 않는다.
    private static UsableDomain withRoute(CustomerDomain d, ReachFileReader.Snapshot snapshot) {
        ReachRow jump = snapshot.jumpRowOf(d.jumpProject());
        if (jump != null) {
            return new UsableDomain(d, ROUTE_JUMP, new ReachRow(d.name(), jump.address(), jump.port(), null, ROUTE_JUMP, null,
                    jump.jump(), jump.targets(), null));
        }
        return new UsableDomain(d, ROUTE_CUSTOMER_VPN, new ReachRow(d.name(), d.targetHost(), d.targetPort(), null,
                ROUTE_CUSTOMER_VPN, null, null, null, null));
    }
}
