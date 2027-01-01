package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import lombok.AccessLevel;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.Collections;
import java.util.Set;

/**
 * Spring Security UserDetails 구현체 — 사람과 그 사람의 역할 집합.
 *
 * <p>함정: 저장된 사람은 직접 감싸지 말고 {@code UserRoleService#detailsOf} 를 쓴다 — 역할을 손으로 넘기면 운영자가 거둔
 * 역할이 그 주체에 남는다.
 */
@Getter
public class QuviUserDetails implements UserDetails {

    @Getter(AccessLevel.NONE)
    private final User quviUser;

    private final Set<QuviRole> roles;

    public QuviUserDetails(User quviUser, Set<QuviRole> roles) {
        this.quviUser = quviUser;
        // 넘겨받은 집합이 이미 펼쳐졌어도 다시 펼친다 — 주체를 세우는 길이 여럿이라 한 곳이 잊으면 Maintainer 가 Editor 의 일에서 막힌다.
        this.roles = roles == null || roles.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(QuviRole.expand(roles));
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return QuviRole.authorityNamesOf(roles).stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
    }

    @Override
    public String getPassword() {
        return quviUser.getUserPwd();
    }

    @Override
    public String getUsername() {
        return quviUser.getUserId();
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    public User getUser() {
        return quviUser;
    }

    public String getUserId() {
        return quviUser.getUserId();
    }

    public String getUserNm() {
        return quviUser.getUserNm();
    }

    public boolean hasRole(QuviRole role) {
        return roles.contains(role);
    }
}
