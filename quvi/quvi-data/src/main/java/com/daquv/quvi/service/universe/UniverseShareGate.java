package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.user.UserRoleService;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 저장물(저장 SQL·보고서)을 범위에 여는 역할의 단일 판정. 표면마다 역할 집합을 따로 들면 한쪽만
 * 넓어졌을 때 "저장 SQL 은 되는데 보고서는 안 되는" 사람이 생기고, 그 차이를 설명할 규칙이 없다.
 *
 * <p>역할은 요청이 아니라 저장된 신원에서 읽는다 — 요청이 실어 온 값을 읽으면 게이트가 자기가
 * 검사할 값을 피검사자에게서 받는 것이 된다.
 */
@Component
@RequiredArgsConstructor
public class UniverseShareGate {

    private final UserRoleService userRoleService;

    /** Universe Admin·System Admin 만 공유를 연다. 그 밖은 자기 것만 본다. */
    public boolean isSharer(String userId) {
        Set<QuviRole> roles = userRoleService.rolesOfUserId(userId);
        return roles.contains(QuviRole.UNIVERSE_ADMIN) || roles.contains(QuviRole.SYSTEM_ADMIN);
    }

    /**
     * @param deniedMessage 사용자 눈에 그대로 나가는 문장 — 무엇을 공유하려다 막혔는지는 표면만 안다
     */
    public void requireSharer(String userId, String deniedMessage) {
        if (!isSharer(userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, deniedMessage);
        }
    }
}
