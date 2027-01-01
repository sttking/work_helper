package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailView;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.DeploymentSettingsColumnsMigration;
import com.daquv.quvi.migration.boot.SettingColumnsMigration;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 메일 통로의 SMTP 설정 — 배포 전체에 한 벌. 화면에서 저장한 값이 있으면 그것이, 없으면 env({@code quvi.notification.mail.*})가
 * 선다. 비밀번호만은 칸 단위다: 화면에서 넣은 적 없으면 env 의 비밀번호를 쓴다 — env 의 비밀을 DB 로 옮겨 적지 않는다.
 * 허용 도메인은 사람이 정하고(화면·확인 카드) SMTP 설정과 다른 칸에 둔다 — env 로 되돌려도 잠금은 남는다. 둘 다 Universe
 * 설정의 배포 행 컬럼이다.
 *
 * <p>읽기는 보낼 때마다 DB 를 본다 — JVM 에 들고 있으면 instance 가 여럿인 배포에서 저장한 instance 만 새 값으로 보낸다.
 *
 * <p>함정: 저장된 칸을 못 읽으면 env 로 내려가지 않고 보낼 수 없다고 말한다 — 운영자가 화면에서 바꾼 릴레이 대신 옛 env
 * 릴레이로 알림이 조용히 나가게 된다.
 */
@Slf4j
@Component
public class NotificationMailSettings {

    static final int MAX_TEXT = 255;
    // 칸(VARCHAR(4000))은 byte 로 잰다 — 칸마다 255자라도 여러 byte 글자와 비밀번호 암호문이 겹치면 넘을 수 있다.
    public static final int MAX_RELAY_JSON_BYTES = 4000;
    // 허용 도메인 칸도 VARCHAR(4000) 이다. 도메인은 50줄까지지만 한 줄이 253자까지라 줄 수만으로는 칸을 지키지 못한다.
    public static final int MAX_DOMAINS_JSON_BYTES = 4000;
    static final String RETYPE_PASSWORD = "changing host, port or username requires retyping the password";

    /** 배포 행 컬럼에 앉는 모양. password 는 암호문이고, null 이면 화면에서 넣은 적 없다. */
    @Getter
    @Setter
    @NoArgsConstructor
    static class Stored {
        private boolean enabled;
        private String host;
        private int port;
        private String username;
        private String password;
        private boolean starttls;
        private String from;
        private String updatedBy;
        private Instant updatedAt;
    }

    private final UniverseConfigRepository universeConfigRepository;
    private final SecretCipher secretCipher;
    private final NotificationMailRelay env;
    private final Clock clock;
    // 옛 칸에서 옮겨 오기 전의 값을 저장한 적 없다고 읽지 않게 묻는 곳 — 생성자 밖에서 받는다. 없으면(Spring 밖 조립) 옛 칸을 보지
    // 않는다.
    private DeploymentSettingsColumnsMigration oldRelayPlace;
    private SettingColumnsMigration oldDomainsPlace;

    @Autowired(required = false)
    void setOldPlaces(DeploymentSettingsColumnsMigration oldRelayPlace, SettingColumnsMigration oldDomainsPlace) {
        this.oldRelayPlace = oldRelayPlace;
        this.oldDomainsPlace = oldDomainsPlace;
    }

    @Autowired
    public NotificationMailSettings(UniverseConfigRepository universeConfigRepository, SecretCipher secretCipher,
                                    @Value("${quvi.notification.mail.enabled:false}") boolean enabled,
                                    @Value("${quvi.notification.mail.host:}") String host,
                                    @Value("${quvi.notification.mail.port:25}") int port,
                                    @Value("${quvi.notification.mail.username:}") String username,
                                    @Value("${quvi.notification.mail.password:}") String password,
                                    @Value("${quvi.notification.mail.starttls:false}") boolean starttls,
                                    @Value("${quvi.notification.mail.from:}") String from) {
        this(universeConfigRepository, secretCipher, enabled, host, port, username, password,
                starttls, from, Clock.systemUTC());
    }

    NotificationMailSettings(UniverseConfigRepository universeConfigRepository, SecretCipher secretCipher,
                             boolean enabled, String host, int port, String username,
                             String password, boolean starttls, String from, Clock clock) {
        this.universeConfigRepository = universeConfigRepository;
        this.secretCipher = secretCipher;
        this.env = new NotificationMailRelay(enabled, host, port, username, password, starttls, from);
        this.clock = clock;
    }

    /** @throws IllegalStateException 저장된 값을 읽거나 비밀번호를 열지 못함 — 사유가 메시지다 */
    public NotificationMailRelay current() {
        Stored s = stored();
        List<String> domains = storedDomains();
        return s == null
                ? new NotificationMailRelay(env.enabled(), env.host(), env.port(), env.username(), env.password(),
                        env.starttls(), env.from(), domains)
                : relayOf(s, domains);
    }

    /**
     * 저장하지 않고 화면에 입력 중인 값으로 선 설정 — [시험 발송] 이 쓴다. 비밀번호 칸이 비면 저장했을 때와 같이 지금 쓰는
     * 비밀번호를 쓰고, 그 비밀번호가 가던 릴레이를 바꿨으면 거절한다.
     */
    public NotificationMailRelay trial(NotificationMailRequest r) {
        Stored s = validated(r);
        return relayOf(s, r.allowedDomains() == null ? List.of() : domains(r.allowedDomains()));
    }

    private NotificationMailRelay relayOf(Stored s, List<String> domains) {
        String password;
        if (s.getPassword() == null) {
            password = env.password();
        } else {
            try {
                password = secretCipher.open(s.getPassword());
            } catch (RuntimeException e) {
                throw new IllegalStateException("the saved SMTP password cannot be decrypted; enter it again");
            }
        }
        return new NotificationMailRelay(s.isEnabled(), s.getHost(), s.getPort(), s.getUsername(), password,
                s.isStarttls(), s.getFrom(), domains);
    }

    public NotificationMailView view(boolean editable) {
        Stored s;
        try {
            s = stored();
        } catch (IllegalStateException e) {
            // 화면이 통째로 못 뜨면 고쳐 저장할 자리도 사라진다 — 빈 저장값으로 그리고, 사유는 mailNotReady 가 보인다.
            s = new Stored();
        }
        List<String> domains;
        boolean domainsUnreadable = false;
        try {
            domains = storedDomains();
        } catch (IllegalStateException e) {
            // 다시 저장하는 것이 고치는 길이라 빈 칸으로 그린다. 그동안 보내기는 current() 가 막고, 사유는 mailNotReady 가 보인다.
            // 빈 칸이 "제한 없음"으로 저장되지 않게 읽지 못했다는 것을 함께 싣는다.
            domains = List.of();
            domainsUnreadable = true;
        }
        if (s == null) {
            return new NotificationMailView("env", env.enabled(), env.host(), env.port(), env.username(),
                    blank(env.password()) ? null : "env", env.starttls(), env.from(), null, null, editable, domains, domainsUnreadable);
        }
        String passwordFrom = s.getPassword() != null ? "screen" : blank(env.password()) ? null : "env";
        return new NotificationMailView("screen", s.isEnabled(), s.getHost(), s.getPort(), s.getUsername(),
                passwordFrom, s.isStarttls(), s.getFrom(), s.getUpdatedBy(), s.getUpdatedAt(), editable, domains,
                domainsUnreadable);
    }

    /**
     * allowedDomains 가 null 이면 지금 값을 그대로 두고, 빈 목록이면 제한을 푼다. 저장된 값을 읽지 못하는 동안은 빈 목록을
     * 거절한다 — 모르는 채로 제한을 풀 수 없다.
     */
    @Transactional
    public void save(String userId, NotificationMailRequest r) {
        Stored next = validated(r);
        // 두 칸을 쓰기 전에 다 검사한다 — 도메인이 틀려 SMTP 설정만 저장되는 일이 없게.
        List<String> domains = r.allowedDomains() == null ? null : domains(r.allowedDomains());
        if (domains != null) refuseLiftingUnreadable(domains);
        next.setUpdatedBy(userId);
        next.setUpdatedAt(clock.instant());
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(next);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not save the SMTP settings", e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_RELAY_JSON_BYTES)) {
            throw invalid("SMTP 설정이 너무 깁니다. 호스트·계정·보내는 주소·비밀번호를 줄여 주세요.");
        }
        try {
            universeConfigRepository.editRow(UniverseConfig.DEPLOYMENT_ROW_ID, row -> row.setNotificationMailRelay(json));
            if (domains != null) {
                writeDomains(domains);
            }
        } catch (Exception e) {
            throw new IllegalStateException("could not save the SMTP settings", e);
        }
    }

    /**
     * 허용 도메인만 — SMTP 칸은 지금 선 그대로 둔다(env 에 선 통로가 화면 저장값으로 굳지 않는다). 빈 목록이면 제한을 풀지만,
     * 저장된 값을 읽지 못하는 동안은 거절한다.
     */
    @Transactional
    public void saveDomains(List<String> raw) {
        List<String> domains = domains(raw);
        refuseLiftingUnreadable(domains);
        try {
            writeDomains(domains);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not save the allowed mail domains", e);
        }
    }

    private void refuseLiftingUnreadable(List<String> domains) {
        if (!domains.isEmpty()) return;
        try {
            storedDomains();
        } catch (IllegalStateException e) {
            // 못 읽는 값을 비워 쓰면 잠금이 조용히 풀린다 — 하나라도 넣어 다시 걸어야 고쳐진다.
            throw invalid("the saved allowed mail domains cannot be read; enter at least one domain");
        }
    }

    private void writeDomains(List<String> domains) throws JsonProcessingException {
        String json = domains.isEmpty() ? null : JsonMappers.DATE_AS_STRING.writeValueAsString(domains);
        universeConfigRepository.editRow(UniverseConfig.DEPLOYMENT_ROW_ID,
                row -> row.setNotificationMailAllowedDomains(json));
    }

    /** 저장이 쓸 모양 — 소문자·중복 없음. 도메인이 아닌 줄과 칸을 넘는 목록은 저장과 같은 사유로 거절한다. */
    public static List<String> domains(List<String> raw) {
        List<String> domains;
        try {
            domains = NotificationMailDomains.normalized(raw);
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage());
        }
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(domains);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not save the allowed mail domains", e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_DOMAINS_JSON_BYTES)) {
            throw invalid("허용 도메인 목록이 너무 깁니다. 도메인 수를 줄여 주세요.");
        }
        return domains;
    }

    /** 요청을 저장할 모양으로 — 비밀번호는 암호문이고, 비었으면 지금 저장된 것을 잇는다(같은 릴레이로 보낼 때만). */
    private Stored validated(NotificationMailRequest r) {
        if (r == null) throw invalid("nothing to save");
        String host = text(r.host(), "host");
        if (host != null && host.chars().anyMatch(Character::isWhitespace)) throw invalid("host has a space");
        int port = r.port() == null ? 25 : r.port();
        if (port < 1 || port > 65535) throw invalid("port must be between 1 and 65535");
        String username = text(r.username(), "username");
        String from = text(r.from(), "from");
        if (from != null) {
            try {
                new InternetAddress(from, true);
            } catch (AddressException e) {
                throw invalid("not an email address: " + from);
            }
        }
        Stored previous;
        try {
            previous = stored();
        } catch (IllegalStateException e) {
            // 못 읽는 칸을 고치는 길이 저장이다 — 여기서 막으면 영영 못 고친다. 옛 비밀번호는 잃는다.
            previous = null;
        }
        Stored next = new Stored();
        next.setEnabled(Boolean.TRUE.equals(r.enabled()));
        next.setHost(host);
        next.setPort(port);
        next.setUsername(username);
        next.setStarttls(Boolean.TRUE.equals(r.starttls()));
        next.setFrom(from);
        if (username == null) {
            // 로그인 없이 보내는 릴레이 — 비밀번호를 쥐고 있을 까닭이 없다.
            next.setPassword(null);
        } else if (r.password() != null && !r.password().isEmpty()) {
            if (r.password().length() > MAX_TEXT) throw invalid("password is longer than " + MAX_TEXT);
            next.setPassword(secretCipher.encrypt(r.password()));
        } else {
            // 비밀번호를 비운 요청은 지금 쓰는 비밀번호를 잇는다 — 그 비밀번호가 가던 곳(host·port·로그인 이름)을 그대로 둘 때만.
            // 옮기면서 비우면 입력한 적 없는 사람이 비밀번호를 원하는 릴레이로 받아 간다.
            boolean keepsSaved = previous != null && previous.getPassword() != null;
            String keptHost = keepsSaved ? previous.getHost() : env.host();
            int keptPort = keepsSaved ? previous.getPort() : env.port();
            String keptUsername = keepsSaved ? previous.getUsername() : env.username();
            boolean sameTarget = sameText(host, keptHost, true) && port == keptPort
                    && sameText(username, keptUsername, false);
            if (!sameTarget) throw invalid(RETYPE_PASSWORD);
            next.setPassword(keepsSaved ? secretCipher.reseal(previous.getPassword()) : null);
        }
        return next;
    }

    private static boolean sameText(String a, String b, boolean ignoreCase) {
        String x = blank(a) ? "" : a.strip();
        String y = blank(b) ? "" : b.strip();
        return ignoreCase ? x.equalsIgnoreCase(y) : x.equals(y);
    }

    /** 저장한 SMTP 설정을 지워 env 로 되돌린다. 허용 도메인은 env 에 없는 값이라 남는다. */
    @Transactional
    public void clear() {
        universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).ifPresent(row -> {
            row.setNotificationMailRelay(null);
            universeConfigRepository.save(row);
        });
    }

    /** @return 저장한 적 없으면 null */
    private Stored stored() {
        String json = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .map(UniverseConfig::getNotificationMailRelay).orElse(null);
        if (json == null || json.isBlank()) {
            if (oldRelayPlace != null && oldRelayPlace.relayInOldPlace()) {
                // 비었다고 읽으면 env 의 릴레이로 나간다 — 옮겨 올 때까지 보내지 않는다.
                throw new IllegalStateException(
                        "the saved SMTP settings have not been moved yet; restart quvi or save them again");
            }
            return null;
        }
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, Stored.class);
        } catch (Exception e) {
            log.warn("[notification] 저장된 SMTP 설정을 읽지 못했다: {}", e.toString());
            throw new IllegalStateException("the saved SMTP settings cannot be read; save them again");
        }
    }

    /** @return 저장한 적 없으면 빈 목록(제한 없음) */
    private List<String> storedDomains() {
        String json = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .map(UniverseConfig::getNotificationMailAllowedDomains).orElse(null);
        if (json == null || json.isBlank()) {
            if (oldDomainsPlace != null && oldDomainsPlace.allowedDomainsInOldPlace()) {
                // 비었다고 읽으면 제한이 풀린다 — 옮겨 올 때까지 못 읽는 값으로 선다.
                throw new IllegalStateException(
                        "the saved allowed mail domains have not been moved yet; restart quvi or save them again");
            }
            return List.of();
        }
        try {
            return List.of(JsonMappers.DATE_AS_STRING.readValue(json, String[].class));
        } catch (Exception e) {
            log.warn("[notification] 저장된 허용 도메인을 읽지 못했다: {}", e.toString());
            throw new IllegalStateException("the saved allowed mail domains cannot be read; save them again");
        }
    }

    private static String text(String value, String field) {
        if (value == null || value.isBlank()) return null;
        String v = value.strip();
        if (v.length() > MAX_TEXT) throw invalid(field + " is longer than " + MAX_TEXT);
        if (v.chars().anyMatch(Character::isISOControl)) throw invalid(field + " has a control character");
        return v;
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }
}
