package com.daquv.quviagent.relay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * 턴 토큰 장부. 토큰은 해시만 {@link WorkflowTokenStore} 에 저장하고, 거두면({@link #revokeWorkflow}) 모르는 토큰이 된다. 턴이 끝난
 * 토큰은 재울 수 있다({@link #rest}) — 다음 턴에 다시 묶일({@link #rebind}) 때까지 아무 도구도 만나지 못한다. 수명은 낸 프로세스가
 * 사라진 토큰의 상한이다: 이 인스턴스가 아직 쥔 토큰은 수명이 지나도 산다 — 턴의 길이에는 한도가 없다(AGH-C5).
 *
 * <p>불변식: 평문 토큰은 {@link #issue} 의 반환값으로만 존재한다. 토큰이 유효한지는 공유 저장소가 정하고, 그 턴의 게이트(사람의
 * quvi 토큰을 든 upstream)는 턴을 연 인스턴스의 메모리에만 있다 — 다른 인스턴스에 닿은 요청은 {@link Resolution.Elsewhere} 다.
 */
final class WorkflowTokens {

    private static final String PREFIX = "qrt1.";
    private static final int TOKEN_BYTES = 32;

    /** 해석 결과 — 이 인스턴스의 턴, 모르는 토큰, 턴 사이라 묶인 턴이 없는 토큰, 또는 유효하지만 다른 인스턴스의 턴. */
    sealed interface Resolution {
        record Local(WorkflowBinding binding) implements Resolution {
        }

        record Unknown() implements Resolution {
        }

        record Resting() implements Resolution {
        }

        record Elsewhere() implements Resolution {
        }
    }

    /** 이 인스턴스가 낸 토큰 하나. {@code bound} 가 null 이면 턴 사이다. */
    private static final class Held {
        private final String hash;
        private final String workflowId;
        private final String owner;
        private final String sessionId;
        private volatile Supplier<WorkflowBinding> bound;
        // 아래 둘은 이 객체의 잠금이 지킨다.
        private Instant expiresAt;
        private boolean revoked;

        Held(WorkflowTokenStore.WorkflowRecord record, Supplier<WorkflowBinding> bound) {
            this.hash = record.tokenHash();
            this.workflowId = record.workflowId();
            this.owner = record.owner();
            this.sessionId = record.sessionId();
            this.bound = bound;
            this.expiresAt = record.expiresAt();
        }
    }

    private final SecureRandom random = new SecureRandom();
    // 토큰의 해시 → 그 토큰.
    private final Map<String, Held> local = new ConcurrentHashMap<>();
    private final WorkflowTokenStore store;
    private final Clock clock;
    private final RelaySettings settings;

    WorkflowTokens(WorkflowTokenStore store, Clock clock, RelaySettings settings) {
        this.store = store;
        this.clock = clock;
        this.settings = settings;
    }

    WorkflowGrant issue(WorkflowBinding binding) {
        if (!store.sweptByLeaseHolder()) {
            store.deleteExpired(clock.instant());
        }
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(settings.tokenLifetime());
        String hash = hash(token);
        WorkflowTokenStore.WorkflowRecord record = new WorkflowTokenStore.WorkflowRecord(hash, binding.owner(),
                binding.sessionId(), binding.workflowId(), expiresAt);
        store.put(record);
        local.put(hash, new Held(record, () -> binding));
        return new WorkflowGrant(token, expiresAt);
    }

    /** 턴이 끝났다 — 다시 묶일 때까지 이 토큰으로는 아무것도 전달하지 않는다. 모르는 이름이면 아무 일도 없다. */
    void rest(String workflowId) {
        of(workflowId).forEach(held -> held.bound = null);
    }

    /**
     * 같은 토큰을 다음 턴에 묶는다. 모르는 이름이면 아무 일도 없다.
     *
     * @param next 그 턴의 묶임 — 첫 요청이 올 때 그 요청의 스레드에서 한 번 짓는다. 던지면 다음 요청이 다시 짓는다
     */
    void rebind(String workflowId, Supplier<WorkflowBinding> next) {
        Once once = new Once(next);
        of(workflowId).forEach(held -> held.bound = once);
    }

    private List<Held> of(String workflowId) {
        return local.values().stream().filter(held -> held.workflowId.equals(workflowId)).toList();
    }

    /** 이 인스턴스가 내지 않은 토큰을 낸 프로세스. 여기서 냈거나 모르면 빈 값. */
    Optional<AgentInstance> holder(String token) {
        if (token == null || !token.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String hash = hash(token);
        return local.containsKey(hash) ? Optional.empty() : store.holder(hash, clock.instant());
    }

    /** 쥔 토큰 가운데 수명이 반보다 적게 남은 것을 늘린다. */
    void renewHeld() {
        for (Held held : local.values()) {
            synchronized (held) {
                Instant now = clock.instant();
                if (held.revoked || now.isBefore(held.expiresAt.minus(settings.tokenLifetime().dividedBy(2)))) {
                    continue;
                }
                if (now.isBefore(held.expiresAt) && store.find(held.hash).isEmpty()) {
                    // 수명 안에 줄이 사라졌다 — 누가 거뒀다. 적어 두지 않으면 수명이 지난 뒤 정리가 지운 줄로 보여 되살아난다.
                    held.revoked = true;
                    continue;
                }
                extend(held, now);
            }
        }
    }

    private void extend(Held held, Instant now) {
        Instant until = now.plus(settings.tokenLifetime());
        store.put(new WorkflowTokenStore.WorkflowRecord(held.hash, held.owner, held.sessionId, held.workflowId, until));
        held.expiresAt = until;
    }

    Resolution resolve(String token) {
        if (token == null || !token.startsWith(PREFIX)) {
            return new Resolution.Unknown();
        }
        String hash = hash(token);
        Optional<WorkflowTokenStore.WorkflowRecord> found = store.find(hash);
        Held held = local.get(hash);
        if (held != null) {
            return resolve(held, found.isPresent());
        }
        if (found.isEmpty() || !clock.instant().isBefore(found.get().expiresAt())) {
            return new Resolution.Unknown();
        }
        return new Resolution.Elsewhere();
    }

    private Resolution resolve(Held held, boolean stored) {
        synchronized (held) {
            Instant now = clock.instant();
            boolean outlived = !now.isBefore(held.expiresAt);
            // 수명 안인데 줄이 없으면 누가 거둔 것이고, 수명이 지난 줄은 정리가 지웠을 수 있다 — 쥐고 있으므로 다시 쓴다.
            if (held.revoked || (!stored && !outlived)) {
                return new Resolution.Unknown();
            }
            if (outlived) {
                extend(held, now);
            }
        }
        Supplier<WorkflowBinding> bound = held.bound;
        return bound == null ? new Resolution.Resting() : new Resolution.Local(bound.get());
    }

    /**
     * 토큰을 거두지 않고 손을 뗀다 — 다른 프로세스가 {@link #takeOver} 로 이어 쥔다. 이 뒤로 여기서는 수명을 늘리지도 줄을 지우지도 않는다.
     */
    void leave(String workflowId) {
        for (Held held : of(workflowId)) {
            // 수명을 늘리는 쓰기는 줄의 주인을 이 프로세스로 적는다 — 그것이 끝난 다음에 놓는다.
            synchronized (held) {
                held.revoked = true;
            }
            local.remove(held.hash);
        }
    }

    /**
     * {@code from} 이 쥐고 있던 그 대화의 토큰을 값은 그대로 이어 쥔다.
     *
     * @param binding 토큰을 낼 때의 이름 → 그 토큰을 묶을 턴. {@link #rebind} 처럼 첫 요청이 올 때 짓는다
     * @return 이어 쥔 토큰들의 이름
     */
    List<String> takeOver(String sessionId, AgentInstance from, Function<String, WorkflowBinding> binding) {
        List<WorkflowTokenStore.WorkflowRecord> taken = store.take(sessionId, from, clock.instant());
        taken.forEach(t -> local.put(t.tokenHash(), new Held(t, new Once(() -> binding.apply(t.workflowId())))));
        return taken.stream().map(WorkflowTokenStore.WorkflowRecord::workflowId).toList();
    }

    void revokeWorkflow(String workflowId) {
        for (Held held : of(workflowId)) {
            // 수명을 늘려 줄을 다시 쓰는 요청과 겹쳐도 줄이 남지 않는다.
            synchronized (held) {
                held.revoked = true;
            }
            local.remove(held.hash);
        }
        store.deleteWorkflow(workflowId);
    }

    private static final class Once implements Supplier<WorkflowBinding> {
        private final Supplier<WorkflowBinding> make;
        private WorkflowBinding made;

        Once(Supplier<WorkflowBinding> make) {
            this.make = make;
        }

        @Override
        public synchronized WorkflowBinding get() {
            if (made == null) {
                made = make.get();
            }
            return made;
        }
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
