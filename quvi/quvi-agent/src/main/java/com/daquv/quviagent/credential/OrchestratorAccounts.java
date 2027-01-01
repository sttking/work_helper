package com.daquv.quviagent.credential;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.adapter.UsageWindows;
import com.daquv.quviagent.adapter.claude.ClaudeRecordCopy;
import com.daquv.quviagent.adapter.codex.CodexRecordCopy;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.usage.AccountUsageHistory;

import lombok.extern.slf4j.Slf4j;

/**
 * 오케스트레이터 계정 풀들의 계정 — 목록은 DB 가 쥐고(인스턴스들이 같이 본다) 관리자가 화면에서 더하고 뺀다. 풀은 오케스트레이터마다
 * 따로여서 한 풀의 계정을 다른 풀로 옮기지 않는다. 각 풀({@link PoolCredentials})이 자기 오케스트레이터의 목록을
 * {@link #book(Kind)} 로 읽는다.
 *
 * <p>장기 토큰은 봉인해서만 두고 어디로도 평문으로 내보내지 않는다 — 풀이 임대에 실을 때만 연다. 계정의 디렉토리는 지워도 남긴다(로그인과 기록을
 * 되살릴 길이다).
 */
@Slf4j
public class OrchestratorAccounts {

    /** 관리자가 보는 계정 이름의 꼴 — 디렉토리 이름이 되므로 경로가 될 수 있는 글자는 받지 않는다. */
    static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

    /** 풀이 서는 오케스트레이터 — 계정의 디렉토리 이름꼴과, 그 디렉토리에 로그인이 있다는 것을 알리는 파일을 정한다. */
    public enum Kind {
        CLAUDE("claude", ".claude-", ".credentials.json", true), CODEX("codex", ".codex-", "auth.json", false);

        private final String wire;
        private final String dirPrefix;
        private final String loginFile;
        private final boolean takesToken;

        Kind(String wire, String dirPrefix, String loginFile, boolean takesToken) {
            this.wire = wire;
            this.dirPrefix = dirPrefix;
            this.loginFile = loginFile;
            this.takesToken = takesToken;
        }

        public String wire() {
            return wire;
        }

        public static Optional<Kind> ofWire(String value) {
            for (Kind kind : values()) {
                if (kind.wire.equals(value)) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }
    }

    public enum SignIn {
        TOKEN, LOGIN, SIGNED_OUT
    }

    /** 한 계정의 지금 모습 — 토큰은 있는지만 말한다. */
    public record View(String name, String email, SignIn signIn, boolean paused, Instant limitedUntil, long sessions,
                       Path dir, Integer fiveHourUtil, Instant fiveHourReset, Integer sevenDayUtil, Instant sevenDayReset,
                       Window primary, Window secondary) {
    }

    /** 저장해 둔 사용 창 하나 — {@code readAt} 은 오케스트레이터가 알려 온 때다. */
    public record Window(int usedPercent, Instant resetsAt, Integer minutes, Instant readAt) {
    }

    /** 관리자의 뜻이 받아들여지지 않은 일 — {@code code} 는 화면이 사람 말로 바꾸는 이름이다. */
    public static final class Rejected extends RuntimeException {
        private final String code;

        Rejected(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** 대화를 다른 계정으로 옮긴 결과 — 옮긴 수, 턴이 돌고 있어 건너뛴 수, 옮겼지만 이어 갈 기록이 없던 수. */
    public record Moved(int moved, int running, int withoutRecord) {
    }

    /** 가득 찬 계정에서 대화를 어디까지 무릅쓰고 옮기는가 — 뒤의 것은 앞의 것을 다 한다. */
    public enum Step {
        /** 아무것도 돌지 않는 대화만. */
        IDLE,
        /** 백그라운드 작업이 있거나 샌드박스가 답하지 않는 대화도 — 그 작업은 끝난다. */
        BACKGROUND,
        /** 턴이 도는 대화도 — 턴은 멈추고, 새 계정에서 저절로 이어진다. */
        TURNS
    }

    /** 열린 대화를 쥔 쪽 — 대화에서 무엇이 도는지 알고, 옮기는 동안 새 턴이 서지 못하게 한다. */
    @FunctionalInterface
    public interface LiveSessions {
        enum Moved {
            MOVED, STOPPED_AND_MOVED, LEFT
        }

        /**
         * 이 단계에서 옮길 수 있는 대화면 옮긴다.
         *
         * @param from  옮기기 전의 계정 — 멈춘 턴이 돌던 곳으로 적힌다
         * @param carry 기록과 고정을 새 계정으로 옮긴다. 옮기지 못했으면 false 이고 그때 대화의 것은 아무것도 끝내지 않는다
         */
        Moved move(String sessionId, String from, Step step, BooleanSupplier carry);
    }

    private final QuringClaudeAccountRepository accounts;
    private final AtRestCipher cipher;
    private final SessionStore sessions;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Path poolRoot;
    // 대화를 쥔 쪽이 정해진 뒤 꽂는다. 비어 있으면 열린 대화가 없다.
    private volatile LiveSessions live = (sessionId, from, step, carry) -> carry.getAsBoolean()
            ? LiveSessions.Moved.MOVED : LiveSessions.Moved.LEFT;
    // Claude 사용률을 읽은 값을 주는 곳 — 읽기 쪽이 정해진 뒤 꽂는다. 비어 있으면 아는 값이 없다.
    private volatile Function<String, Optional<ClaudeUsage.Reading>> usage = name -> Optional.empty();
    private final AccountUsageHistory history;

    OrchestratorAccounts(QuringClaudeAccountRepository accounts, AtRestCipher cipher, SessionStore sessions,
                          TransactionTemplate tx, Clock clock, Path poolRoot, AccountUsageHistory history) {
        this.accounts = accounts;
        this.cipher = cipher;
        this.sessions = sessions;
        this.tx = tx;
        this.clock = clock;
        this.poolRoot = poolRoot;
        this.history = history;
    }

    void usage(Function<String, Optional<ClaudeUsage.Reading>> usage) {
        this.usage = usage;
    }

    /** 읽은 사용률이 다 찬 계정을 그 창이 끝날 때까지 뺀다. 이미 그때나 더 뒤까지 빠져 있으면 그대로 두고 false. */
    boolean holdOut(String name, Instant until) {
        return tx.execute(status -> accounts.extendLimitedUntil(name, utc(until))) > 0;
    }

    /** {@code seen} 까지의 보류를 푼다. 그사이 보류가 바뀌었으면 그대로 두고 false. */
    boolean releaseHold(String name, Instant seen) {
        return tx.execute(status -> accounts.clearLimitedUntil(name, utc(seen))) > 0;
    }

    /** 사용률을 읽다가 프로필이 알려 준 이메일을 계정에 적는다 — 같으면 쓰지 않는다. */
    void recordEmail(String name, String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        tx.executeWithoutResult(status -> accounts.findById(name).ifPresent(a -> {
            if (!email.equals(a.getEmail())) {
                accounts.setEmail(name, email);
            }
        }));
    }

    /** 한 오케스트레이터의 풀이 읽는 계정 목록과 한도 표시. */
    public PoolCredentials.Book book(Kind kind) {
        return new PoolCredentials.Book() {
            @Override
            public List<PoolCredentials.Entry> accounts() {
                return entries(kind);
            }

            @Override
            public void hold(String name, Instant until) {
                tx.executeWithoutResult(status -> accounts.setLimitedUntil(name, utc(until)));
            }

            @Override
            public void observe(String name, UsageWindows windows) {
                LocalDateTime at = now();
                tx.executeWithoutResult(status -> {
                    UsageWindows.Window p = windows.primary();
                    if (p != null) {
                        accounts.setPrimaryUsage(name, p.usedPercent(), utc(p.resetsAt()), p.minutes(), at);
                    }
                    UsageWindows.Window s = windows.secondary();
                    if (s != null) {
                        accounts.setSecondaryUsage(name, s.usedPercent(), utc(s.resetsAt()), s.minutes(), at);
                    }
                });
                recordHistory(kind, name, AccountUsageHistory.PRIMARY, windows.primary(), instant(at));
                recordHistory(kind, name, AccountUsageHistory.SECONDARY, windows.secondary(), instant(at));
            }
        };
    }

    /** 읽은 Claude 사용률을 이력에 적는다 — 요금제에 없는 창은 적지 않는다. */
    void recordHistory(String name, ClaudeUsage.Reading read) {
        history.record(Kind.CLAUDE.wire, name, AccountUsageHistory.FIVE_HOUR, read.fiveHourUtil(), read.fiveHourReset(),
                read.readAt());
        history.record(Kind.CLAUDE.wire, name, AccountUsageHistory.SEVEN_DAY, read.sevenDayUtil(), read.sevenDayReset(),
                read.readAt());
    }

    private void recordHistory(Kind kind, String name, String window, UsageWindows.Window read, Instant at) {
        if (read != null) {
            history.record(kind.wire, name, window, read.usedPercent(), read.resetsAt(), at);
        }
    }

    List<PoolCredentials.Entry> entries(Kind kind) {
        List<PoolCredentials.Entry> out = new ArrayList<>();
        for (QuringClaudeAccount a : rows(kind)) {
            Path dir = Path.of(a.getConfigDir());
            String token = open(a);
            boolean signedIn = token != null || loggedIn(kind, dir);
            Optional<ClaudeUsage.Reading> read = kind == Kind.CLAUDE ? usage.apply(a.getName()) : Optional.empty();
            out.add(new PoolCredentials.Entry(a.getName(), dir, token, signedIn, a.getPausedAt() != null,
                    instant(a.getLimitedUntil()), read.map(ClaudeUsage.Reading::sevenDayUtil).orElse(null),
                    read.map(ClaudeUsage.Reading::sevenDayReset).orElse(null),
                    read.map(ClaudeUsage.Reading::fiveHourUtil).orElse(null)));
        }
        return out;
    }

    private List<QuringClaudeAccount> rows(Kind kind) {
        return tx.execute(status -> accounts.findAllByOrchestratorOrderByCreatedAtAscNameAsc(kind.wire));
    }

    public boolean canAddByName() {
        return poolRoot != null;
    }

    public List<View> list(Kind kind) {
        Map<String, Long> counts = sessions.credentialAccountCounts();
        List<View> out = new ArrayList<>();
        for (QuringClaudeAccount a : rows(kind)) {
            Path dir = Path.of(a.getConfigDir());
            SignIn signIn = a.getTokenSealed() != null ? SignIn.TOKEN : loggedIn(kind, dir) ? SignIn.LOGIN : SignIn.SIGNED_OUT;
            Instant limited = instant(a.getLimitedUntil());
            Optional<ClaudeUsage.Reading> read = kind == Kind.CLAUDE ? usage.apply(a.getName()) : Optional.empty();
            out.add(new View(a.getName(), a.getEmail(), signIn, a.getPausedAt() != null,
                    limited != null && limited.isAfter(clock.instant()) ? limited : null,
                    counts.getOrDefault(a.getName(), 0L), dir,
                    read.map(ClaudeUsage.Reading::fiveHourUtil).orElse(null),
                    read.map(ClaudeUsage.Reading::fiveHourReset).orElse(null),
                    read.map(ClaudeUsage.Reading::sevenDayUtil).orElse(null),
                    read.map(ClaudeUsage.Reading::sevenDayReset).orElse(null),
                    window(a.getPrimaryPercent(), a.getPrimaryResetAt(), a.getPrimaryMinutes(), a.getPrimaryReadAt()),
                    window(a.getSecondaryPercent(), a.getSecondaryResetAt(), a.getSecondaryMinutes(), a.getSecondaryReadAt())));
        }
        return out;
    }

    // 창이 끝난 값은 다음에 알려 올 때까지 모르는 값이다. 리셋 시각을 모르면 읽은 때부터 창 길이만큼만 믿는다.
    private Window window(Integer percent, LocalDateTime resetAt, Integer minutes, LocalDateTime readAt) {
        if (percent == null || readAt == null) {
            return null;
        }
        Instant read = instant(readAt);
        Instant reset = instant(resetAt);
        Instant end = reset != null ? reset : minutes == null ? null : read.plus(Duration.ofMinutes(minutes));
        return end != null && !end.isAfter(clock.instant()) ? null : new Window(percent, reset, minutes, read);
    }

    /**
     * 이름 하나로 계정을 더한다 — 디렉토리는 풀의 뿌리 밑에 이름대로 만든다. 토큰이 있으면 봉인해 둔다(토큰을 쓰지 않는 풀은 거절한다).
     * 이름은 풀을 가리지 않고 하나뿐이다.
     */
    public View add(Kind kind, String actor, String name, String token) {
        if (poolRoot == null) {
            throw new Rejected("claudeAccount.rootMissing", "the deployment sets no directory for new accounts");
        }
        String key = name == null ? "" : name.strip();
        if (!NAME.matcher(key).matches()) {
            throw new Rejected("claudeAccount.nameInvalid", "an account name is 1-40 of a-z, 0-9 and -");
        }
        boolean hasToken = token != null && !token.isBlank();
        if (hasToken && !kind.takesToken) {
            throw new Rejected("claudeAccount.tokenUnsupported", "this orchestrator's accounts sign in in their directory");
        }
        Path dir = poolRoot.resolve(kind.dirPrefix + key);
        create(dir);
        String sealed = hasToken ? cipher.seal(token.strip()) : null;
        try {
            tx.executeWithoutResult(status -> {
                if (accounts.existsById(key)) {
                    throw new Rejected("claudeAccount.exists", "an account of that name exists");
                }
                accounts.saveAndFlush(new QuringClaudeAccount(key, kind.wire, dir.toString(), sealed, actor, now()));
            });
        } catch (DataIntegrityViolationException e) {
            throw new Rejected("claudeAccount.exists", "an account of that name exists");
        }
        log.info("[{}-account] added name={} by={}", kind.wire, key, actor);
        return list(kind).stream().filter(v -> v.name().equals(key)).findFirst().orElseThrow();
    }

    /** 계정을 풀에서 뺀다 — 그 계정에 고정된 대화는 고정이 풀려 다음 턴에 풀이 새로 준다. 디렉토리는 남는다. */
    public int remove(Kind kind, String actor, String name) {
        require(kind, name);
        int released = tx.execute(status -> {
            accounts.deleteById(name);
            return sessions.clearCredentialAccount(name);
        });
        log.info("[{}-account] removed name={} by={} releasedSessions={}", kind.wire, name, actor, released);
        return released;
    }

    public void pause(Kind kind, String actor, String name) {
        require(kind, name);
        tx.executeWithoutResult(status -> accounts.setPausedAt(name, now()));
        log.info("[{}-account] paused name={} by={}", kind.wire, name, actor);
    }

    public void resume(Kind kind, String actor, String name) {
        require(kind, name);
        tx.executeWithoutResult(status -> accounts.setPausedAt(name, null));
        log.info("[{}-account] resumed name={} by={}", kind.wire, name, actor);
    }

    /**
     * {@code from} 에 고정된 대화를 {@code to} 로 옮긴다 — 기록을 옮겨 적은 뒤 고정을 바꾼다. 턴이 도는 대화는 건너뛴다(도는 세션은
     * 옛 디렉토리에 쓰고 있다). 같은 풀 안에서만 옮긴다.
     */
    public Moved reassign(Kind kind, String actor, String from, String to) {
        QuringClaudeAccount source = require(kind, from);
        QuringClaudeAccount target = require(kind, to);
        if (from.equals(to)) {
            throw new Rejected("claudeAccount.sameAccount", "the target is the account itself");
        }
        int count = 0;
        int running = 0;
        int withoutRecord = 0;
        for (SessionStore.PinnedSession pinned : sessions.sessionsOnCredentialAccount(from)) {
            Carried carried = pinned.running() ? Carried.NOT : carry(kind, source, target, pinned);
            count += carried == Carried.NOT ? 0 : 1;
            running += carried == Carried.NOT ? 1 : 0;
            withoutRecord += carried == Carried.WITHOUT_RECORD ? 1 : 0;
        }
        Moved moved = new Moved(count, running, withoutRecord);
        log.info("[{}-account] reassigned from={} to={} by={} moved={} running={} withoutRecord={}", kind.wire, from, to,
                actor, moved.moved(), moved.running(), moved.withoutRecord());
        return moved;
    }

    /**
     * 사용률이 한계선을 넘은 계정의 대화를 한계선 밑에서 7일 창이 가장 먼저 끝나는 계정으로 옮긴다 — 그런 계정이 없으면 아무것도
     * 옮기지 않는다. 이 단계에서 옮기지 못한 대화는 다음 읽기에 다시 본다.
     *
     * @return 한 일. 이 계정에 대화가 없거나 풀에 다른 계정이 없으면 비어 있다
     */
    Optional<MovedOff> moveOff(Kind kind, String from, Step step) {
        Instant now = clock.instant();
        List<PoolCredentials.Entry> others = entries(kind).stream().filter(e -> !e.name().equals(from)).toList();
        PoolCredentials.Entry target = PoolCredentials.lowest(others, now, PoolCredentials.NEARLY_FULL);
        Optional<QuringClaudeAccount> source = tx.execute(status -> accounts.findById(from));
        if (source.isEmpty() || others.isEmpty()) {
            return Optional.empty();
        }
        List<SessionStore.PinnedSession> riding = sessions.sessionsOnCredentialAccount(from);
        if (riding.isEmpty()) {
            return Optional.empty();
        }
        if (target == null) {
            return Optional.of(new MovedOff(null, 0, 0, 0, others.stream().filter(e -> !e.paused() && !e.usageKnown())
                    .map(PoolCredentials.Entry::name).toList()));
        }
        QuringClaudeAccount to = tx.execute(status -> accounts.findById(target.name())).orElseThrow();
        int moved = 0;
        int stopped = 0;
        int left = 0;
        int withoutRecord = 0;
        for (SessionStore.PinnedSession pinned : riding) {
            AtomicReference<Carried> carried = new AtomicReference<>(Carried.NOT);
            LiveSessions.Moved how;
            try {
                how = live.move(pinned.sessionId(), from, step, () -> {
                    carried.set(carry(kind, source.get(), to, pinned));
                    return carried.get() != Carried.NOT;
                });
            } catch (RuntimeException e) {
                // 하나가 막혀도 나머지는 옮긴다.
                log.warn("[{}-account] session {} was not moved off {}: {}", kind.wire, pinned.sessionId(), from, e.toString());
                how = carried.get() == Carried.NOT ? LiveSessions.Moved.LEFT : LiveSessions.Moved.MOVED;
            }
            moved += how == LiveSessions.Moved.LEFT ? 0 : 1;
            stopped += how == LiveSessions.Moved.STOPPED_AND_MOVED ? 1 : 0;
            left += how == LiveSessions.Moved.LEFT ? 1 : 0;
            withoutRecord += carried.get() == Carried.WITHOUT_RECORD ? 1 : 0;
        }
        if (moved + left > 0) {
            log.info("[{}-account] moved off a full account from={} to={} step={} moved={} stopped={} left={} withoutRecord={}",
                    kind.wire, from, target.name(), step, moved, stopped, left, withoutRecord);
        }
        return Optional.of(new MovedOff(target.name(), moved, stopped, left, List.of()));
    }

    /**
     * 가득 찬 계정에서 한 번 옮긴 결과.
     *
     * @param to      옮긴 계정. 옮길 계정이 없었으면 null
     * @param stopped {@code moved} 가운데 도는 턴을 멈추고 옮긴 것
     * @param unread  옮길 계정이 없을 때, 사용률을 읽지 못해 고르지 못한 계정들
     */
    record MovedOff(String to, int moved, int stopped, int left, List<String> unread) {
    }

    public void liveSessions(LiveSessions live) {
        this.live = live;
    }

    private enum Carried {
        NOT, WITH_RECORD, WITHOUT_RECORD
    }

    private Carried carry(Kind kind, QuringClaudeAccount source, QuringClaudeAccount target, SessionStore.PinnedSession pinned) {
        Path fromDir = Path.of(source.getConfigDir());
        Path toDir = Path.of(target.getConfigDir());
        String record = pinned.orchestratorSessionId();
        boolean copied = kind == Kind.CODEX ? CodexRecordCopy.copy(fromDir, toDir, record)
                : ClaudeRecordCopy.copy(fromDir, toDir, record);
        if (!sessions.moveCredentialAccount(pinned.sessionId(), source.getName(), target.getName())) {
            return Carried.NOT;
        }
        // 아직 id 를 모르는 대화(PENDING)는 옮길 기록이 없다 — 새로 열 것이라 따로 세지 않는다.
        return copied || record == null || record.startsWith(SessionStore.PENDING_PREFIX) ? Carried.WITH_RECORD
                : Carried.WITHOUT_RECORD;
    }

    /** 그 풀의 표가 비었을 때 한 번 — 설정이 말한 계정을 채운다. 둘이 함께 시작해도 키가 겹쳐 한쪽만 이긴다. */
    public void seed(Kind kind, List<PoolCredentials.Account> seeds) {
        if (seeds.isEmpty() || tx.execute(status -> accounts.countByOrchestrator(kind.wire)) > 0) {
            return;
        }
        for (PoolCredentials.Account seed : seeds) {
            try {
                tx.executeWithoutResult(status -> accounts.saveAndFlush(new QuringClaudeAccount(seed.name(), kind.wire,
                        seed.dir().toString(), null, "seed", now())));
            } catch (DataIntegrityViolationException e) {
                // 다른 인스턴스가 먼저 채웠다.
            }
        }
        log.info("[{}-account] seeded {} accounts from the deployment's settings", kind.wire, seeds.size());
    }

    private QuringClaudeAccount require(Kind kind, String name) {
        return Optional.ofNullable(name).flatMap(n -> tx.execute(status -> accounts.findById(n)))
                .filter(a -> kind.wire.equals(a.getOrchestrator()))
                .orElseThrow(() -> new Rejected("claudeAccount.unknown", "no such account"));
    }

    private String open(QuringClaudeAccount account) {
        if (account.getTokenSealed() == null) {
            return null;
        }
        try {
            return cipher.open(account.getTokenSealed());
        } catch (RuntimeException e) {
            // 열리지 않는 봉투(키가 바뀌었다)는 로그인 없는 계정으로 본다 — 값도 봉투도 싣지 않는다.
            log.warn("[claude-account] the sealed token of {} cannot be opened", account.getName());
            return null;
        }
    }

    private static boolean loggedIn(Kind kind, Path dir) {
        return Files.isRegularFile(dir.resolve(kind.loginFile));
    }

    private static void create(Path dir) {
        try {
            try {
                Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(dir);
            }
        } catch (IOException e) {
            throw new Rejected("claudeAccount.dirFailed", "the account's directory could not be created");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
