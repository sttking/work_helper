package com.daquv.quviagent.credential;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.core.env.Environment;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.PoolCredentials;

/**
 * 오케스트레이터 자격의 출처 설정({@code quvi.agent.credentials.*}). 출처를 따로 말하지 않으면 컨테이너(단계 1 이상)에서는
 * {@code pool}, 아니면 {@code single} 이다 — 단일 계정({@code config-dir}·{@code token})을 말해 둔 배포는 그대로 {@code single}
 * 이다. 알 수 없는 값, 그리고 샌드박스 단계 0 에서 말로 고른 {@code pool} 은 설정을 읽는 자리에서 기동을 막는다: 풀은 대화를 컨테이너에서
 * 도는 오케스트레이터에게 계정을 나눠 주는 것이라 컨테이너에서만 뜻이 있다. 계정의 디렉토리는 agent 의 디스크에 있고 컨테이너에는 들어가지 않는다 — 자격과 기록은
 * 스트림으로 건넨다(SBX-I12).
 *
 * <p>풀의 계정은 DB 가 쥐고 관리 화면에서 더하고 뺀다. {@code pool.accounts} 는 그 표가 비었을 때 한 번 채우는 씨앗일 뿐이다.
 *
 * @param configDir  {@code single} 의 설정 디렉토리. configDir 와 token 이 모두 비면 자격이 없는 출처(none)다
 * @param token      {@code single} 의 장기 토큰. 로그에 싣지 않는다
 * @param root       {@code perPerson} 이 사람별 디렉토리를 만드는 자리
 * @param accounts   {@code pool} 의 씨앗 계정
 * @param codexHome  Codex 의 {@code single} 홈 디렉토리. 풀이 아닐 때 Codex 가 쓰는 하나다
 * @param poolRoot   관리 화면이 이름 하나로 계정의 디렉토리를 만드는 자리. 비면 화면에서는 계정을 더하지 못한다
 * @param limitHold  한도가 난 풀의 계정이 배정에서 빠지는 시간
 */
public record CredentialSettings(Source source, Path configDir, String token, Path root,
                                 List<PoolCredentials.Account> accounts, Path poolRoot, Path codexHome, Duration limitHold) {

    public enum Source {
        SINGLE("single"), PER_PERSON("perPerson"), POOL("pool");

        private final String wire;

        Source(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }

        static Source ofWire(String value) {
            for (Source source : values()) {
                if (source.wire.equalsIgnoreCase(value)) {
                    return source;
                }
            }
            throw new IllegalArgumentException("quvi.agent.credentials.source 는 single|perPerson|pool 이다: " + value);
        }
    }

    public static final Duration LIMIT_HOLD_DEFAULT = Duration.ofHours(1);

    public CredentialSettings {
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
        limitHold = limitHold == null ? LIMIT_HOLD_DEFAULT : limitHold;
    }

    public static CredentialSettings read(Environment env, SandboxTier tier) {
        String prefix = "quvi.agent.credentials.";
        String chosen = env.getProperty(prefix + "source", "").trim();
        boolean single = !blank(env.getProperty(prefix + "config-dir")) || !blank(env.getProperty(prefix + "token"));
        Source source = !chosen.isEmpty() ? Source.ofWire(chosen)
                : tier != SandboxTier.TIER_0 && !single ? Source.POOL : Source.SINGLE;
        if (source == Source.POOL && tier == SandboxTier.TIER_0) {
            throw new IllegalArgumentException(
                    "quvi.agent.credentials.source=pool 은 샌드박스 단계 1 이상(container)에서만 쓴다");
        }
        Path root = path(env.getProperty(prefix + "per-person.root"));
        if (source == Source.PER_PERSON && root == null) {
            throw new IllegalArgumentException("quvi.agent.credentials.per-person.root 가 필요하다");
        }
        List<PoolCredentials.Account> accounts = new ArrayList<>();
        if (source == Source.POOL) {
            for (String entry : env.getProperty(prefix + "pool.accounts", "").split(",")) {
                if (!entry.isBlank()) {
                    accounts.add(account(entry.strip()));
                }
            }
        }
        String token = env.getProperty(prefix + "token", "").strip();
        return new CredentialSettings(source, path(env.getProperty(prefix + "config-dir")),
                token.isEmpty() ? null : token, root, accounts, path(env.getProperty(prefix + "pool.root")),
                path(env.getProperty(prefix + "codex.home")),
                Duration.ofMinutes(env.getProperty(prefix + "pool.limit-hold-minutes", Long.class,
                        LIMIT_HOLD_DEFAULT.toMinutes())));
    }

    // 계정은 `이름=디렉토리`. 이름을 안 쓰면 디렉토리의 마지막 조각이 이름이다.
    private static PoolCredentials.Account account(String entry) {
        int eq = entry.indexOf('=');
        if (eq > 0) {
            return new PoolCredentials.Account(entry.substring(0, eq).strip(), Path.of(entry.substring(eq + 1).strip()));
        }
        Path dir = Path.of(entry);
        return new PoolCredentials.Account(String.valueOf(dir.getFileName()).toLowerCase(Locale.ROOT), dir);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Path path(String value) {
        return blank(value) ? null : Path.of(value.strip());
    }

    @Override
    public String toString() {
        return "CredentialSettings[source=" + source + "]";
    }
}
