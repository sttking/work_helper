package com.daquv.quviagent.license;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import com.daquv.quviagent.words.Words;

/**
 * 이 배포의 License 와, 지금 서비스해도 되는가. 앱은 License 와 무관하게 늘 기동하고(DB 이관 포함), 입구의 관문
 * ({@link LicenseGateFilter})과 일정 실행({@link LicenseSchedulingConfig})이 매번 {@link #refusal()} 을 묻는다 — 켜져 있던 instance 도
 * 기한을 넘는 순간부터 거절한다.
 *
 * <p>계약: 서명은 기동 때 한 번 본다. 새 License 는 {@code QUVI_LICENSE} 를 바꾸고 재기동해야 읽힌다.
 *
 * <p>시계는 서버의 것이다 — 망분리 배포에는 믿을 시간 출처가 없다. 이 process 가 본 가장 늦은 시각 아래로는 내려가지 않으므로
 * 켜진 채 시계를 되돌려도 만료가 풀리지 않지만, 시계를 되돌리고 재기동하는 것은 막지 못한다. 나머지는 계약이다.
 */
@Slf4j
@Component
public class DeploymentLicense {

    /** 기한까지 이만큼 남으면 매일 로그와 System Admin 의 MCP 안내에 남은 날을 싣는다. */
    public static final int NOTICE_DAYS = 30;

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final String BUILD_INFO = "META-INF/build-info.properties";

    private static String toDo() {
        return Words.say("license.toDo");
    }

    private final License license;
    // License 를 받지 못한 이유 — license 가 null 일 때만 있다. 없음(missing)은 null 이다.
    private final Supplier<String> rejection;
    private final boolean developmentBuild;
    private final Clock clock;
    private final AtomicLong latestSeen = new AtomicLong(Long.MIN_VALUE);
    private final AtomicBoolean refusalLogged = new AtomicBoolean();
    private ScheduledExecutorService notice;

    @Autowired
    public DeploymentLicense(@Value("${quvi.license.value:}") String value) {
        this(value, License::supplierKey, !builtByCi(), Clock.systemUTC());
    }

    /** @param developmentBuild CI 가 커밋을 박지 않은 빌드 — License 가 없어도 서비스한다. 틀린 License 는 이 빌드도 받지 않는다. */
    public DeploymentLicense(String value, Supplier<PublicKey> key, boolean developmentBuild, Clock clock) {
        this.developmentBuild = developmentBuild;
        this.clock = clock;
        License read = null;
        Supplier<String> reason = null;
        if (value != null && !value.isBlank()) {
            try {
                read = License.read(value, key.get());
            } catch (IllegalArgumentException | IllegalStateException e) {
                // Read again when it is told: the reason is said in the language of whoever is told.
                reason = () -> reasonOf(value, key);
            }
        }
        this.license = read;
        this.rejection = reason;
    }

    private static String reasonOf(String value, Supplier<PublicKey> key) {
        try {
            License.read(value, key.get());
            return null;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return e.getMessage();
        }
    }

    public Optional<License> license() {
        return Optional.ofNullable(license);
    }

    /** 서비스해도 되면 null, 아니면 모든 입구가 그대로 돌려줄 거절 문구. */
    public String refusal() {
        String refusal = refusalAt(today());
        if (refusal != null && refusalLogged.compareAndSet(false, true)) {
            log.error("License: 서비스를 거절한다 — {}", refusal);
        }
        return refusal;
    }

    public boolean serving() {
        return refusal() == null;
    }

    /** 오늘(Asia/Seoul)을 포함해 기한까지 남은 날 — 기한 당일이 0, 지났으면 음수. License 가 없으면 비어 있다. */
    public Optional<Long> daysLeft() {
        return license().map(l -> ChronoUnit.DAYS.between(today(), l.expires()));
    }

    /** 상태 경로의 한 낱말 — valid·expired·missing·invalid, License 없이 서비스하는 개발 빌드는 development. */
    public String status() {
        if (license != null) {
            return today().isAfter(license.expires()) ? "expired" : "valid";
        }
        if (rejection != null) {
            return "invalid";
        }
        return developmentBuild ? "development" : "missing";
    }

    String refusalAt(LocalDate today) {
        if (license != null) {
            return today.isAfter(license.expires())
                    ? Words.say("license.expired", "date", license.expires(), "deployment", license.deployment())
                    : null;
        }
        if (rejection != null) {
            return Words.say("license.rejected", "why", rejection.get(), "toDo", toDo());
        }
        return developmentBuild ? null : Words.say("license.missing", "toDo", toDo());
    }

    // 시계가 뒤로 가도 이 process 가 본 가장 늦은 시각을 쓴다.
    LocalDate today() {
        long now = latestSeen.accumulateAndGet(clock.millis(), Math::max);
        return LocalDate.ofInstant(Instant.ofEpochMilli(now), ZONE);
    }

    String summary() {
        if (license == null) {
            return rejection != null ? "License 를 받지 않았다: " + rejection.get()
                    : developmentBuild ? "License 없음 — 빌드에 커밋이 박히지 않은 개발 빌드라 서비스한다. CI 가 만든 빌드는 서비스하지 않는다"
                    : "License 없음";
        }
        return "License: deployment=" + license.deployment() + ", expires=" + license.expires() + ", note="
                + (license.note() == null ? "-" : license.note()) + ", id=" + license.id() + ", 상태=" + status();
    }

    // 기한이 다가오는 것을 매일 로그에 — 갱신을 놓치면 장애다. 일정 실행은 만료 뒤 멈추므로 그 풀에 두지 않는다.
    @PostConstruct
    void start() {
        if (license == null && rejection == null && developmentBuild) {
            log.warn(summary());
        } else if (license == null) {
            log.error(summary() + " — " + refusalAt(today()));
        } else {
            log.info(summary());
        }
        notice = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "license-notice");
            t.setDaemon(true);
            return t;
        });
        notice.scheduleAtFixedRate(this::dailyNotice, 1, 24 * 60, TimeUnit.MINUTES);
    }

    @PreDestroy
    void stop() {
        if (notice != null) {
            notice.shutdownNow();
        }
    }

    void dailyNotice() {
        String refusal = refusalAt(today());
        if (refusal != null) {
            log.error("License: 서비스하지 않는 중 — {}", refusal);
            return;
        }
        daysLeft().filter(d -> d <= NOTICE_DAYS).ifPresent(d -> log.warn(
                "License: {} 에 만료된다({}일 남음, {}) — 그 다음 날부터 모든 API·MCP 호출을 거절한다. 새 License 를 Daquv 에 요청할 것",
                license.expires(), d, license.deployment()));
    }

    private static boolean builtByCi() {
        ClassPathResource resource = new ClassPathResource(BUILD_INFO);
        if (!resource.exists()) {
            return false;
        }
        Properties props = new Properties();
        try (InputStream in = resource.getInputStream()) {
            props.load(in);
        } catch (IOException e) {
            return false;
        }
        String commit = props.getProperty("build.commit");
        return commit != null && !commit.isBlank();
    }
}
