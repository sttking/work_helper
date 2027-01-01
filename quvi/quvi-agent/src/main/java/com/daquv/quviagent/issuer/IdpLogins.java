package com.daquv.quviagent.issuer;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import com.daquv.quviagent.account.IdpLogin;
import com.daquv.quviagent.settings.IdpConnectionSettings;

import lombok.extern.slf4j.Slf4j;

/**
 * 지금 설정된 IdP 로그인 — 연결이 설정(DB)에서 바뀌면 다음 읽기가 새 값으로 만든다. 다른 인스턴스가 바꾼 값은 {@link #CACHE_MILLIS} 안에
 * 본다. 환경변수의 값은 기동이 끝날 때 한 번 설정으로 옮겨질 뿐 그 뒤로 읽지 않는다.
 *
 * <p>계약: 연결이 없으면 비어 있다 — 호출하는 쪽이 IdP 로그인 단추를 세우지 않는다. secret 은 {@link IdpLogin} 안에만 있다.
 */
@Slf4j
public class IdpLogins {

    static final long CACHE_MILLIS = 5_000;

    private record Built(IdpConnectionSettings.Connection connection, String secret, IdpLogin login, long at) {
    }

    private final IdpConnectionSettings settings;
    private final IdpConnectionSettings.Connection firstValue;
    private final String firstSecret;
    private final BiFunction<IdpConnectionSettings.Connection, String, IdpLogin> factory;
    private volatile Built built;

    public IdpLogins(IdpConnectionSettings settings, IdpConnectionSettings.Connection firstValue, String firstSecret,
                     BiFunction<IdpConnectionSettings.Connection, String, IdpLogin> factory) {
        this.settings = settings;
        this.firstValue = firstValue;
        this.firstSecret = firstSecret;
        this.factory = factory;
    }

    @EventListener(ApplicationReadyEvent.class)
    void seedFirstStart() {
        try {
            if (settings.seedOnce(firstValue, firstSecret)) {
                log.info("[idp] the sign-in provider connection of the environment was moved into the settings");
            }
        } catch (RuntimeException e) {
            log.warn("[idp] the environment's sign-in provider connection could not be moved: {}",
                    e.getClass().getSimpleName());
        }
    }

    public Optional<IdpLogin> current() {
        return read(false);
    }

    /** 다른 인스턴스가 방금 바꾼 연결까지 본다 — 목록에서 막 빠진 사람이 {@link #CACHE_MILLIS} 안에 새 로그인을 얻지 못하게. */
    Optional<IdpLogin> latest() {
        return read(true);
    }

    private Optional<IdpLogin> read(boolean latest) {
        long now = System.currentTimeMillis();
        Built b = built;
        if (!latest && b != null && now - b.at() < CACHE_MILLIS) {
            return Optional.ofNullable(b.login());
        }
        Optional<IdpConnectionSettings.Connection> connection;
        String secret;
        try {
            connection = settings.get();
            secret = connection.isPresent() ? settings.secret().orElse("") : "";
        } catch (RuntimeException e) {
            // 읽지 못하면 마지막으로 읽은 것으로 — 설정을 못 읽는다고 로그인을 끊지 않는다.
            log.warn("[idp] the sign-in provider connection could not be read: {}", e.getClass().getSimpleName());
            return b == null ? Optional.empty() : Optional.ofNullable(b.login());
        }
        IdpConnectionSettings.Connection c = connection.orElse(null);
        if (b != null && Objects.equals(b.connection(), c) && Objects.equals(b.secret(), secret)) {
            built = new Built(c, secret, b.login(), now);
            return Optional.ofNullable(b.login());
        }
        IdpLogin login = c == null ? null : factory.apply(c, secret);
        built = new Built(c, secret, login, now);
        return Optional.ofNullable(login);
    }
}
