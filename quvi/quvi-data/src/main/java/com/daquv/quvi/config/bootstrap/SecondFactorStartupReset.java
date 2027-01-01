package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 기기를 잃은 사람의 2차 인증을 배포 설정으로 푼다 — 마지막 Access Admin 이 잠겨도 화면이 아닌 길이 하나 남아야 한다.
 *
 * <p>계약: 목록에 든 사람은 <b>기동할 때마다</b> 풀린다. 푼 사람이 다시 등록해도 다음 기동에 또 풀리므로, 푼 뒤에는 설정을
 * 비워야 한다. 없는 id 는 건너뛰고 경고한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecondFactorStartupReset implements ApplicationRunner {

    private static final String ACTOR = "bootstrap";

    private final UserRepository userRepository;
    private final SecondFactorService secondFactorService;
    private final AuditLogService auditLogService;

    @Value("${quvi.auth.second-factor.reset-user-ids:}")
    private String resetUserIds;

    @Override
    public void run(ApplicationArguments args) {
        if (resetUserIds == null || resetUserIds.isBlank()) {
            return;
        }
        Arrays.stream(resetUserIds.split(",")).map(String::trim).filter(id -> !id.isEmpty()).forEach(id -> {
            if (userRepository.findLive(id).isEmpty()) {
                log.warn("2차 인증 초기화 생략: 없는 사용자 ID 다: {}", id);
                return;
            }
            secondFactorService.reset(id);
            auditLogService.recordAs(ACTOR, AuditLogService.ACTION_SECOND_FACTOR_RESET, id, true, null,
                    "quvi.auth.second-factor.reset-user-ids");
            log.warn("배포 설정으로 2차 인증을 풀었다: userId={} — 풀린 뒤에는 이 설정을 비워야 한다", id);
        });
    }
}
