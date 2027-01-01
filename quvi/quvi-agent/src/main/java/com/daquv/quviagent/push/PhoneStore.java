package com.daquv.quviagent.push;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.SignInEndings;

/**
 * 알림을 받을 휴대폰과, 그 휴대폰에 알릴 일과, 휴대폰이 받았다는 답.
 *
 * <p>invariant: 휴대폰은 그것을 등록한 로그인에 매인다 — 로그아웃·밀려남·비밀번호 변경은 줄을 지우고, quvi 쪽에서 바뀐 비밀번호는
 * 그 줄을 없는 것으로 만든다. 쉬다 끝난 로그인은 지우지 않는다:
 * 주머니 속 휴대폰의 로그인은 늘 그렇게 끝나고, 알림에는 대화의 말이 없다. 사람이 앱을 {@link #KEPT} 동안 열지 않으면 울리지 않는다.
 *
 * <p>계약: 같은 일의 {@link #claim} 은 모든 인스턴스를 통틀어 한 번만 참이다. 알릴 일은 그때 이미 적혀 있다 — 적은 인스턴스가 곧바로 죽어도
 * 휴대폰의 연결을 쥔 쪽이 보낸다.
 */
public final class PhoneStore implements SignInEndings {

    static final String ON = "on";
    static final String OFF = "off";
    static final Duration KEPT = Duration.ofDays(30);
    /** 떨어져 있던 휴대폰이 뒤늦게라도 받는 가장 긴 틈. 그동안 사람이 본 것은 보내기 전에 거른다. */
    static final Duration NEWS_FOR = Duration.ofDays(1);
    static final Duration TEST_FOR = Duration.ofMinutes(2);
    private static final int NAME_MAX = 100;
    private static final int CHUNK = 500;
    private static final String SILENT = "none";
    public static final int KEY_MIN = 32;
    public static final int KEY_MAX = 200;

    /**
     * 휴대폰 하나.
     *
     * @param linkedAt 연결이 살아 있던 마지막 때. 연결한 적이 없으면 null
     */
    public record Phone(String id, String person, String name, boolean canShow, Instant since, Instant linkedAt) {
        @Override
        public String toString() {
            return "Phone[" + id.substring(0, 8) + "]";
        }
    }

    /** 알릴 일 하나. {@code at} 은 그 일이 생긴 때다. */
    public record Notice(String id, String person, Phones.Kind kind, String path, Instant at) {
    }

    private final QuringPushDeviceRepository devices;
    private final QuringPushNoticeRepository notices;
    private final QuringPushReceiptRepository receipts;
    private final TransactionTemplate tx;
    private final Clock clock;

    PhoneStore(QuringPushDeviceRepository devices, QuringPushNoticeRepository notices, QuringPushReceiptRepository receipts,
               PlatformTransactionManager transactionManager, Clock clock) {
        this.devices = devices;
        this.notices = notices;
        this.receipts = receipts;
        this.tx = new TransactionTemplate(transactionManager);
        // INSERT 가 겹치면 PostgreSQL 은 부르는 쪽의 트랜잭션까지 무른다.
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    // ===== 휴대폰 =====

    /** 그 사람의 비밀번호가 마지막으로 바뀐 때, 바꾼 적이 없으면 null. {@link #register} 에 그대로 넘긴다. */
    public LocalDateTime passwordChangedAt(String person) {
        return tx.execute(status -> devices.passwordChangedAt(person).orElse(null));
    }

    /**
     * 같은 {@code key} 를 다시 적으면 그 줄이 이 사람과 이 로그인의 것이 된다.
     *
     * @param passwordChangedAt 로그인이 살아 있음을 확인하기 <b>전에</b> 읽은 {@link #passwordChangedAt} — 뒤에 읽으면 그 사이에 바뀐
     *                          비밀번호가 옛 로그인의 등록을 살려 둔다
     */
    public void register(String person, String loginSessionId, String platform, String key, String name, boolean canShow,
                         LocalDateTime passwordChangedAt) {
        try {
            write(person, loginSessionId, platform, key, name, canShow, passwordChangedAt);
        } catch (DataIntegrityViolationException raced) {
            write(person, loginSessionId, platform, key, name, canShow, passwordChangedAt);
        }
    }

    private void write(String person, String loginSessionId, String platform, String key, String name, boolean canShow,
                         LocalDateTime passwordChangedAt) {
        String id = sha256(key);
        LocalDateTime now = now();
        String shown = name == null || name.isBlank() ? null : name.strip();
        String fits = shown == null || shown.length() <= NAME_MAX ? shown : shown.substring(0, NAME_MAX);
        tx.executeWithoutResult(status -> {
            Optional<QuringPushDevice> had = devices.findById(id).filter(d -> d.getUserId().equals(person));
            devices.save(new QuringPushDevice(id, person, loginSessionId, platform, fits, canShow ? ON : OFF,
                    had.map(QuringPushDevice::getCreatedAt).orElse(now), now,
                    had.map(QuringPushDevice::getLinkedAt).orElse(null), passwordChangedAt));
        });
    }

    /** 이 열쇠를 지닌 앱이 아직 매인 휴대폰. */
    public Optional<Phone> byKey(String key) {
        if (key == null || key.length() < KEY_MIN || key.length() > KEY_MAX) {
            return Optional.empty();
        }
        String id = sha256(key);
        return tx.execute(status -> devices.stillOf(List.of(id), now().minus(KEPT)).stream().map(PhoneStore::phone).findFirst());
    }

    public List<Phone> of(String person) {
        return tx.execute(status -> devices.reachable(person, now().minus(KEPT)).stream()
                // 대소문자를 가리지 않는 collation 에서 찾힌 다른 표기의 id 는 남의 것이다.
                .filter(d -> d.getUserId().equals(person)).map(PhoneStore::phone).toList());
    }

    /** 이 가운데 아직 매인 휴대폰의 id → 지금 그 휴대폰의 사람. */
    Map<String, String> stillOf(Collection<String> phoneIds) {
        Map<String, String> still = new HashMap<>();
        for (List<String> some : chunks(phoneIds)) {
            tx.execute(status -> devices.stillOf(some, now().minus(KEPT))).forEach(d -> still.put(d.getDeviceId(), d.getUserId()));
        }
        return still;
    }

    /** 알림을 보일 수 있는 휴대폰이 있는 사람들. */
    public List<String> people() {
        return tx.execute(status -> devices.people(now().minus(KEPT)));
    }

    void linked(String phoneId) {
        tx.executeWithoutResult(status -> devices.linked(phoneId, now()));
    }

    private static Phone phone(QuringPushDevice d) {
        return new Phone(d.getDeviceId(), d.getUserId(), d.getDeviceNm(), ON.equals(d.getNoticeStatus()),
                d.getCreatedAt().toInstant(ZoneOffset.UTC), d.getLinkedAt() == null ? null : d.getLinkedAt().toInstant(ZoneOffset.UTC));
    }

    // ===== 알릴 일 =====

    /**
     * 알릴 일을 맡으며 적는다.
     *
     * @param news 알릴 일 하나를 가르는 글 — 같은 일이면 어느 인스턴스에서도 같다
     * @param at   그 일이 생긴 때(epoch ms)
     * @param kind null 이면 맡기만 하고 울리지 않는다 — 나중에도 울리지 않는다
     * @return 이 호출이 맡았는가
     */
    public boolean claim(String person, String sessionId, String news, long at, Phones.Kind kind, String path) {
        return add(sha256(person + "\n" + sessionId + "\n" + news), person, kind, path, at);
    }

    /** 다른 것과 겹치지 않는 일 하나를 적는다. */
    Notice tell(String person, Phones.Kind kind, String path) {
        String id = sha256(UUID.randomUUID().toString());
        long at = clock.millis();
        add(id, person, kind, path, at);
        return new Notice(id, person, kind, path, Instant.ofEpochMilli(at));
    }

    private boolean add(String id, String person, Phones.Kind kind, String path, long at) {
        long until = clock.millis() + (kind == Phones.Kind.TEST ? TEST_FOR : NEWS_FOR).toMillis();
        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                if (notices.existsById(id)) {
                    return false;
                }
                notices.save(new QuringPushNotice(id, person, kind == null ? SILENT : kind.wire(), path, at, until));
                return true;
            }));
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    /** 이 사람들에게 아직 보낼 수 있는 일, 오래된 것부터. */
    Map<String, List<Notice>> pending(Collection<String> people) {
        Map<String, List<Notice>> found = new HashMap<>();
        for (List<String> some : chunks(people)) {
            for (QuringPushNotice n : tx.execute(status -> notices.pending(some, clock.millis()))) {
                Phones.Kind.of(n.getNoticeKind()).ifPresent(kind -> found.computeIfAbsent(n.getUserId(), k -> new ArrayList<>())
                        .add(new Notice(n.getNoticeId(), n.getUserId(), kind, n.getOpenPath(), Instant.ofEpochMilli(n.getNoticedAt()))));
            }
        }
        return found;
    }

    // ===== 받았다는 답 =====

    /** 이 휴대폰이 이미 받은 일의 id. */
    Set<String> received(String phoneId) {
        return new HashSet<>(tx.execute(status -> receipts.noticesOf(phoneId)));
    }

    void received(String phoneId, String noticeId, String outcome) {
        String id = sha256(noticeId + "\n" + phoneId);
        try {
            tx.executeWithoutResult(status -> {
                if (!receipts.existsById(id)) {
                    receipts.save(new QuringPushReceipt(id, noticeId, phoneId, outcome, clock.millis()));
                }
            });
        } catch (DataIntegrityViolationException raced) {
            // 다른 연결로 온 같은 답이 먼저 적혔다.
        }
    }

    /** 휴대폰 id → 그 답. */
    Map<String, String> receiptsOf(String noticeId) {
        Map<String, String> found = new HashMap<>();
        tx.execute(status -> receipts.ofNotice(noticeId)).forEach(r -> found.put(r.getDeviceId(), r.getReceiptStatus()));
        return found;
    }

    public void purge() {
        tx.executeWithoutResult(status -> {
            devices.removeUnseenSince(now().minus(KEPT));
            notices.removeBefore(clock.instant().minus(KEPT).toEpochMilli());
            // 보낼 수 있는 일보다 오래 남아야 한다 — 먼저 사라지면 받은 것이 다시 간다.
            receipts.removeBefore(clock.instant().minus(NEWS_FOR.multipliedBy(3)).toEpochMilli());
        });
    }

    @Override
    public void ended(String loginSessionId) {
        tx.executeWithoutResult(status -> devices.removeOfLogin(loginSessionId));
    }

    @Override
    public void allEnded(String userId) {
        tx.executeWithoutResult(status -> devices.removeOfPerson(userId));
    }

    private static List<List<String>> chunks(Collection<String> all) {
        List<String> list = List.copyOf(all);
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CHUNK) {
            out.add(list.subList(i, Math.min(list.size(), i + CHUNK)));
        }
        return out;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
