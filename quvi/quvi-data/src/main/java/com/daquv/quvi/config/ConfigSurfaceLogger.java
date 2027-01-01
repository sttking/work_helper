package com.daquv.quvi.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;


/**
 * 기동 시 설정 표면({@link ConfigSurface})의 해석값을 1회 남긴다.
 *
 * <p>why: 이 코드베이스의 설정 키는 이름이 어긋나도 예외 없이 기본값으로 흘러 정상 기동한다.
 * 기동을 거부하면 그 대가를 접근할 수 없는 고객사 배포가 치르므로, 거부 대신
 * "무엇이 실제로 먹었는가"를 드러내는 쪽을 택했다. 설정이 안 먹은 서버와 먹은 서버를 구분할
 * 유일한 수단이 이 로그다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConfigSurfaceLogger {

    private final Environment environment;

    @EventListener(ApplicationReadyEvent.class)
    public void logResolvedSurface() {
        log.info("=== config surface ===");
        ConfigSurface.L1.forEach(k -> logKey("L1", k));
        ConfigSurface.L2.forEach(k -> logKey("L2", k));
    }

    private void logKey(String tier, ConfigSurface.Key key) {
        String resolved = environment.getProperty(key.name(), "");
        if (key.secret()) {
            log.info("  {} {} = {}", tier, key.name(),
                    resolved.isBlank() ? "(미설정) — " + key.blankMeaning() : "(설정됨)");
            return;
        }
        if (resolved.isBlank() && key.blankMeaning() != null) {
            log.info("  {} {} = (미설정) — {}", tier, key.name(), key.blankMeaning());
            return;
        }
        // 목록의 기본값은 yml 과 글자로 맞추려고 ${ENV:기본값} 원문이라, 해석한 뒤에야 resolved 와 견줄 수 있다.
        boolean isDefault = resolved.equals(environment.resolvePlaceholders(key.defaultValue()));
        log.info("  {} {} = {}{}", tier, key.name(), resolved, isDefault ? "  (기본값)" : "");
    }
}
