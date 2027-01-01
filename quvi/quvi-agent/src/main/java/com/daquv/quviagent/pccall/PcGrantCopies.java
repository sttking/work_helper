package com.daquv.quviagent.pccall;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.allowance.AllowanceSource;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.SessionDepartures;
import com.daquv.quviagent.words.Words;

/**
 * 사람이 PC 에서 연 자리와 허용한 것들의 서버 사본 — 앱이 알릴 때 생기고, 여기서는 읽고 끝낼 뿐이다(BND-A3). 여기서 끝난 자리에서 온 것은 앱이 아직 몰라도 받지
 * 않고, 앱은 살아 있는 대화를 물을 때 끝난 id 를 함께 듣는다. 어느 자리인지는 앱만 안다(PCF-C6).
 *
 * <p>무엇이 서는지는 배포의 PC 파일 설정이 정한다(PCF-C5, PCU-C1). 그 설정을 {@link #limit} 로 바꿔야 서지 못하게 된 것이 함께 끝난다(BND-I4).
 */
@Component
public class PcGrantCopies implements AllowanceSource, AccountDeletions, SessionDepartures {

    static final String KIND = "pc-place";
    private static final String STANDING = "standing";
    // 앱이 한 번에 듣는 끝난 id 의 수 — 새것부터.
    private static final int TOLD = 200;

    private final QuringPcGrantRepository rows;
    private final PcFileSettings settings;
    private final AuditLog audit;
    private final Clock clock = Clock.systemUTC();

    PcGrantCopies(QuringPcGrantRepository rows, PcFileSettings settings, AuditLog audit) {
        this.rows = rows;
        this.settings = settings;
        this.audit = audit;
    }

    /** 앱이 알린 것을 적는다 — {@code conversation} 은 이 사람의 대화로 확인된 것이고, 아니면 null 이다. */
    @Transactional
    public void heard(String userId, PcCallApi.GrantChanged g, String conversation, String device) {
        QuringPcGrant kept = rows.findById(new QuringPcGrant.Key(userId, g.id())).orElse(null);
        boolean standing = STANDING.equals(g.scope());
        if (kept == null) {
            // 끝난 것을 먼저 들었으면 둘 것이 없고, 이 사람의 대화가 아닌 곳의 것은 믿지 않는다.
            if ("grant".equals(g.act()) && (standing || conversation != null)) {
                QuringPcGrant made = rows.save(new QuringPcGrant(userId, g.id(), standing ? null : conversation, g.changes(), device, now()));
                // 창이 열린 사이 배포가 닫았다 — 끝난 것으로 두어야 앱이 듣는다.
                over(made, settings.get()).ifPresent(why -> end(userId, made, why));
            }
            return;
        }
        if ("grant".equals(g.act())) {
            kept.widen(g.changes());
        } else {
            kept.end(QuringPcGrant.BY_THE_APP, now());
        }
        rows.save(kept);
    }

    /** 배포의 설정을 바꾼다(PCF-C5) — 바뀐 설정으로 서지 못하는 것은 그 자리에서 끝난다. */
    @Transactional
    public PcFileSettings.Policy limit(String actor, PcFileSettings.Patch patch) {
        // 이미 서지 못하는 것은 설정을 풀기 전에 끝낸다.
        endOver(actor, Allowances.PERIOD, settings.get());
        PcFileSettings.Policy now = settings.change(actor, patch);
        endOver(actor, actor, now);
        return now;
    }

    /** 이 가운데 이 사람의 것이고 서버에서 끝난 것. */
    @Transactional(readOnly = true)
    public Set<String> endedHereAmong(String userId, Collection<String> ids) {
        return ids.isEmpty() ? Set.of() : new HashSet<>(rows.endedAmong(userId, QuringPcGrant.BY_THE_APP, ids));
    }

    /** 앱이 끝내야 할 것 — 새것부터. */
    @Transactional(readOnly = true)
    public List<String> endedHere(String userId) {
        return rows.endedOf(userId, QuringPcGrant.BY_THE_APP, PageRequest.of(0, TOLD));
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Allowance> of(String person, boolean own) {
        PcFileSettings.Policy policy = settings.get();
        return rows.standingOf(person).stream().filter(g -> over(g, policy).isEmpty())
                .map(PcGrantCopies::told).toList();
    }

    private static Allowance told(QuringPcGrant g) {
        Optional<PcThing> thing = PcThing.ofGrant(g.getGrantId());
        String where = thing.map(t -> Words.say("card.pcThing." + t.getId())).orElseGet(() -> Words.say("card.pcThing.place"));
        String does = thing.map(t -> Words.say("card.pcThing." + t.getId() + ".does"))
                .orElseGet(() -> Words.say(g.isChanges() ? "card.pcThing.place.change" : "card.pcThing.place.read"));
        return new Allowance(g.getGrantId(), where, g.getDevice(), Words.say(g.getSessionId() == null ? "card.pcThing.everywhere"
                : "card.pcThing.once", "does", does), g.getGivenAt().toInstant(ZoneOffset.UTC));
    }

    @Override
    @Transactional
    public boolean withdraw(String actor, String person, String id) {
        return rows.findById(new QuringPcGrant.Key(person, id)).filter(g -> g.getEndedAt() == null).map(g -> {
            end(actor, g, QuringPcGrant.WITHDRAWN);
            return true;
        }).orElse(false);
    }

    /** 이 대화가 쓸 수 있는 그 종류의 허용을 어느 PC 의 것이든 끝낸다 — 각 앱은 끝난 id 를 듣고 자기 것을 끝낸다. @return 끝낸 수 */
    @Transactional
    public int withdrawIn(String person, String conversation, PcThing thing) {
        List<QuringPcGrant> usable = usableIn(person, conversation, thing);
        usable.forEach(g -> end(person, g, QuringPcGrant.WITHDRAWN));
        return usable.size();
    }

    /** 이 대화가 쓸 수 있는 그 종류의 허용이 있는 PC 들. */
    @Transactional(readOnly = true)
    public List<String> devicesIn(String person, String conversation, PcThing thing) {
        return usableIn(person, conversation, thing).stream().map(QuringPcGrant::getDevice).filter(Objects::nonNull).distinct().toList();
    }

    private List<QuringPcGrant> usableIn(String person, String conversation, PcThing thing) {
        PcFileSettings.Policy policy = settings.get();
        return rows.standingOf(person).stream().filter(g -> PcThing.ofGrant(g.getGrantId()).filter(thing::equals).isPresent())
                .filter(g -> g.getSessionId() == null || g.getSessionId().equals(conversation))
                .filter(g -> over(g, policy).isEmpty()).toList();
    }

    @Override
    @Transactional
    public void left(String sessionId, String person, String actor) {
        rows.findByUserIdAndSessionIdAndEndedAtIsNull(person, sessionId).forEach(g -> end(actor, g, QuringPcGrant.LEFT));
    }

    @Override
    public void accountDeleted(String userId) {
        rows.deleteByUserId(userId);
    }

    /** @param lapser 기간이 지나 끝난 것의 Actor */
    private void endOver(String actor, String lapser, PcFileSettings.Policy policy) {
        rows.findByEndedAtIsNull().forEach(g -> over(g, policy)
                .ifPresent(why -> end(QuringPcGrant.LAPSED.equals(why) ? lapser : actor, g, why)));
    }

    private void end(String actor, QuringPcGrant g, String reason) {
        g.end(reason, now());
        rows.save(g);
        audit.record(new AuditEntry(Instant.now(clock), g.getSessionId(), null, actor, AuditEntry.Action.ALLOWANCE_CHANGED,
                "allowance:" + KIND + ":" + g.getGrantId(), null, reason, null, null));
    }

    /** 이 설정으로 서지 못하는 까닭 — 서 있으면 비어 있다. */
    private Optional<String> over(QuringPcGrant g, PcFileSettings.Policy policy) {
        // 바꾸기까지 연 자리는 읽기만 하는 배포에서 통째로 끝난다 — 앱은 끝난 id 만 들어, 서버에서 읽기로 좁혀도 PC 의 것은 그대로 남는다.
        boolean closed = PcThing.ofGrant(g.getGrantId()).map(t -> !policy.open(t))
                .orElse(!policy.on() || g.isChanges() && policy.readingOnly());
        if (closed) {
            return Optional.of(QuringPcGrant.CLOSED);
        }
        PcFileSettings.Grant rule = policy.grant();
        if (g.getSessionId() != null) {
            return Optional.empty();
        }
        if (!rule.standingAllowed()) {
            return Optional.of(QuringPcGrant.NONE_KEPT);
        }
        return rule.standingDays() == null || g.getGivenAt().plusDays(rule.standingDays()).isAfter(now())
                ? Optional.empty() : Optional.of(QuringPcGrant.LAPSED);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
