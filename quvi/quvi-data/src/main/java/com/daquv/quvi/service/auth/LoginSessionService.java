package com.daquv.quvi.service.auth;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.LoginSession;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.LoginSessionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 계정이 쥔 web UI 로그인 세션을 인스턴스를 가로질러 센다 — 새 로그인이 계정당 동시 로그인 수를 넘기면 가장 오래된 것부터 끝낸다.
 * 세는 것은 web_quvi 가 이 자리에 연 것뿐이다: MCP·API Key·위임 인증·UI 점검 진입·앞단 인증 배포는 열지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginSessionService {

    /** 더 새 로그인이 밀어내 끝난 로그인 세션 — Audit Log 의 logout Target 이다. */
    public static final String PUSHED_OUT = "pushed_out";

    // 쓰인 시각을 매 요청 적으면 화면이 내는 요청마다 쓰기가 하나 붙는다. 그만큼 늦게 적히므로 산 것으로 세는 쪽에 그 두 배의 여유를 둔다 —
    // 늦게 센 행은 web_quvi 에서는 아직 산 로그인을 죽은 것으로 쳐 동시 수에서 빼게 된다.
    static final Duration TOUCH_EVERY = Duration.ofMinutes(1);
    static final Duration GRACE = TOUCH_EVERY.multipliedBy(2);

    // 밀려난 행은 그 browser 가 다시 올 때 "밀려났다" 고 답하려고 남긴다. 다시 오지 않으면 web_quvi 가 유휴 끝을 알려 올 때 지워지고,
    // 그 인스턴스가 사라졌으면 이만큼 지나 여기서 지운다 — 그 뒤에 온 끝 알림은 기록을 하나 더 남길 수 있다.
    static final Duration KEEP_ENDED = Duration.ofDays(1);

    // 다시 로그인하지 않는 계정(지운 계정 포함)의 행은 그 계정의 로그인이 치우지 못한다 — 어느 로그인에서든 이만큼 쓰이지 않은 행을 함께
    // 지운다. 유휴 시간의 상한(1440분)과 남겨 두는 동안을 넉넉히 넘는다.
    static final Duration ABANDONED = Duration.ofDays(7);

    private final LoginSessionRepository loginSessionRepository;
    private final UniverseConfigRepository universeConfigRepository;
    private final AuditLogService auditLogService;

    /** 지금 배포가 정한 유휴 시간(분). 정하지 않았으면 null — web_quvi 배포의 기본 시간이 선다. */
    @Transactional(readOnly = true)
    public Integer idleMinutes() {
        return deploymentRow().map(UniverseConfig::getLoginIdleMinutes).orElse(null);
    }

    /**
     * 로그인 세션 하나를 연다. 동시 로그인 수가 정해져 있고 계정이 이미 그만큼(이상) 쥐었으면, 새 것을 더해 그 수가 되도록 가장 오래된
     * 것부터 끝내고 각각을 Target {@link #PUSHED_OUT} 의 logout 으로 남긴다.
     *
     * @param idleSeconds 이 로그인 세션에 web_quvi 가 건 유휴 시간. 1 이상
     * @param replaces    같은 browser 의 새 로그인이 바꾼 앞 로그인 세션. null 가능 — 그 끝 알림은 기다리지 않고 오므로, 여기서 먼저
     *                    빼지 않으면 사람이 자기 browser 에서 다시 로그인한 것을 밀려남으로 센다
     * @return 새 로그인 세션의 id
     */
    // 같은 계정의 두 로그인이 같은 순간 두 인스턴스에서 열리면 둘 다 같은 행을 끝내 줄이 둘 남거나, 한 번 동안 수를 하나 넘길 수 있다.
    // 계정 행을 잠가 막지 않는 것은 그 잠금이 로그인마다 붙는 데 비해 겹칠 일이 사람의 손으로는 거의 없어서다.
    @Transactional
    public String open(String userId, int idleSeconds, String replaces) {
        LocalDateTime now = LocalDateTime.now();
        loginSessionRepository.deleteTouchedBefore(now.minus(ABANDONED));
        List<LoginSession> live = new ArrayList<>();
        for (LoginSession held : loginSessionRepository.findByUserIdOrderByOpenedAtAscLoginSessionIdAsc(userId)) {
            // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 정확히 이 계정의 것만 센다.
            if (!held.getUserId().equals(userId)) {
                continue;
            }
            if (held.getLoginSessionId().equals(replaces)) {
                loginSessionRepository.delete(held);
            } else if (held.getEndedAt() == null && !idleSince(held, now, GRACE)) {
                live.add(held);
            } else if (held.getEndedAt() == null || idleSince(held, now, KEEP_ENDED)) {
                // 유휴 시간이 지난 행 — 그 browser 를 닫았거나 그 인스턴스가 사라졌다. 끝은 web_quvi 가 남기므로 지우기만 한다.
                loginSessionRepository.delete(held);
            }
        }
        Integer limit = deploymentRow().map(UniverseConfig::getLoginConcurrentLimit).orElse(null);
        if (limit != null && live.size() >= limit) {
            for (LoginSession oldest : live.subList(0, live.size() - limit + 1)) {
                oldest.setEndedAt(now);
                oldest.setEnding(PUSHED_OUT);
                // 끝난 것은 밀려난 browser 의 로그인이다 — 이 요청(새 로그인)의 단말 주소를 그 줄에 달지 않는다.
                try (AuditOrigin.Scope ignored = AuditOrigin.withoutRequest()) {
                    auditLogService.recordAs(userId, AuditLogService.ACTION_LOGOUT, PUSHED_OUT, true, null, null);
                }
            }
            log.info("동시 로그인 수를 넘어 앞 로그인 세션을 끝낸다 (userId={}, limit={}, ended={})",
                    userId, limit, live.size() - limit + 1);
        }
        String id = UUID.randomUUID().toString();
        loginSessionRepository.save(LoginSession.builder()
                .loginSessionId(id)
                .userId(userId)
                .openedAt(now)
                .touchedAt(now)
                .idleSeconds(idleSeconds)
                .build());
        return id;
    }

    /**
     * 그 로그인 세션의 browser 가 요청을 보냈다 — 쓰인 시각을 옮기고, 아직 서는지 답한다.
     *
     * @return 밀려나 끝났으면 false. 모르는 id(이미 지웠거나 다른 배포의 것)는 true — 여기서 모르는 것을 끝난 것으로 읽지 않는다
     */
    @Transactional
    public boolean touch(String loginSessionId, String userId) {
        LoginSession session = loginSessionRepository.findById(loginSessionId).orElse(null);
        if (session == null || !session.getUserId().equals(userId)) {
            return true;
        }
        if (session.getEndedAt() != null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        if (session.getTouchedAt().plus(TOUCH_EVERY).isBefore(now)) {
            session.setTouchedAt(now);
        }
        return true;
    }

    /**
     * web_quvi 가 그 로그인 세션을 끝냈다 — 행을 지운다.
     *
     * @return 이미 밀려나 끝난 것이었는가. 그 끝은 밀어낸 로그인이 남겼으므로 부르는 쪽은 다시 남기지 않는다
     */
    @Transactional
    public boolean close(String loginSessionId, String userId) {
        LoginSession session = loginSessionRepository.findById(loginSessionId).orElse(null);
        if (session == null || !session.getUserId().equals(userId)) {
            return false;
        }
        loginSessionRepository.delete(session);
        return PUSHED_OUT.equals(session.getEnding());
    }

    private static boolean idleSince(LoginSession session, LocalDateTime now, Duration margin) {
        return session.getTouchedAt().plusSeconds(session.getIdleSeconds()).plus(margin).isBefore(now);
    }

    private Optional<UniverseConfig> deploymentRow() {
        return universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID);
    }
}
