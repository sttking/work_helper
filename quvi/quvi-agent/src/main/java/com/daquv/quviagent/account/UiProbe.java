package com.daquv.quviagent.account;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 화면 점검 문이 어느 계정을 어느 정도로 들이는지의 판정 하나 — 문(진입·계정 목록)과 점검 세션의 요청마다의 확인이 모두 이것을
 * 부른다.
 *
 * <p>불변식: 판정은 그 순간의 계정에서 한다. 전체는 읽기 전용으로 내려갈 수 있어도 읽기 전용이 전체로 올라가는 길은 없다.
 */
@Service
public class UiProbe {

    /** 문이 이 계정을 들이지 않는 까닭 — 감사 줄의 {@code code} 가 되는 이름이다. 계정이 있는지는 문 밖에 말하지 않는다. */
    public enum Refusal {
        ACCOUNT_UNAVAILABLE("account-unavailable"),
        OFF("not-allowed"),
        FULL_WITH_ADMIN("full-with-admin");

        private final String code;

        Refusal(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** 들일 수 있으면 {@code mode}(읽기 전용·전체), 아니면 {@code refusal}. */
    public record Entry(UiProbeMode mode, Refusal refusal) {
    }

    /** 문이 들이는 계정 하나 — 이름·이메일·비밀번호·만료·발급 사유는 싣지 않는다. */
    public record Row(String user, UiProbeMode mode, Long universeId, List<String> roles) {
    }

    private final QuringUserRepository users;
    private final Accounts accounts;

    UiProbe(QuringUserRepository users, Accounts accounts) {
        this.users = users;
        this.accounts = accounts;
    }

    /** 문의 판정표 중 계정에 관한 줄(꺼짐·관리자 전체·읽기 전용·그 밖) — 열쇠와 세션의 줄은 문이 먼저 본다. */
    @Transactional(readOnly = true)
    public Entry enter(String userId) {
        Optional<QuringUser> user = users.findLive(userId);
        Optional<Account> account = accounts.usable(userId);
        if (user.isEmpty() || account.isEmpty()) {
            return new Entry(null, Refusal.ACCOUNT_UNAVAILABLE);
        }
        return judge(user.get().uiProbe(), account.get());
    }

    /** 문이 지금 들일 계정 전부 — 판정은 {@link #enter} 와 같은 코드다. Universe 순(없는 쪽이 끝), 그 안에서 계정 id 순. */
    @Transactional(readOnly = true)
    public List<Row> candidates() {
        return users.findLiveUiProbeAllowed().stream()
                .map(u -> accounts.usable(u.getUserId()).map(a -> {
                    Entry entry = judge(u.uiProbe(), a);
                    return entry.mode() == null ? null
                            : new Row(a.userId(), entry.mode(), a.universeId(), People.names(a.roles()));
                }).orElse(null))
                .filter(r -> r != null)
                .sorted(Comparator.comparing(Row::universeId, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Row::user))
                .toList();
    }

    /**
     * 점검 세션이 지금 어느 정도인가 — 세션이 선 정도({@code marked})와 계정의 지금 허락 중 낮은 쪽이다. {@link UiProbeMode#OFF}
     * 이면 세션은 끝난다: 계정을 쓸 수 없게 됐거나 허락이 꺼졌다. 전체였던 세션은 허락이 전체가 아니게 됐거나 계정이 System
     * Admin·Access Admin 을 얻으면 읽기 전용으로 내려가고, 올라가지 않는다.
     */
    @Transactional(readOnly = true)
    public UiProbeMode standing(String userId, UiProbeMode marked) {
        Optional<QuringUser> user = users.findLive(userId);
        Optional<Account> account = accounts.usable(userId);
        if (user.isEmpty() || account.isEmpty() || user.get().uiProbe() == UiProbeMode.OFF) {
            return UiProbeMode.OFF;
        }
        boolean full = marked == UiProbeMode.FULL && user.get().uiProbe() == UiProbeMode.FULL
                && !People.holdsDeploymentWide(account.get().roles());
        return full ? UiProbeMode.FULL : UiProbeMode.READ_ONLY;
    }

    private static Entry judge(UiProbeMode allowed, Account account) {
        if (allowed == UiProbeMode.OFF) {
            return new Entry(null, Refusal.OFF);
        }
        if (allowed == UiProbeMode.FULL && People.holdsDeploymentWide(account.roles())) {
            return new Entry(null, Refusal.FULL_WITH_ADMIN);
        }
        return new Entry(allowed, null);
    }
}
