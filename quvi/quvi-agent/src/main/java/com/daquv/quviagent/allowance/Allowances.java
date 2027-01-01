package com.daquv.quviagent.allowance;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.AllowanceSettings;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionDepartures;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * 원격 서버의 명령에 대한 "다시 묻지 않기" — 서버의 사본이다. 만드는 것은 사람이 자기 PC 의 승인 창에서 고를 때뿐이고, 돌게 하려면 그 PC 의 앱이 가진
 * 것과 이 사본이 모두 서 있어야 한다(RD-I2a, BND-A3). 그래서 여기서 끝내면 다음 실행부터 다시 묻는다.
 *
 * <p>불변식: 끝난 것은 다시 서지 않는다 — 기간이 지난 것은 기간을 늘리기 전에 끝낸다. 만든 것과 끝낸 것은 Audit Log 에 한 줄씩이다.
 */
@Component
public class Allowances implements AllowanceSource, AccountDeletions, SessionDepartures {

    /** 기간이 지나 끝난 것의 Actor. */
    public static final String PERIOD = "allowance-period";
    private static final String WITHDRAWN = "withdrawn";
    private static final String LAPSED = "lapsed";
    private static final String NONE_KEPT = "none-kept";
    private static final String CLOSED = "closed";
    private static final String LEFT = "left";
    // PC call 의 인자가 있는 자리 — 명령의 글은 거기에만 있다.
    private static final String CALL_TEXT = "pc_call";
    private static final String CALL_ARGUMENTS = "arguments";

    private final QuringAllowanceRepository rows;
    private final AllowanceSettings settings;
    private final LongTexts texts;
    private final AuditLog audit;
    private final Clock clock;

    @Autowired
    Allowances(QuringAllowanceRepository rows, AllowanceSettings settings, LongTexts texts, AuditLog audit) {
        this(rows, settings, texts, audit, Clock.systemUTC());
    }

    Allowances(QuringAllowanceRepository rows, AllowanceSettings settings, LongTexts texts, AuditLog audit, Clock clock) {
        this.rows = rows;
        this.settings = settings;
        this.texts = texts;
        this.audit = audit;
        this.clock = clock;
    }

    /** 지금 다시 묻지 않기를 고를 수 있는가. */
    public boolean offered() {
        return settings.get().kept();
    }

    /** 이것이 서 있는 PC 들의 이름 — 한 PC 의 것은 다른 PC 의 것을 대신하지 않는다(RD-I6). */
    @Transactional(readOnly = true)
    public Set<String> standsOn(Scope scope) {
        AllowanceSettings.Rule rule = settings.get();
        return !rule.kept() ? Set.of() : rows.findByScopeHashAndEndedAtIsNull(scope.hash()).stream().filter(a -> !lapsed(a, rule))
                .map(QuringAllowance::getDevice).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /** 사람이 이 PC 의 승인 창에서 골랐다 — 배포가 두지 않으면 아무것도 남지 않는다. */
    @Transactional
    public void give(Scope scope, String device, String callId) {
        if (!offered()) {
            return;
        }
        // 같은 PC 에서 같은 것을 다시 고르면 기간이 새로 시작한다.
        rows.findByScopeHashAndEndedAtIsNull(scope.hash()).stream().filter(a -> device.equals(a.getDevice())).forEach(a -> {
            a.end(LAPSED, now());
            rows.save(a);
        });
        QuringAllowance a = rows.save(new QuringAllowance(UUID.randomUUID().toString(), scope, device, callId, now()));
        line(scope.userId(), a, "give");
    }

    /** 배포의 한도를 바꾼다(BND-C4) — 바뀐 한도로 서지 못하는 것은 그 자리에서 끝난다. */
    @Transactional
    public AllowanceSettings.Rule limit(String actor, AllowanceSettings.Patch patch) {
        endLapsed(PERIOD);
        AllowanceSettings.Rule rule = settings.change(actor, patch);
        if (rule.kept()) {
            endLapsed(actor);
        } else {
            rows.findByEndedAtIsNull().forEach(a -> end(actor, a, NONE_KEPT));
        }
        return rule;
    }

    /** 조직의 한도가 이 서버를 모두에게 닫았다 — 한도를 바꾸는 트랜잭션 안에서 부른다. */
    @Transactional
    public void closed(String actor, String server, String host) {
        rows.findByServerNameAndHostAndEndedAtIsNull(server, host).forEach(a -> end(actor, a, CLOSED));
    }

    /**
     * 조직의 한도가 이 사람에게 닫았다 — 한도를 바꾸는 트랜잭션 안에서 부른다.
     *
     * @param host null 이면 그 종류의 서버 모두
     */
    @Transactional
    public void closedFor(String actor, String person, String server, String host) {
        rows.findByUserIdAndServerNameAndEndedAtIsNull(person, server).stream()
                .filter(a -> host == null || host.equals(a.getHost())).forEach(a -> end(actor, a, CLOSED));
    }

    @Override
    public String kind() {
        return "command";
    }

    @Override
    @Transactional(readOnly = true)
    public List<Allowance> of(String person, boolean own) {
        AllowanceSettings.Rule rule = settings.get();
        if (!rule.kept()) {
            return List.of();
        }
        List<QuringAllowance> standing = rows.standingOf(person).stream()
                .filter(a -> !lapsed(a, rule)).toList();
        Map<String, String> arguments = own
                ? texts.readMany(CALL_TEXT, standing.stream().map(QuringAllowance::getCallId).toList(), CALL_ARGUMENTS) : Map.of();
        return standing.stream().map(a -> new Allowance(a.getAllowanceId(), a.getHost(), a.getDevice(),
                command(arguments.get(a.getCallId())), a.getGivenAt().toInstant(ZoneOffset.UTC))).toList();
    }

    @Override
    @Transactional
    public boolean withdraw(String actor, String person, String id) {
        return rows.findById(id).filter(a -> a.getUserId().equals(person) && a.getEndedAt() == null).map(a -> {
            end(actor, a, WITHDRAWN);
            return true;
        }).orElse(false);
    }

    @Override
    @Transactional
    public void left(String sessionId, String person, String actor) {
        rows.findByUserIdAndSessionIdAndEndedAtIsNull(person, sessionId).forEach(a -> end(actor, a, LEFT));
    }

    @Override
    public void accountDeleted(String userId) {
        rows.deleteByUserId(userId);
    }

    private void endLapsed(String actor) {
        AllowanceSettings.Rule rule = settings.get();
        rows.findByEndedAtIsNull().stream().filter(a -> lapsed(a, rule)).forEach(a -> end(actor, a, LAPSED));
    }

    private void end(String actor, QuringAllowance a, String reason) {
        a.end(reason, now());
        rows.save(a);
        line(actor, a, reason);
    }

    private boolean lapsed(QuringAllowance a, AllowanceSettings.Rule rule) {
        return rule.days() != null && !a.getGivenAt().plusDays(rule.days()).isAfter(now());
    }

    // 무엇을 돌게 했는지의 글은 싣지 않는다 — 어느 서버의 것인지와 대화뿐이다.
    private void line(String actor, QuringAllowance a, String code) {
        audit.record(new AuditEntry(Instant.now(clock), a.getSessionId(), null, actor, AuditEntry.Action.ALLOWANCE_CHANGED,
                "allowance:" + kind() + ":" + a.getHost(), null, code, null, null, null, null, a.getCallId()));
    }

    private static String command(String arguments) {
        if (arguments == null) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(arguments).path("command").asText(null);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
