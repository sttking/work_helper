package com.daquv.quvi.service.auth;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 사람이 비밀번호로 들어오는 문이 이 배포에 열려 있는가({@code quvi.auth.password-login-enabled}). 비밀번호를 받는 문(web 로그인·MCP
 * initialize·2차 인증 단계·가입·본인 변경·운영자 초기화)이 한 인스턴스를 공유한다 — 한 문만 빠지면 IdP 로 모은 배포에 그 문으로는
 * 비밀번호가 계속 통한다.
 */
@Slf4j
@Component
public class PasswordLogin {

    private final boolean enabled;

    public PasswordLogin(@Value("${quvi.auth.password-login-enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 꺼져 있으면 {@code PASSWORD_LOGIN_OFF}. 비밀번호를 보기 전에, id 별 일시 중지보다 먼저 부른다 — 닫힌 문이 비밀번호가 맞는지
     * 알려 주거나 IdP 로는 들어올 id 를 멈추게 하면 안 된다.
     */
    public void requireEnabled() {
        if (!enabled) {
            log.warn("비밀번호 로그인이 꺼진 배포의 비밀번호 시도를 거절");
            throw new BusinessException(ExceptionMessage.PASSWORD_LOGIN_OFF);
        }
    }
}
