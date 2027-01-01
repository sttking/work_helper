package com.daquv.quvi.service.user;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.config.security.VirtualCustomer;
import com.daquv.quvi.dto.auth.RoleGrantDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 사람의 역할을 읽는 단일 자리.
 *
 * <p>invariant: 역할 행은 quring 만 바꾼다 — IdP 로 선 역할도 quring 의 로그인이 정한다. 여기서 쓰면 quring 이 준 것을 거둔다.
 */
@Service
@RequiredArgsConstructor
public class UserRoleService {

    private static final Set<QuviRole> DEPLOYMENT_WIDE = EnumSet.of(QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN);

    private final UserRoleRepository userRoleRepository;
    private final UserRepository userRepository;
    private final DeletedUserIdService deletedUserIds;
    private final SettingService settingService;

    /**
     * 사람의 역할 — 두 출처의 합을 Semantic Layer 사다리로 펼친 것. 판정은 모두 이것을 본다.
     */
    @Transactional(readOnly = true)
    public Set<QuviRole> rolesOf(User user) {
        List<UserRole> rows = userRoleRepository.findByUserId(user.getUserId());
        Set<QuviRole> roles = EnumSet.noneOf(QuviRole.class);
        for (UserRole row : rows) {
            roles.add(row.getRole());
        }
        return QuviRole.expand(roles);
    }

    /** 없는 사람(null 포함)은 빈 집합 — 역할이 없는 사람과 같게 판정된다. */
    @Transactional(readOnly = true)
    public Set<QuviRole> rolesOfUserId(String userId) {
        if (userId == null) {
            return Set.of();
        }
        return userRepository.findLive(userId).map(this::rolesOf).orElse(Set.of());
    }

    /** 저장된 사람의 로그인 주체. */
    @Transactional(readOnly = true)
    public QuviUserDetails detailsOf(User user) {
        return new QuviUserDetails(user, rolesOf(user));
    }

    /**
     * 지금 저장소에 있는 그 사람의 로그인 주체. 사람이 지워졌거나 지금 들어올 수 없으면(만료·회수) empty.
     *
     * <p>계약: 연결이 오래 사는 채널(MCP session·WebSocket·콘솔 agent)은 신원만 들고 호출마다 이것을
     * 부른다 — 연결 때 만든 주체를 다시 쓰면 그사이 거둔 역할이 연결이 끝날 때까지 살아 있다.
     */
    @Transactional(readOnly = true)
    public Optional<Authentication> authenticationOf(String userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return userRepository.findLive(userId).filter(User::isUsableNow).map(user -> {
            QuviUserDetails details = detailsOf(user);
            return new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
        });
    }

    /**
     * 위임 신원(REST API key·WebSocket handshake)이 대는 행위자가 설 수 있는지 판정하는 단일 자리 — 설 수 있으면 저장된 계정이거나
     * 기본 Universe 의 역할 없는 비영속 사용자다.
     *
     * <p>계약: {@code userId} 는 null 일 수 있고 {@link DelegatedActor.Kind#NOT_REGISTERED} 로 거절된다. 행이 있으면 만료·회수된
     * 계정은 {@link DelegatedActor.Kind#STOPPED} 다 — 없는 사람과 같은 길로 보내면 역할 없는 사람으로 다시 들어온다.
     */
    @Transactional(readOnly = true)
    public DelegatedActor actorFor(String userId) {
        if (userId == null) {
            return DelegatedActor.refused(DelegatedActor.Kind.NOT_REGISTERED);
        }
        Optional<User> stored = userRepository.findLive(userId);
        if (stored.isPresent()) {
            User user = stored.get();
            return user.isUsableNow()
                    ? DelegatedActor.stands(DelegatedActor.Kind.LIVE, detailsOf(user))
                    : DelegatedActor.refused(DelegatedActor.Kind.STOPPED);
        }
        // 지워진 id 를 역할 없는 사용자로 세우면 남은 데이터를 승계한다 — 계정 생성 경로와 같은 이유로 막는다.
        if (deletedUserIds.isBlocked(userId)) {
            return DelegatedActor.refused(DelegatedActor.Kind.DELETED_ID);
        }
        if (settingService.deploymentDefaultUniverseId() == null) {
            return DelegatedActor.refused(DelegatedActor.Kind.NOT_REGISTERED);
        }
        return DelegatedActor.stands(DelegatedActor.Kind.VIRTUAL, VirtualCustomer.of(userId));
    }

    /**
     * handshake 가 미등록으로 세운 접속이 메시지마다 다시 설 때 쓰는 비영속 사용자. 저장소에 계정이 생겼거나 지워진 id 가 되면 empty —
     * 접속 중에 생긴 계정이 멈추면 역할 없는 사람으로 계속 서지 않고 거절된다.
     */
    @Transactional(readOnly = true)
    public Optional<Authentication> unregisteredActorOf(String userId) {
        DelegatedActor actor = actorFor(userId);
        return actor.kind() == DelegatedActor.Kind.VIRTUAL
                ? Optional.of(new ApiKeyAuthenticationToken(actor.details())) : Optional.empty();
    }

    @Transactional(readOnly = true)
    public List<RoleGrantDto> grantsOf(User user) {
        return userRoleRepository.findByUserId(user.getUserId()).stream().map(RoleGrantDto::of).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, List<RoleGrantDto>> grantsOf(Collection<User> users) {
        Map<String, List<RoleGrantDto>> byUser = new LinkedHashMap<>();
        if (users.isEmpty()) {
            return byUser;
        }
        List<String> userIds = users.stream().map(User::getUserId).toList();
        for (UserRole row : userRoleRepository.findByUserIdIn(userIds)) {
            byUser.computeIfAbsent(row.getUserId(), k -> new ArrayList<>()).add(RoleGrantDto.of(row));
        }
        for (User user : users) {
            byUser.computeIfAbsent(user.getUserId(), k -> new ArrayList<>());
        }
        return byUser;
    }

    @Transactional(readOnly = true)
    public long countHolders(QuviRole role) {
        return userRoleRepository.countHolders(role);
    }
}
