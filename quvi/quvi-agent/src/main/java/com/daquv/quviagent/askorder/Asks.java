package com.daquv.quviagent.askorder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.AwayDays;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.Ids;

import lombok.extern.slf4j.Slf4j;

/**
 * Ask Order 로 묻는 일 하나하나 — 단계를 넘기고, 물을 수 없는 사람을 건너뛰고, 먼저 온 답 하나로 끝낸다.
 *
 * <p>불변식: 끝은 하나다. 답·거둠·넘김은 열려 있는 줄을 잡은 트랜잭션만 하므로 인스턴스가 여럿이어도 답은 하나이고 한 단계는 한 번 선다.
 * 넘어가도 앞사람은 답할 수 있다. 시간이 지난 것은 답이 아니다 — 모두 지나면 답이 없다고 적을 뿐 열어 둔다.
 */
@Slf4j
@Service
public class Asks {

    static final String TEXT_TYPE = "ask";
    private static final String BODY = "body";
    private static final String ANSWER = "answer";
    private static final int DUE_PER_ROUND = 200;
    private static final int ATTEMPTS = 5;
    // 서버 하나를 부르는 시간의 끝보다 넉넉히 길어야 한다 — 짧으면 아직 도는 결정을 끊긴 것으로 끝낸다.
    private static final Duration CUT_OFF = Duration.ofMinutes(10);

    /**
     * @param universeId 묻는 대화의 Universe. 없으면 null
     * @param subject    무엇에 대한 물음인지 가르는 글 — 같은 것이 열려 있으면 새로 묻지 않는다. 없으면 null
     * @param body       받는 사람이 읽을 글
     */
    public record Request(String sessionId, String asker, Long universeId, String orderName, String subject, String body) {
    }

    /** @param already 같은 것을 이미 묻고 있었다 */
    public record Started(Ask ask, boolean already) {
    }

    public enum Outcome {
        /** 이 사람의 것으로 정해졌다. */
        TAKEN,
        /** 이미 끝났다 — 누가 먼저 답했거나 거뒀다. */
        CLOSED,
        /** 이 사람에게 물은 적이 없거나, 스스로 넘겼거나, 이제 답할 수 없다. */
        REFUSED
    }

    /** @param ask 지금의 모습. 그런 Ask 가 없으면 null */
    public record Reply(Outcome outcome, Ask ask) {
    }

    private final AskOrders orders;
    private final QuringAskRepository asks;
    private final QuringAskStepRepository steps;
    private final QuringAskPersonRepository people;
    private final Accounts accounts;
    private final AwayDays away;
    private final Holidays holidays;
    private final Memberships memberships;
    private final LongTexts texts;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    Asks(AskOrders orders, QuringAskRepository asks, QuringAskStepRepository steps, QuringAskPersonRepository people,
         Accounts accounts, AwayDays away, Holidays holidays, Memberships memberships, LongTexts texts, AuditLog audit,
         PlatformTransactionManager transactions) {
        this(orders, asks, steps, people, accounts, away, holidays, memberships, texts, audit, transactions, Clock.systemUTC());
    }

    Asks(AskOrders orders, QuringAskRepository asks, QuringAskStepRepository steps, QuringAskPersonRepository people,
         Accounts accounts, AwayDays away, Holidays holidays, Memberships memberships, LongTexts texts, AuditLog audit,
         PlatformTransactionManager transactions, Clock clock) {
        this.orders = orders;
        this.asks = asks;
        this.steps = steps;
        this.people = people;
        this.accounts = accounts;
        this.away = away;
        this.holidays = holidays;
        this.memberships = memberships;
        this.texts = texts;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 묻기 시작한다 — 첫 단계의 사람이 바로 물을 사람이 된다. 근무 시간만 세는 단계면 근무가 시작될 때다.
     *
     * @throws AskOrders.Rejected 그런 Ask Order 가 없거나, 이 사람이나 대화가 쓸 수 없거나, 물을 사람이 하나도 없다
     */
    public Started start(Request request) {
        AskOrder order = orders.usableBy(request.orderName(), request.asker(), request.universeId());
        long id = Ids.newLong();
        String key = request.subject() == null || request.subject().isBlank() ? String.valueOf(id)
                : hash(order.id() + "\n" + request.subject().strip());
        try {
            return run(moves -> {
                orders.holdRoom(order);
                Optional<QuringAsk> same = asks.findOpen(key);
                if (same.isPresent()) {
                    return new Started(read(same.get()), true);
                }
                orders.requireRoom(order);
                QuringAsk row = asks.saveAndFlush(new QuringAsk(id, order, request, key, now()));
                texts.write(TEXT_TYPE, String.valueOf(id), BODY, request.body());
                List<AskOrder.Step> all = order.definition().steps();
                for (int i = 0; i < all.size(); i++) {
                    steps.save(new QuringAskStep(id, i + 1, all.get(i)));
                    for (String person : all.get(i).people()) {
                        people.save(new QuringAskPerson(id, person, i + 1));
                    }
                }
                if (steps.findByAskId(id).stream().noneMatch(s -> !reachable(row, s).isEmpty())) {
                    throw nobody(order);
                }
                moves.add(row, "started");
                advance(row, moves);
                if (row.getStatus().equals(QuringAsk.NOBODY)) {
                    throw nobody(order);
                }
                return new Started(read(row), false);
            });
        } catch (DataIntegrityViolationException e) {
            // 같은 것을 다른 인스턴스가 먼저 물었다.
            return tx.execute(s -> asks.findOpen(key).map(a -> new Started(read(a), true))).orElseThrow(() -> e);
        }
    }

    private static AskOrders.Rejected nobody(AskOrder order) {
        return new AskOrders.Rejected(false, "Nobody in the Ask Order '" + order.definition().name() + "' can be asked now: "
                + "each has no usable account or no reach to this Universe, is the asker, is away, or was already asked as "
                + "often as it allows in a day.");
    }

    /** 답한다 — 여럿이 함께 답해도 하나만 {@link Outcome#TAKEN} 이다. */
    public Reply answer(long askId, String person, String text) {
        return run(moves -> {
            // 줄을 잡은 뒤에 읽는다 — MySQL·MariaDB 는 먼저 읽은 때의 모습을 계속 보여, 진 쪽이 누가 답했는지 모르게 된다.
            boolean open = asks.hold(askId) == 1;
            QuringAsk ask = asks.findById(askId).orElse(null);
            if (ask == null) {
                return new Reply(Outcome.REFUSED, null);
            }
            if (!mayAnswer(ask, person)) {
                moves.add(ask, person, "refused");
                return new Reply(Outcome.REFUSED, read(ask));
            }
            if (!open) {
                return new Reply(Outcome.CLOSED, read(ask));
            }
            asks.close(askId, QuringAsk.ANSWERED, person, String.valueOf(askId), now());
            texts.write(TEXT_TYPE, String.valueOf(askId), ANSWER, text);
            moves.add(ask, person, "answered");
            return new Reply(Outcome.TAKEN, read(asks.findById(askId).orElseThrow()));
        });
    }

    /** 자기가 정할 일이 아니라고 한다 — 그 단계에서 물은 사람이 모두 그러면 기다리지 않고 넘어간다. */
    public Reply pass(long askId, String person) {
        return run(moves -> {
            if (asks.hold(askId) == 0) {
                return new Reply(asks.findById(askId).isPresent() ? Outcome.CLOSED : Outcome.REFUSED, find(askId));
            }
            if (people.pass(askId, person) == 0) {
                return new Reply(Outcome.REFUSED, find(askId));
            }
            QuringAsk ask = asks.findById(askId).orElseThrow();
            moves.add(ask, person, "passed");
            advanceUnlessWaiting(ask, moves);
            return new Reply(Outcome.TAKEN, read(ask));
        });
    }

    // 줄을 잡은 트랜잭션에서만 부른다.
    private void advanceUnlessWaiting(QuringAsk ask, Moves moves) {
        if (ask.getUnansweredAt() == null && people.findByAskId(ask.getAskId()).stream()
                .noneMatch(p -> p.getStepNo() == ask.getStepNo() && p.waitedFor())) {
            advance(ask, moves);
        }
    }

    /** 이 사람이 지금 답할 수 있는가 — 아무것도 바꾸지 않는다. {@link Outcome#TAKEN} 이면 답할 수 있다. */
    public Reply mayAnswer(long askId, String person) {
        return tx.execute(s -> {
            QuringAsk ask = asks.findById(askId).orElse(null);
            if (ask == null || !mayAnswer(ask, person)) {
                return new Reply(Outcome.REFUSED, ask == null ? null : read(ask));
            }
            return new Reply(ask.getStatus().equals(QuringAsk.OPEN) ? Outcome.TAKEN : Outcome.CLOSED, read(ask));
        });
    }

    /**
     * 이 사람이 누른 결정을 서버에 보낼 자리를 잡는다 — {@link Outcome#TAKEN} 이면 {@link #decided}·{@link #reopen}·{@link #unsure}
     * 가운데 하나로 끝내야 한다. 그러지 못하고 끊기면 {@link #endCutOff} 가 모르는 것으로 끝낸다.
     */
    public Reply decide(long askId, String person) {
        return run(moves -> {
            boolean open = asks.hold(askId) == 1;
            QuringAsk ask = asks.findById(askId).orElse(null);
            if (ask == null) {
                return new Reply(Outcome.REFUSED, null);
            }
            if (!mayAnswer(ask, person)) {
                moves.add(ask, person, "refused");
                return new Reply(Outcome.REFUSED, read(ask));
            }
            if (!open) {
                return new Reply(Outcome.CLOSED, read(ask));
            }
            asks.decide(askId, person, now());
            moves.add(ask, person, "deciding");
            return new Reply(Outcome.TAKEN, read(asks.findById(askId).orElseThrow()));
        });
    }

    /** 서버가 그 결정을 받았다. @return 끝난 모습. 그 사이 끊긴 것으로 끝났으면 null */
    public Ask decided(long askId, String person, String text) {
        return endDeciding(askId, person, QuringAsk.ANSWERED, text, "answered");
    }

    /** 보냈지만 어떻게 되었는지 모른다 — 다시 보내지 않고 끝낸다. @return 끝난 모습. 이미 끝났으면 null */
    public Ask unsure(long askId, String person) {
        return endDeciding(askId, person, QuringAsk.UNSURE, null, "unsure");
    }

    private Ask endDeciding(long askId, String person, String status, String text, String kind) {
        return run(moves -> {
            if (asks.closeDeciding(askId, status, person, String.valueOf(askId), now()) == 0) {
                return null;
            }
            if (text != null) {
                texts.write(TEXT_TYPE, String.valueOf(askId), ANSWER, text);
            }
            QuringAsk ask = asks.findById(askId).orElseThrow();
            moves.add(ask, person, kind);
            return read(ask);
        });
    }

    /** 아무것도 정해지지 않았다 — 다시 답을 받는다. */
    public void reopen(long askId, String person) {
        run(moves -> {
            if (asks.reopen(askId, person) == 1) {
                moves.add(asks.findById(askId).orElseThrow(), person, "reopened");
            }
            return null;
        });
    }

    /** 서버가 이 사람은 정할 수 없다고 했다 — 카드는 두고, 그 단계에 기다릴 사람이 남지 않으면 바로 넘어간다. */
    public void turnedAway(long askId, String person) {
        run(moves -> {
            if (asks.hold(askId) == 1 && people.turnAway(askId, person, now()) == 1) {
                QuringAsk ask = asks.findById(askId).orElseThrow();
                moves.add(ask, person, "turnedAway");
                advanceUnlessWaiting(ask, moves);
            }
            return null;
        });
    }

    /** 보내다 끊겨 끝을 적지 못한 결정을 모르는 것으로 끝낸다. @return 이 호출이 끝낸 수 */
    int endCutOff() {
        List<QuringAsk> cut = tx.execute(s -> asks.cutOff(now().minus(CUT_OFF), PageRequest.of(0, DUE_PER_ROUND)));
        return (int) cut.stream().filter(a -> unsure(a.getAskId(), a.getDecidingBy()) != null).count();
    }

    /** 물은 쪽이 거둔다. @return 이 호출이 거뒀으면 true */
    public boolean withdraw(long askId, String sessionId, String asker) {
        return run(moves -> {
            QuringAsk ask = asks.findById(askId).orElse(null);
            if (ask == null || !ask.getSessionId().equals(sessionId) || !ask.getAskerId().equals(asker)
                    || asks.close(askId, QuringAsk.WITHDRAWN, null, String.valueOf(askId), now()) == 0) {
                return false;
            }
            moves.add(ask, "withdrawn");
            return true;
        });
    }

    /** 없으면 null. */
    public Ask find(long askId) {
        return tx.execute(s -> asks.findById(askId).map(this::read).orElse(null));
    }

    /** 그 대화가 물어 열려 있는 것, 먼저 물은 것부터. */
    public List<Ask> openIn(String sessionId, String asker) {
        return tx.execute(s -> asks.openIn(sessionId, asker).stream().map(id -> asks.findById(id).orElse(null))
                .filter(Objects::nonNull).map(this::read).toList());
    }

    public List<Ask.Uncarded> uncarded(int limit) {
        return tx.execute(s -> cards(people.withoutCard(PageRequest.of(0, limit)),
                (ask, p) -> new Ask.Uncarded(ask, p.getUserId())));
    }

    /** 카드가 섰다고 적는다. @return 이 호출이 적었으면 true — 아니면 다른 인스턴스가 먼저 세웠다 */
    public boolean carded(long askId, String person, String sessionId, LocalDateTime at) {
        return run(moves -> people.stand(askId, person, sessionId, at)) == 1;
    }

    /** 그 사람의 답을 기다리는 카드, 먼저 선 것부터. */
    public List<Ask.Card> standing(String person) {
        return tx.execute(s -> cards(people.standing(person), Asks::card));
    }

    /** 그 사람이 답한 카드, 나중에 답한 것부터. */
    public List<Ask.Card> answeredBy(String person, int limit) {
        return tx.execute(s -> cards(people.answered(person, PageRequest.of(0, limit)), Asks::card));
    }

    private static Ask.Card card(Ask ask, QuringAskPerson p) {
        return new Ask.Card(ask, p.getUserId(), p.getCardSessionId(), p.getCardAt());
    }

    private <T> List<T> cards(List<QuringAskPerson> found, BiFunction<Ask, QuringAskPerson, T> made) {
        return found.stream().map(p -> made.apply(read(asks.findById(p.getAskId()).orElseThrow()), p)).toList();
    }

    /** 시간이 지난 것을 다음 단계로 넘긴다. @return 이 호출이 넘긴 수 */
    int moveDue() {
        int moved = 0;
        for (Long id : tx.execute(s -> asks.due(now(), PageRequest.of(0, DUE_PER_ROUND)))) {
            try {
                moved += run(moves -> move(id, moves));
            } catch (RuntimeException e) {
                log.warn("[ask] {} 를 다음 사람에게 넘기지 못했다 — 다음에 다시: {}", id, e.toString());
            }
        }
        return moved;
    }

    private int move(Long id, Moves moves) {
        // 이 버전이 모르는 방법으로 세는 단계가 있으면 아는 버전에 맡긴다.
        if (asks.hold(id) == 0 || steps.findByAskId(id).stream().anyMatch(s -> s.getCounts() == WaitCounts.UNREAD)
                || asks.claimDue(id, now()) == 0) {
            return 0;
        }
        advance(asks.findById(id).orElseThrow(), moves);
        return 1;
    }

    // 줄을 잡은 트랜잭션에서만 부른다. 물을 사람이 있는 첫 단계를 세우고, 없으면 답이 없는 것으로 적는다.
    private void advance(QuringAsk ask, Moves moves) {
        LocalDateTime now = now();
        List<QuringAskStep> all = steps.findByAskId(ask.getAskId());
        Set<LocalDate> off = holidays.days();
        for (int i = ask.getStepNo(); i < all.size(); i++) {
            QuringAskStep step = all.get(i);
            LocalDateTime begins = WorkClock.earliest(step.getCounts(), ask.workHours(), off, now);
            if (begins.isAfter(now)) {
                ask.stands(i, begins);
                asks.saveAndFlush(ask);
                return;
            }
            List<String> asked = stand(ask, step, now, moves);
            if (!asked.isEmpty()) {
                ask.stands(step.getStepNo(),
                        WorkClock.after(step.getCounts(), ask.workHours(), off, now, step.getWaitMinutes()));
                asks.saveAndFlush(ask);
                return;
            }
        }
        ask.stands(all.size(), null);
        if (people.findByAskId(ask.getAskId()).stream().anyMatch(p -> p.getAskedAt() != null)) {
            ask.unanswered(now);
            moves.add(ask, "unanswered");
        } else {
            ask.nobody(now);
            moves.add(ask, "nobody");
        }
        asks.saveAndFlush(ask);
    }

    private List<String> stand(QuringAsk ask, QuringAskStep step, LocalDateTime now, Moves moves) {
        List<String> asked = new ArrayList<>();
        for (QuringAskPerson p : candidates(ask, step)) {
            String why = whyNotNow(ask, p.getUserId(), now);
            if (why == null) {
                p.asked(step.getStepNo(), now);
                asked.add(p.getUserId());
                moves.add(ask, p.getUserId(), "asked");
            } else {
                p.skipped();
                moves.add(ask, p.getUserId(), "skipped:" + why);
            }
            people.save(p);
        }
        return asked;
    }

    private List<String> reachable(QuringAsk ask, QuringAskStep step) {
        return candidates(ask, step).stream().map(QuringAskPerson::getUserId).filter(p -> whyNot(ask, p) == null).toList();
    }

    // 이 단계에서 물을 수 있는지 가릴 사람 — 앞 단계에서 이미 물은 사람은 다시 들지 않고, 건너뛴 사람은 다시 든다.
    private List<QuringAskPerson> candidates(QuringAsk ask, QuringAskStep step) {
        Map<String, QuringAskPerson> known = new LinkedHashMap<>();
        people.findByAskId(ask.getAskId()).forEach(p -> known.put(p.getUserId(), p));
        if (step.getGroupId() == null) {
            return known.values().stream().filter(p -> p.getStepNo() == step.getStepNo() && p.unasked()).toList();
        }
        Collection<String> usable = accounts.usableNames().keySet();
        return memberships.membersOf(step.getGroupId(), usable).stream().filter(usable::contains)
                .map(p -> known.getOrDefault(p, new QuringAskPerson(ask.getAskId(), p, step.getStepNo())))
                .filter(QuringAskPerson::unasked).toList();
    }

    private String whyNot(QuringAsk ask, String person) {
        if (person.equals(ask.getAskerId())) {
            return "asker";
        }
        Account account = accounts.usable(person).orElse(null);
        if (account == null) {
            return "account";
        }
        return ask.getUniverseId() == null || account.reaches(ask.getUniverseId()) ? null : "universe";
    }

    // 지금 새로 묻지 않을 까닭 — 이미 물은 사람의 답은 이것으로 막지 않는다.
    private String whyNotNow(QuringAsk ask, String person, LocalDateTime now) {
        String why = whyNot(ask, person);
        if (why != null) {
            return why;
        }
        if (away.covers(person, clock.instant())) {
            return "away";
        }
        Integer limit = orders.dayLimit(ask.getOrderId());
        return limit != null && people.askedSince(ask.getOrderId(), person, now.minusDays(1)) >= limit ? "limit" : null;
    }

    private boolean mayAnswer(QuringAsk ask, String person) {
        return people.findByAskId(ask.getAskId()).stream()
                .anyMatch(p -> p.getUserId().equals(person) && p.getStatus().equals(QuringAskPerson.ASKED))
                && whyNot(ask, person) == null && orders.stillNames(ask.getOrderId(), person);
    }

    private Ask read(QuringAsk a) {
        Map<String, String> text = texts.readFields(TEXT_TYPE, String.valueOf(a.getAskId()));
        return new Ask(a.getAskId(), a.getOrderId(), a.getSessionId(), a.getAskerId(), Ask.State.of(a), a.getStepNo(),
                people.findByAskId(a.getAskId()).stream().filter(p -> p.getAskedAt() != null)
                        .map(p -> new Ask.Asked(p.getUserId(), p.getStepNo(), p.getAskedAt(),
                                p.getStatus().equals(QuringAskPerson.PASSED), p.getCardSessionId())).toList(),
                text.get(BODY), text.get(ANSWER), a.getAnsweredBy(), a.getCreatedAt(), a.getNextAt(), a.getUniverseId(),
                a.getClosedAt());
    }

    /** 이 트랜잭션에서 일어난 일 — 끝난 뒤에만 감사에 적는다. */
    private static final class Moves {
        private final List<AuditEntry> entries = new ArrayList<>();
        private final Clock clock;

        Moves(Clock clock) {
            this.clock = clock;
        }

        void add(QuringAsk ask, String kind) {
            add(ask, ask.getAskerId(), kind);
        }

        void add(QuringAsk ask, String person, String kind) {
            entries.add(new AuditEntry(clock.instant(), ask.getSessionId(), null, person, AuditEntry.Action.ASK_MOVED,
                    "ask:" + ask.getAskId() + ":order:" + ask.getOrderId(), null, kind, null, null));
        }
    }

    private <T> T run(Function<Moves, T> work) {
        for (int attempt = 1; ; attempt++) {
            Moves moves = new Moves(clock);
            T out;
            try {
                out = tx.execute(s -> work.apply(moves));
            } catch (PessimisticLockingFailureException e) {
                // 같은 Ask 를 여럿이 한 순간에 옮기면 DBMS 가 하나를 교착에서 물린다 — 물린 쪽은 아무것도 남기지 않았으니 처음부터 다시 한다.
                if (attempt == ATTEMPTS) {
                    throw e;
                }
                continue;
            }
            moves.entries.forEach(audit::record);
            return out;
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
