package com.daquv.quviagent.credential;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.adapter.claude.ClaudeCredentials;
import com.daquv.quviagent.adapter.claude.ClaudePerPersonCredentials;
import com.daquv.quviagent.adapter.claude.ClaudePoolCredentials;
import com.daquv.quviagent.adapter.claude.ClaudeUsageProbe;
import com.daquv.quviagent.adapter.codex.CodexCredentials;
import com.daquv.quviagent.adapter.codex.CodexPoolCredentials;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.sandbox.SandboxSettings;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.usage.AccountUsageHistory;

/** 자격의 출처를 배포 설정으로 고른다 — 어댑터는 임대가 어느 출처에서 왔는지 모른다. */
@Configuration
class CredentialConfig {

    @Bean
    CredentialSettings credentialSettings(Environment env, SandboxSettings sandbox) {
        return CredentialSettings.read(env, sandbox.tier());
    }

    /** 풀들의 계정 — 출처가 풀이 아니어도 관리 화면이 읽고 고치므로 늘 선다. */
    @Bean
    OrchestratorAccounts orchestratorAccounts(CredentialSettings settings, QuringClaudeAccountRepository accounts,
                                              AtRestCipher cipher, SessionStore sessions, TransactionTemplate tx,
                                              AccountUsageHistory history) {
        return new OrchestratorAccounts(accounts, cipher, sessions, tx, Clock.systemUTC(), settings.poolRoot(), history);
    }

    /** Claude 풀이 설정으로 받은 계정을 표가 비었을 때 한 번 채운다. */
    @Bean
    ApplicationRunner claudeAccountSeed(CredentialSettings settings, OrchestratorAccounts accounts) {
        return args -> {
            if (settings.source() == CredentialSettings.Source.POOL) {
                accounts.seed(OrchestratorAccounts.Kind.CLAUDE, settings.accounts());
            }
        };
    }

    /** Claude 계정의 5시간·7일 사용률 읽기 — 끄려면 {@code quvi.agent.credentials.usage.enabled=false}. 풀이 읽는 값과 화면이 같은 것이다. */
    @Bean
    ClaudeUsage claudeUsage(OrchestratorAccounts accounts, CredentialSettings settings, Environment env) {
        // 풀이 서는 배포(컨테이너 단계)에서만 읽는다 — 그 밖에서는 읽을 계정이 쓰이지 않는다.
        boolean enabled = env.getProperty("quvi.agent.credentials.usage.enabled", Boolean.class, true)
                && settings.source() == CredentialSettings.Source.POOL;
        ClaudeUsage usage = new ClaudeUsage(accounts, ClaudeUsageProbe.http(Duration.ofSeconds(10)),
                Duration.ofSeconds(10), Clock.systemUTC(), enabled, Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "full-account-moves");
                    t.setDaemon(true);
                    return t;
                }));
        accounts.usage(usage::of);
        return usage;
    }

    /** 오케스트레이터마다 자기 자격의 출처 — 풀은 서로 빌려 주지 않는다(AGH-I32). */
    @Bean
    OrchestratorCredentials orchestratorCredentials(CredentialSettings settings, SessionStore sessions,
                                                    OrchestratorAccounts accounts) {
        PoolCredentials.Pins pins = new PoolCredentials.Pins() {
            @Override
            public Optional<String> find(String sessionId) {
                return sessions.credentialAccount(sessionId);
            }

            @Override
            public void pin(String sessionId, String account) {
                sessions.credentialAccount(sessionId, account);
            }

            @Override
            public void unpin(String sessionId) {
                sessions.credentialAccount(sessionId, null);
            }
        };
        Clock clock = Clock.systemUTC();
        return new OrchestratorCredentials(
                source(settings, accounts.book(OrchestratorAccounts.Kind.CLAUDE), pins, clock),
                codexSource(settings, accounts.book(OrchestratorAccounts.Kind.CODEX), pins, clock));
    }

    /** Codex 는 풀이 서는 배포에서는 풀, 아니면 홈 하나를 말해 두었을 때만 그 하나 — 사람별 출처는 없다. */
    static CredentialSource codexSource(CredentialSettings settings, PoolCredentials.Book book, PoolCredentials.Pins pins,
                                        Clock clock) {
        if (settings.source() == CredentialSettings.Source.POOL) {
            return new CodexPoolCredentials(book, pins, clock, settings.limitHold());
        }
        return settings.codexHome() == null ? CredentialSource.none() : CodexCredentials.singleHome(settings.codexHome());
    }

    static CredentialSource source(CredentialSettings settings, PoolCredentials.Book book,
                                   PoolCredentials.Pins pins, Clock clock) {
        return switch (settings.source()) {
            case PER_PERSON -> new ClaudePerPersonCredentials(settings.root());
            case POOL -> new ClaudePoolCredentials(book, pins, clock, settings.limitHold());
            case SINGLE -> {
                if (settings.token() != null) {
                    yield ClaudeCredentials.singleToken(settings.token());
                }
                yield settings.configDir() == null ? CredentialSource.none()
                        : ClaudeCredentials.singleDirectory(settings.configDir());
            }
        };
    }
}
