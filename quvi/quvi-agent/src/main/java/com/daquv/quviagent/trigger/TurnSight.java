package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.StoredEntry;
import lombok.extern.slf4j.Slf4j;

/**
 * 사람이 읽을 수 있는 끝난 턴({@link TurnAccess}) — 하나씩, 또는 끝난 때의 창으로. 트리거가 연 턴은 사람의 턴이 아니라 들지 않는다.
 * 읽는 사람의 계정은 부를 때마다 그 순간의 것으로 다시 본다.
 */
@Slf4j
final class TurnSight {

    static final Set<String> ENDED = Set.of("completed", "interrupted", "failed", "error");
    static final int MAX_WINDOW = 200;

    private final FinishedTurns finished;
    private final SessionStore store;
    private final Accounts accounts;

    TurnSight(FinishedTurns finished, SessionStore store, Accounts accounts) {
        this.finished = finished;
        this.store = store;
        this.accounts = accounts;
    }

    /** 그 사람이 읽을 수 있는 그 턴 — 없는 턴과 읽을 수 없는 턴은 같은 빈 값이다. */
    Optional<PersonTurn> visible(String reader, String workflowId) {
        Account account = accounts.usable(reader).orElse(null);
        return finished.personTurn(workflowId).filter(t -> mayRead(account, t));
    }

    // 방에서 나간 사람에게는 자기가 부른 턴도 없는 것이다.
    private boolean mayRead(Account account, PersonTurn turn) {
        return TurnAccess.mayRead(account, turn)
                && (!turn.room() || store.find(turn.sessionId(), account.userId()).isPresent());
    }

    Optional<Map<String, Object>> one(String reader, String workflowId, ZoneId zone) {
        return visible(reader, workflowId).map(t -> TurnReading.read(t, entries(t, new HashMap<>()), zone));
    }

    /** 남의 턴까지 읽는 창을 열 수 있는가 — System Admin, 또는 그 Universe 에 닿는 Universe Admin. */
    boolean readsUniverse(String reader, Long universeId) {
        Account account = accounts.usable(reader).orElse(null);
        if (account == null || universeId == null) {
            return false;
        }
        return account.roles().contains(Role.SYSTEM_ADMIN)
                || account.roles().contains(Role.UNIVERSE_ADMIN) && account.reaches(universeId);
    }

    /**
     * {@code (afterUtc, upToUtc]} 에 끝난 턴, 끝난 차례대로.
     *
     * @param universeId null 이면 그 사람이 일으킨 턴(어느 Universe 이든), 아니면 그 Universe 의 턴 가운데 읽을 수 있는 것
     * @return 많아야 {@code limit} 개 — 더 있으면 {@code limit + 1} 번째를 보고 {@link Window#more()}
     */
    Window window(String reader, Long universeId, LocalDateTime afterUtc, LocalDateTime upToUtc, int limit,
                  ZoneId zone) {
        int n = Math.max(1, Math.min(MAX_WINDOW, limit));
        Account account = accounts.usable(reader).orElse(null);
        if (account == null) {
            return new Window(List.of(), false, null);
        }
        List<PersonTurn> found = universeId == null
                ? finished.personTurnsOf(reader, ENDED, afterUtc, upToUtc, n + 1)
                : finished.personTurnsInUniverse(universeId, ENDED, afterUtc, upToUtc, n + 1);
        boolean more = found.size() > n;
        List<PersonTurn> taken = more ? found.subList(0, n) : found;
        Map<String, List<StoredEntry>> seen = new HashMap<>();
        List<Map<String, Object>> turns = new ArrayList<>();
        for (PersonTurn t : taken) {
            if (mayRead(account, t)) {
                turns.add(TurnReading.read(t, entries(t, seen), zone));
            }
        }
        LocalDateTime last = taken.isEmpty() ? null : taken.get(taken.size() - 1).endedAt();
        return new Window(turns, more, last);
    }

    /** @param lastEndedAt 창에 든 마지막 턴이 끝난 때(UTC) — 이어 읽을 자리. 비었으면 null */
    record Window(List<Map<String, Object>> turns, boolean more, LocalDateTime lastEndedAt) {
    }

    // 대화마다, 그 대화의 사람마다 한 번 읽는다 — 같은 대화의 턴이 여럿이어도 대화를 다시 읽지 않는다.
    private List<StoredEntry> entries(PersonTurn turn, Map<String, List<StoredEntry>> seen) {
        return seen.computeIfAbsent(turn.sessionId() + "\n" + turn.userId(), k -> {
            try {
                return store.entries(turn.sessionId(), turn.userId(), null, Integer.MAX_VALUE);
            } catch (RuntimeException e) {
                log.warn("[trigger] 턴의 기록을 읽지 못했다: workflowId={}: {}", turn.workflowId(), e.toString());
                return List.of();
            }
        });
    }
}
