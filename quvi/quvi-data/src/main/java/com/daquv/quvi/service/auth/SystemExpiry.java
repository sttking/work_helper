package com.daquv.quvi.service.auth;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.ProductZone;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 배포의 사용 기한({@code system.expire.date}, yyyyMMdd). 사람을 세우는 문이 모두 한 인스턴스를 공유한다 — 비밀번호 문(web
 * 로그인·MCP initialize), IdP 로그인, MCP access token, 그리고 앞단의 링크 진입·앞단 인증·UI 점검이 묻는
 * {@code /api/auth/system-expiry}. 한 문만 빠지면 기한이 지난 배포에 그 문으로는 계속 들어온다.
 */
@Slf4j
@Component
public class SystemExpiry {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    // 호스트 TZ 를 따르면 같은 기한이 배포마다 다른 날 끝난다 — 다른 날짜 판단처럼 Asia/Seoul 로 고정한다.
    private static final ZoneId EXPIRY_ZONE = ProductZone.ZONE;

    private final String systemExpireDate;
    private final Clock clock;

    @Autowired
    public SystemExpiry(@Value("${system.expire.date:}") String systemExpireDate) {
        this(systemExpireDate, Clock.systemUTC());
    }

    SystemExpiry(String systemExpireDate, Clock clock) {
        this.systemExpireDate = systemExpireDate;
        this.clock = clock;
    }

    /**
     * 비어 있으면 검사하지 않는다. 기한 당일까지는 통과하고 다음 날부터 {@code SYSTEM_EXPIRED}, 값을 읽지 못하면
     * {@code INTERNAL_ERROR}.
     */
    public void requireNotExpired() {
        if (systemExpireDate != null && !systemExpireDate.isBlank()) {
            try {
                LocalDate expireDate = LocalDate.parse(systemExpireDate, DATE_FORMATTER);
                LocalDate currentDate = LocalDate.ofInstant(clock.instant(), EXPIRY_ZONE);

                if (currentDate.isAfter(expireDate)) {
                    log.warn("시스템 만료됨: 만료일: {}", expireDate);
                    throw new BusinessException(ExceptionMessage.SYSTEM_EXPIRED);
                }
            } catch (DateTimeParseException e) {
                log.error("system.expire.date 형식 오류 (yyyyMMdd 필요): '{}'", systemExpireDate, e);
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "시스템 설정 오류가 발생했습니다.", e);
            }
        }
    }
}
