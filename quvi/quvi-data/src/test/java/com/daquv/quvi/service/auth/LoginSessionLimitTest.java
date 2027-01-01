package com.daquv.quvi.service.auth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.LoginSession;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.LoginSessionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.user.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 계정의 web UI 로그인 세션이 배포가 정한 동시 로그인 수에 닿으면 새 로그인이 가장 오래된 것을 끝내고, 그 끝을
 * 그 계정의 logout(Target {@code pushed_out})으로 한 번만 남긴다. 제한이 없으면 아무것도 끝내지 않는다. 유휴 시간이 지난 로그인 세션과 같은
 * browser 의 새 로그인이 바꾼 앞 로그인 세션(같은 계정의 것만)은 세지 않고, 비밀번호가 바뀌면 그 계정의 로그인 세션은 그 순간부터 세지
 * 않는다 — 본인이 바꿨으면 바꾼 그 browser 의 것만 이어 센다. 한 주 넘게 쓰이지 않은 행은 어느 계정의 로그인에서든, 지운 계정의 행은 계정을
 * 지울 때 지운다.
 *
 * Rule: AR-I28
 */
class LoginSessionLimitTest extends BaseIntegrationTest {

    @Autowired
    private LoginSessionService loginSessions;

    @Autowired
    private LoginSessionRepository loginSessionRepository;

    @Autowired
    private UniverseConfigRepository universeConfigRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private UserService users;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder encoder;

    @Test
    void theNewestLoginPushesOutTheOldestOnceTheLimitIsReached() {
        limit(2);
        String oldest = loginSessions.open("ls-push", 3600, null);
        String middle = loginSessions.open("ls-push", 3600, null);

        String newest = loginSessions.open("ls-push", 3600, null);

        assertThat(loginSessions.touch(oldest, "ls-push")).as("가장 오래된 browser 는 다음 요청에서 밀려났다고 듣는다").isFalse();
        assertThat(loginSessions.touch(middle, "ls-push")).isTrue();
        assertThat(loginSessions.touch(newest, "ls-push")).isTrue();
        assertThat(logouts("ls-push")).containsExactly(LoginSessionService.PUSHED_OUT);
    }

    @Test
    void thePushedOutEndIsNotRecordedAgainWhenTheBrowserEnds() {
        limit(1);
        String first = loginSessions.open("ls-again", 3600, null);
        loginSessions.open("ls-again", 3600, null);

        assertThat(loginSessions.close(first, "ls-again"))
                .as("밀려난 로그인 세션의 끝은 밀어낸 로그인이 이미 남겼다 — 부르는 쪽이 다시 남기지 않게 알린다").isTrue();
        assertThat(logouts("ls-again")).containsExactly(LoginSessionService.PUSHED_OUT);
    }

    @Test
    void withoutALimitNothingEnds() {
        String first = loginSessions.open("ls-free", 3600, null);
        loginSessions.open("ls-free", 3600, null);
        loginSessions.open("ls-free", 3600, null);

        assertThat(loginSessions.touch(first, "ls-free")).isTrue();
        assertThat(logouts("ls-free")).isEmpty();
    }

    @Test
    void aLoginSessionPastItsIdleTimeNoLongerCounts() {
        limit(1);
        String abandoned = loginSessions.open("ls-idle", 600, null);
        LoginSession row = loginSessionRepository.findById(abandoned).orElseThrow();
        row.setTouchedAt(LocalDateTime.now().minusHours(1));
        loginSessionRepository.saveAndFlush(row);

        loginSessions.open("ls-idle", 600, null);

        assertThat(logouts("ls-idle")).as("로그아웃 없이 닫힌 browser 는 유휴 시간이 지나면 세지 않는다 — 밀어낼 것이 없다").isEmpty();
    }

    @Test
    void theSameBrowsersNewLoginDoesNotPushOutItsOwnPreviousLogin() {
        limit(1);
        String previous = loginSessions.open("ls-same", 3600, null);

        loginSessions.open("ls-same", 3600, previous);

        assertThat(logouts("ls-same")).isEmpty();
    }

    @Test
    void anotherAccountsLoginSessionsAreNotCounted() {
        limit(1);
        String other = loginSessions.open("ls-other-a", 3600, null);

        loginSessions.open("ls-other-b", 3600, null);

        assertThat(loginSessions.touch(other, "ls-other-a")).isTrue();
        assertThat(logouts("ls-other-a")).isEmpty();
    }

    @Test
    void aRowAbandonedForAWeekIsRemovedAtAnyAccountsLogin() {
        String abandoned = loginSessions.open("ls-gone", 600, null);
        LoginSession row = loginSessionRepository.findById(abandoned).orElseThrow();
        row.setTouchedAt(LocalDateTime.now().minusDays(8));
        loginSessionRepository.saveAndFlush(row);

        loginSessions.open("ls-someone-else", 600, null);

        assertThat(loginSessionRepository.findById(abandoned))
                .as("다시 로그인하지 않는 계정(지운 계정 포함)의 행은 그 계정의 로그인이 치울 수 없다").isEmpty();
    }

    @Test
    void anotherAccountsLoginSessionIsNotDroppedAsReplaced() {
        limit(1);
        String others = loginSessions.open("ls-owner", 3600, null);

        loginSessions.open("ls-intruder", 3600, others);

        assertThat(loginSessionRepository.findById(others)).as("같은 browser 를 이은 것은 같은 사람의 앞 로그인뿐이다").isPresent();
    }

    private void limit(int limit) {
        UniverseConfig row = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .orElseGet(() -> UniverseConfig.builder().universeId(UniverseConfig.DEPLOYMENT_ROW_ID).build());
        row.setLoginConcurrentLimit(limit);
        universeConfigRepository.saveAndFlush(row);
    }

    private List<String> logouts(String userId) {
        return auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(userId, PageRequest.of(0, 20))
                .stream()
                .filter(line -> AuditLogService.ACTION_LOGOUT.equals(line.getAction()))
                .map(AuditLog::getTarget)
                .toList();
    }
}
