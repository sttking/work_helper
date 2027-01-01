package com.daquv.quviagent.account;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 브라우저 로그인 세션 — 로그인이 끝나면 하나 열리고, 쿠키는 그 id 에 서명을 붙인 글자다. 쓰지 않은 채 {@code idle-minutes} 가
 * 지나거나 동시 한도에 밀리거나 비밀번호가 바뀌면 끝난다.
 *
 * <p>계약: 쿠키는 세션을 가리킬 뿐 사람을 싣지 않는다 — 사람은 늘 이 표의 줄에서 읽는다. 쿠키 값은 로그에 남기지 않는다.
 *
 * <p>invariant: 끝난 세션 하나에 로그아웃 줄은 많아야 하나다 — 끝내는 쪽은 "아직 안 끝났으면 끝낸다"를 이긴 하나뿐이다. 비밀번호
 * 변경이 닫는 세션과 같은 사람의 새 로그인이 갈아 끼운 세션은 줄이 없다(앞뒤 줄이 그 사연이다).
 */
@Slf4j
@Service
public class LoginSessions {

    /** 허용 이메일 목록에서 빠져 끝난 세션의 사연 — 로그아웃 줄의 대상이 된다. */
    public static final String ALLOWED_EMAIL_REMOVED = "allowed_email_removed";

    static final String COOKIE_PURPOSE = "qls";
    private static final String PROBE_FIELD = "probe";
    // 몇 초마다 쓰는 화면이 줄을 매번 고치지 않게 — 이보다 자주 오면 시각만 본다.
    private static final long TOUCH_EVERY_SECONDS = 60;
    // 쓰지 않은 지 오래된 줄은 열 때 함께 지운다.
    private static final long PURGE_AFTER_DAYS = 7;
    // 쉬는 한도의 하한(LoginTerms 의 하한과 같다) — 이보다 짧게 쉰 세션은 아직 끝났을 수 없다.
    private static final long MIN_IDLE_MINUTES = 5;
    private static final int SWEEP_SLICE = 500;

    private final QuringLoginSessionRepository sessions;
    private final SignedPayloads signed;
    private final LoginTerms terms;
    private final AccountAudit audit;
    private final Clock clock;
    // 로그인이 든 조회 목적 — 세션이 끝나면 함께 버린다. 없으면(Spring 밖 조립) 버릴 것이 없다.
    private InquiryPurposeHolds purposes;
    private SignInEndings endings;

    @Autowired
    LoginSessions(QuringLoginSessionRepository sessions, SignedPayloads signed, AccountAudit audit, LoginTerms terms) {
        this(sessions, signed, audit, terms, Clock.systemUTC());
    }

    LoginSessions(QuringLoginSessionRepository sessions, SignedPayloads signed, AccountAudit audit, LoginTerms terms,
                  Clock clock) {
        this.sessions = sessions;
        this.signed = signed;
        this.terms = terms;
        this.audit = audit;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setPurposes(InquiryPurposeHolds purposes) {
        this.purposes = purposes;
    }

    @Autowired(required = false)
    void setEndings(SignInEndings endings) {
        this.endings = endings;
    }

    /**
     * 쿠키가 가리키는 살아 있는 세션이 {@code userId} 의 것이면 그 세션의 id — 그 로그인이 무엇을 드는지(조회 목적)의 열쇠다. 시각을
     * 밀지 않는다.
     */
    @Transactional(readOnly = true)
    public Optional<String> liveSessionOf(String cookie, String userId) {
        LocalDateTime now = now();
        return idOf(cookie).flatMap(sessions::findById)
                .filter(s -> s.liveAt(now) && s.getUserId().equals(userId))
                .map(QuringLoginSession::getLoginSessionId);
    }

    /** {@link #liveSessionOf} 가 준 그 세션이 아직 {@code userId} 의 살아 있는 세션인가. 시각을 밀지 않는다. */
    @Transactional(readOnly = true)
    public boolean isLive(String loginSessionId, String userId) {
        LocalDateTime now = now();
        return sessions.findById(loginSessionId).filter(s -> s.liveAt(now) && s.getUserId().equals(userId)).isPresent();
    }

    /**
     * 쿠키가 가리키는 살아 있는 세션의 사람. {@link #resolve} 와 달리 시각을 밀지 않는다 — 사람의 입력이 아닌 곳(앱의 갱신 확인)이
     * 세션의 쉬는 시계를 늦추지 못한다.
     */
    @Transactional(readOnly = true)
    public Optional<String> peek(String cookie) {
        LocalDateTime now = now();
        return idOf(cookie).flatMap(sessions::findById).filter(s -> s.liveAt(now)).map(QuringLoginSession::getUserId);
    }

    /** 세션을 열고 쿠키 값을 돌려준다. 동시 한도에 닿았으면 가장 오래된 세션을 밀어낸다. */
    @Transactional
    public String open(String userId) {
        return open(userId, null, null);
    }

    /**
     * 화면 점검 문이 연 세션이면 {@code probe} 가 그 정도(읽기 전용·전체)이고, 쿠키가 그 표시를 서명 안에 싣는다 — 표시가 없는
     * 쿠키로 바꿔 달 길이 없다. 점검 세션도 동시 한도에 든다.
     *
     * @param replaced 이 브라우저가 들고 온 앞 로그인 쿠키. 없으면 null. 그 세션은 한도를 세기 전에 닫는다 — 같은 사람이면 줄이 없고
     *                 (다음 줄이 그 로그인이다), 다른 사람이면 앞 사람의 로그아웃({@code user})이다
     */
    @Transactional
    public String open(String userId, UiProbeMode probe, String replaced) {
        LocalDateTime now = now();
        LoginTerms.Terms current = terms.current();
        int concurrentLimit = current.concurrentLimit();
        sessions.deleteTouchedBefore(now.minusDays(PURGE_AFTER_DAYS));
        Optional<String> replacedId = idOf(replaced);
        replacedId.flatMap(sessions::findById).ifPresent(s -> endReplaced(s, userId, now));
        if (concurrentLimit > 0) {
            // web_quvi 가 연 세션도 센다. 대소문자를 가리지 않는 collation 에서 찾힌 다른 표기의 id 는 남의 것이다.
            List<QuringLoginSession> live = sessions.findByUserIdOrderByOpenedAtAscLoginSessionIdAsc(userId).stream()
                    .filter(s -> s.getUserId().equals(userId) && s.countsAt(now))
                    // 방금 끝낸 줄도 이 트랜잭션에서는 끝나기 전 모습으로 읽힌다 — id 로 뺀다.
                    .filter(s -> !s.getLoginSessionId().equals(replacedId.orElse(null))).toList();
            for (int i = 0; i <= live.size() - concurrentLimit; i++) {
                end(live.get(i), QuringLoginSession.PUSHED_OUT, now);
            }
        }
        String id = QuringLoginSession.newId();
        sessions.save(new QuringLoginSession(id, userId, now, current.idleSeconds()));
        // 새 로그인은 조회 목적을 들지 않은 채 시작한다(IP-I2) — 토큰은 사람마다라 앞 로그인이 든 것도 여기서 버린다.
        if (purposes != null) {
            purposes.forget(userId);
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("sid", id);
        if (probe == UiProbeMode.READ_ONLY || probe == UiProbeMode.FULL) {
            body.put(PROBE_FIELD, probe.name());
        }
        return signed.sign(COOKIE_PURPOSE, body, 0);
    }

    /** 이 쿠키가 화면 점검 문이 세운 세션의 것이면 문이 앉힌 정도. 서명만 본다 — 세션이 아직 살아 있는지는 보지 않는다. */
    public Optional<UiProbeMode> probeMark(String cookie) {
        return signed.verify(COOKIE_PURPOSE, cookie).map(b -> b.path(PROBE_FIELD).asText(null))
                .flatMap(UiProbeMode::parse).filter(m -> m != UiProbeMode.OFF);
    }

    /** 쿠키가 가리키는 살아 있는 세션의 사람. 쓰였으니 시각을 민다. */
    @Transactional
    public Optional<String> resolve(String cookie) {
        return use(cookie).map(QuringLoginSession::getUserId);
    }

    /**
     * {@link #resolve} 처럼 시각을 밀고, 그 세션이 열릴 때 받은 쉬는 한도(초)를 돌려준다 — 화면의 시계가 이 값에서 센다. 살아 있는
     * 세션이 없으면 비어 있다.
     */
    @Transactional
    public Optional<Integer> extend(String cookie) {
        return use(cookie).map(QuringLoginSession::getIdleSeconds);
    }

    private Optional<QuringLoginSession> use(String cookie) {
        Optional<String> id = idOf(cookie);
        if (id.isEmpty()) {
            return Optional.empty();
        }
        LocalDateTime now = now();
        Optional<QuringLoginSession> row = sessions.findById(id.get());
        row.filter(s -> s.timedOutAt(now)).ifPresent(s -> end(s, QuringLoginSession.TIMEOUT, now));
        Optional<QuringLoginSession> found = row.filter(s -> s.liveAt(now));
        found.ifPresent(s -> {
            if (s.getTouchedAt().plusSeconds(TOUCH_EVERY_SECONDS).isBefore(now)) {
                s.touch(now);
                sessions.save(s);
            }
        });
        return found;
    }

    /** 쓰지 않은 채 한도를 넘긴 세션을 끝내고 그 끝({@code timeout})을 남긴다 — 그 브라우저가 다시 오지 않아도 남도록. */
    @Scheduled(initialDelayString = "${quvi.agent.login.timeout-sweep-ms:60000}",
            fixedDelayString = "${quvi.agent.login.timeout-sweep-ms:60000}")
    @Transactional
    public void endTimedOut() {
        LocalDateTime now = now();
        for (QuringLoginSession s : sessions.findOpenTouchedBefore(now.minusMinutes(MIN_IDLE_MINUTES),
                PageRequest.of(0, SWEEP_SLICE))) {
            if (s.openedByQuring()) {
                if (s.timedOutAt(now)) {
                    end(s, QuringLoginSession.TIMEOUT, now);
                }
            } else if (!s.countsAt(now)) {
                // web_quvi 의 세션 — 그 끝은 web_quvi 가 남기므로 quvi-data 처럼 줄만 지운다. 쓰인 시각이 늦게 적히니 여유가 지난 뒤에.
                sessions.deleteById(s.getLoginSessionId());
            }
        }
    }

    /** 화면의 쉬는 시계가 다 됐다 — 세션을 지금 쉼으로({@code timeout}) 끝낸다. 이미 끝났거나 없는 세션이면 아무것도 하지 않는다. */
    @Transactional
    public void expire(String cookie) {
        // 서버의 한도를 기다리지 않는다 — 열린 화면의 토큰 갱신·자동 요청도 세션을 밀어서, 사람이 떠난 화면의 세션은 서버 혼자서는
        // 끝나지 않는다.
        idOf(cookie).flatMap(sessions::findById).filter(s -> s.getEndedAt() == null)
                .ifPresent(s -> end(s, QuringLoginSession.TIMEOUT, now()));
    }

    /** 쿠키가 가리키는 세션이 같은 계정의 더 새 로그인에 밀려 끝났는가 — 화면이 만료 대신 그 까닭을 띄우도록. */
    @Transactional(readOnly = true)
    public boolean pushedOut(String cookie) {
        return idOf(cookie).flatMap(sessions::findById)
                .map(s -> QuringLoginSession.PUSHED_OUT.equals(s.getEnding())).orElse(false);
    }

    @Transactional
    public void close(String cookie) {
        idOf(cookie).ifPresent(id -> {
            if (purposes != null) {
                sessions.findById(id).ifPresent(s -> purposes.sessionEnded(s.getUserId(), id));
            }
            sessions.deleteById(id);
            if (endings != null) {
                endings.ended(id);
            }
        });
    }

    /** 비밀번호가 바뀌면 그 사람의 모든 세션을 끝낸다 — 옛 비밀번호를 쥔 사람의 로그인이 남지 않게. */
    @Transactional
    public void closeAll(String userId) {
        sessions.deleteByUserId(userId);
        if (purposes != null) {
            purposes.forget(userId);
        }
        if (endings != null) {
            endings.allEnded(userId);
        }
    }

    /**
     * 그 사람의 모든 세션을 {@link #closeAll} 처럼 끝내되, 열려 있던 세션마다 로그아웃 줄을 남긴다 — 끝낸 일의 줄이 그 사람을 대지 않을 때.
     *
     * @param ending 로그아웃 줄의 대상이 될 짧은 코드. 자유 글이 아니다
     */
    @Transactional
    public void endAll(String userId, String ending) {
        LocalDateTime now = now();
        for (QuringLoginSession s : sessions.findByUserIdOrderByOpenedAtAscLoginSessionIdAsc(userId)) {
            // 이미 쉬는 한도를 넘긴 세션은 이 일로 끝난 것이 아니다. web_quvi 가 연 것이면 그 끝은 web_quvi 가 남긴다.
            if (s.openedByQuring() || s.countsAt(now)) {
                end(s, s.openedByQuring() && s.timedOutAt(now) ? QuringLoginSession.TIMEOUT : ending, now);
            }
        }
        closeAll(userId);
    }

    private void endReplaced(QuringLoginSession s, String newUserId, LocalDateTime now) {
        if (s.timedOutAt(now)) {
            end(s, QuringLoginSession.TIMEOUT, now);
        } else if (s.liveAt(now)) {
            end(s, s.getUserId().equals(newUserId) ? QuringLoginSession.REPLACED : QuringLoginSession.USER, now);
        }
    }

    // 같은 사람이 같은 브라우저에서 갈아 끼운 것만 로그아웃이 아니다.
    private void end(QuringLoginSession s, String ending, LocalDateTime now) {
        if (purposes != null) {
            purposes.sessionEnded(s.getUserId(), s.getLoginSessionId());
        }
        if (endings != null && !QuringLoginSession.TIMEOUT.equals(ending)) {
            endings.ended(s.getLoginSessionId());
        }
        if (sessions.endIfOpen(s.getLoginSessionId(), ending, now) == 1
                && !QuringLoginSession.REPLACED.equals(ending)) {
            audit.record(s.getUserId(), AuditEntry.Action.LOGOUT, ending, "OK");
        }
    }

    private Optional<String> idOf(String cookie) {
        return signed.verify(COOKIE_PURPOSE, cookie).map(b -> b.path("sid").asText(null))
                .filter(s -> s != null && s.length() == 36);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
