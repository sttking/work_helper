package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

/**
 * SecurityContext 에서 현재 사용자를 꺼내는 유틸리티.
 *
 * <p><b>미인증 시 동작이 두 갈래다</b> — 조회 계열({@code getCurrentUser*})은
 * <b>null</b> 을 돌려주고, {@link #getCurrentUserId()} 와 {@code require*} 계열만 예외를 던진다.
 * 조회 계열 반환값을 null 체크 없이 쓰지 말 것.
 */
public final class AuthContext {

    private AuthContext() {}

    public static String getCurrentUserId() {
        User user = getCurrentUser();
        if (user == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        return user.getUserId();
    }

    /**
     * 신원을 <b>묻기만</b> 할 때 — 미인증이면 null.
     *
     * <p>담당자를 세우는 자리들이 쓴다: 그 자리에서 사람이 없다는 것은 인증 실패가 아니라 담당자가
     * 비는 것이고, 그 귀결(그 경로가 멈춘다)은 호출자 domain 이 정한다.
     */
    public static String getCurrentUserIdOrNull() {
        User user = getCurrentUser();
        return user != null ? user.getUserId() : null;
    }

    public static QuviUserDetails getCurrentUserDetails() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }

        Object principal = authentication.getPrincipal();

        if (principal instanceof QuviUserDetails) {
            return (QuviUserDetails) principal;
        }

        return null;
    }

    public static User getCurrentUser() {
        QuviUserDetails userDetails = getCurrentUserDetails();
        if (userDetails != null) {
            return userDetails.getUser();
        }
        return null;
    }

    public static boolean isAuthenticated() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null &&
                authentication.isAuthenticated() &&
                !"anonymousUser".equals(authentication.getPrincipal());
    }

    /** Universe Admin 이 하는 일을 할 수 있는가 — System Admin 도 한다. */
    public static boolean hasUniverseAdminAccess() {
        return hasAnyRole(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN);
    }

    public static void requireUniverseAdminAccess() {
        if (!hasUniverseAdminAccess()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /** 미인증이면 빈 집합. */
    public static Set<QuviRole> getCurrentRoles() {
        QuviUserDetails userDetails = getCurrentUserDetails();
        return userDetails != null ? userDetails.getRoles() : Set.of();
    }

    public static boolean hasRole(QuviRole role) {
        return getCurrentRoles().contains(role);
    }

    public static boolean hasAnyRole(QuviRole... roles) {
        Set<QuviRole> held = getCurrentRoles();
        for (QuviRole role : roles) {
            if (held.contains(role)) {
                return true;
            }
        }
        return false;
    }

    /** 넘긴 역할 중 하나라도 있어야 통과한다. */
    public static void requireAnyRole(QuviRole... roles) {
        if (!hasAnyRole(roles)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    public static boolean hasAnyRole(Set<QuviRole> roles) {
        return getCurrentRoles().stream().anyMatch(roles::contains);
    }

    /** Universe 의 운영·Semantic Layer 기록을 읽는 자리 — {@link QuviRole#CURATION_READERS}. */
    public static void requireCurationReader() {
        if (!hasAnyRole(QuviRole.CURATION_READERS)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /** 그 기록의 상태를 바꾸는 자리 — {@link QuviRole#CURATORS}. */
    public static void requireCurator() {
        if (!hasAnyRole(QuviRole.CURATORS)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /** 배포 전체를 보는 사람인가 — 전 Universe 의 사람·코드·목록을 다룬다. */
    public static boolean isDeploymentWide() {
        return hasAnyRole(QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN);
    }
}
