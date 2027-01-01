package com.daquv.quviagent.settings;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.account.AllowedDomains;
import com.daquv.quviagent.account.AllowedEmails;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.store.LongTexts;

/**
 * 고객 IdP(OIDC) 연결 — 발급자·client id·이름·scope·검증된 이메일 요구는 배포 설정 줄에, client secret 은 at-rest 로 봉인한 배포 비밀에 둔다.
 * 환경변수의 값은 {@link #seedOnce} 로 한 번만 옮겨 오고 그 뒤로는 읽지 않는다.
 *
 * <p>계약: secret 은 {@link #secret()} 말고는 나가지 않는다 — 읽는 쪽에는 있는지 없는지만 간다. 요청마다 DB 에서 읽어 다른 인스턴스가 바꾼 값을
 * 다음 읽기가 본다.
 */
@Service
public class IdpConnectionSettings {

    static final String ISSUER = "idp.issuer-uri";
    static final String CLIENT_ID = "idp.client-id";
    static final String SCOPES = "idp.scopes";
    static final String NAME = "idp.name";
    static final String VERIFIED_EMAIL = "idp.require-verified-email";
    static final String ALLOWED_DOMAINS = "idp.allowed-domains";
    static final String SEEDED = "idp.seeded";
    static final String SECRET = "idpClientSecret";
    private static final String ENVIRONMENT = "environment";
    private static final List<String> KEYS = List.of(ISSUER, CLIENT_ID, SCOPES, NAME, VERIFIED_EMAIL,
            ALLOWED_DOMAINS, SEEDED);
    private static final int MAX_VALUE = 255;
    // 허용 이메일은 몇 사람이면 배포 설정 한 줄(255바이트)을 넘는다 — 긴 글 표에 둔다.
    static final String EMAILS_TYPE = "idpAllowedEmails";
    static final String EMAILS_ID = "deployment";
    static final String EMAILS_FIELD = "body";
    public static final String DEFAULT_SCOPES = "openid profile email";

    /** 저장된 연결 — secret 은 없다. {@code allowedDomains} 가 비면 IdP 가 들이는 누구나 들어온다. {@code allowedEmails} 는 그 도메인 밖에서 하나씩 들이는 사람. */
    public record Connection(String issuerUri, String clientId, String scopes, String name,
                             boolean requireVerifiedEmail, List<String> allowedDomains, List<String> allowedEmails) {
    }

    /** secret 을 어떻게 할 것인가. */
    public sealed interface SecretChange {
        SecretChange KEEP = new Keep();

        record Keep() implements SecretChange {
        }

        record Remove() implements SecretChange {
        }

        record Replace(String value) implements SecretChange {
            @Override
            public String toString() {
                return "Replace[hidden]";
            }
        }
    }

    private final DeploymentSettingRepository settings;
    private final DeploymentSecrets secrets;
    private final LongTexts texts;
    private final Clock clock;

    IdpConnectionSettings(DeploymentSettingRepository settings, DeploymentSecrets secrets, LongTexts texts) {
        this.settings = settings;
        this.secrets = secrets;
        this.texts = texts;
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public Optional<Connection> get() {
        Map<String, String> rows = rows();
        String issuer = rows.get(ISSUER);
        String clientId = rows.get(CLIENT_ID);
        if (issuer == null || issuer.isBlank() || clientId == null || clientId.isBlank()) {
            return Optional.empty();
        }
        String emails = texts.read(EMAILS_TYPE, EMAILS_ID, EMAILS_FIELD);
        return Optional.of(new Connection(issuer, clientId, rows.getOrDefault(SCOPES, DEFAULT_SCOPES),
                rows.getOrDefault(NAME, ""), !"false".equals(rows.get(VERIFIED_EMAIL)),
                domains(rows.containsKey(ALLOWED_DOMAINS) ? List.of(rows.get(ALLOWED_DOMAINS)) : List.of()).domains(),
                emails(emails == null ? List.of() : List.of(emails)).emails()));
    }

    public Optional<String> secret() {
        return secrets.kept(SECRET).map(DeploymentSecrets.Kept::value);
    }

    public boolean secretStored() {
        return secrets.kept(SECRET).isPresent();
    }

    /** @throws SettingRejectedException 값이 틀렸을 때 — 글에 받은 값을 싣지 않는다 */
    @Transactional
    public Connection save(String actor, Connection next, SecretChange secret) {
        Connection valid = validate(next);
        LocalDateTime at = LocalDateTime.now(clock);
        put(ISSUER, valid.issuerUri(), actor, at);
        put(CLIENT_ID, valid.clientId(), actor, at);
        put(SCOPES, valid.scopes(), actor, at);
        put(NAME, valid.name().isEmpty() ? null : valid.name(), actor, at);
        put(VERIFIED_EMAIL, String.valueOf(valid.requireVerifiedEmail()), actor, at);
        put(ALLOWED_DOMAINS, joined(valid.allowedDomains()), actor, at);
        texts.delete(EMAILS_TYPE, EMAILS_ID);
        if (!valid.allowedEmails().isEmpty()) {
            texts.write(EMAILS_TYPE, EMAILS_ID, EMAILS_FIELD, String.join("\n", valid.allowedEmails()));
        }
        put(SEEDED, "true", actor, at);
        if (secret instanceof SecretChange.Replace r) {
            if (r.value() == null || r.value().isBlank()) {
                secrets.drop(SECRET);
            } else if (r.value().length() > 8192) {
                throw new SettingRejectedException("the client secret is longer than 8192 characters");
            } else {
                secrets.keep(SECRET, r.value().strip());
            }
        } else if (secret instanceof SecretChange.Remove) {
            secrets.drop(SECRET);
        }
        return valid;
    }

    /** 연결을 걷는다 — 이 뒤로 IdP 로그인 단추가 서지 않는다. */
    @Transactional
    public void clear(String actor) {
        for (String key : List.of(ISSUER, CLIENT_ID, SCOPES, NAME, VERIFIED_EMAIL, ALLOWED_DOMAINS)) {
            settings.deleteById(key);
        }
        texts.delete(EMAILS_TYPE, EMAILS_ID);
        put(SEEDED, "true", actor, LocalDateTime.now(clock));
        secrets.drop(SECRET);
    }

    /**
     * 환경변수의 값을 한 번만 설정으로 옮긴다 — 저장된 연결이 있거나, 옮긴 적이 있거나, System Admin 이 저장·삭제한 적이 있으면 아무것도 하지
     * 않는다. 환경변수에 연결이 없거나 틀렸으면 아무것도 적지 않아 다음 기동이 다시 본다.
     *
     * @return 옮겼는가
     */
    @Transactional
    public boolean seedOnce(Connection fromEnvironment, String clientSecret) {
        if (rows().containsKey(ISSUER) || closedToEnvironment()) {
            return false;
        }
        if (fromEnvironment == null || fromEnvironment.issuerUri().isBlank() || fromEnvironment.clientId().isBlank()) {
            return false;
        }
        Connection valid;
        try {
            valid = validate(fromEnvironment);
        } catch (SettingRejectedException e) {
            // 환경변수의 값이 틀렸으면 옮기지 않는다 — 운영자가 환경변수를 고쳐 다시 기동하거나 화면에서 새로 둔다.
            return false;
        }
        LocalDateTime at = LocalDateTime.now(clock);
        put(ISSUER, valid.issuerUri(), ENVIRONMENT, at);
        put(CLIENT_ID, valid.clientId(), ENVIRONMENT, at);
        put(SCOPES, valid.scopes(), ENVIRONMENT, at);
        put(NAME, valid.name().isEmpty() ? null : valid.name(), ENVIRONMENT, at);
        put(VERIFIED_EMAIL, String.valueOf(valid.requireVerifiedEmail()), ENVIRONMENT, at);
        put(ALLOWED_DOMAINS, joined(valid.allowedDomains()), ENVIRONMENT, at);
        put(SEEDED, "true", ENVIRONMENT, at);
        if (clientSecret != null && !clientSecret.isBlank()) {
            secrets.keep(SECRET, clientSecret.strip());
        }
        return true;
    }

    // 앞 버전은 환경변수에 연결이 없던 기동에도 표지를 남겼다. 삭제는 표지를 삭제한 사람 이름으로 바꾸므로, 연결 없이 환경변수 이름으로 남은
    // 표지는 옮긴 적이 없다는 뜻이다.
    private boolean closedToEnvironment() {
        return settings.findBySettingKeyIn(List.of(SEEDED)).stream()
                .anyMatch(marker -> !ENVIRONMENT.equals(marker.getUpdatedBy()));
    }

    private static Connection validate(Connection c) {
        String issuer = c.issuerUri() == null ? "" : c.issuerUri().strip();
        String clientId = c.clientId() == null ? "" : c.clientId().strip();
        if (issuer.isEmpty() || !(issuer.regionMatches(true, 0, "https://", 0, 8)
                || issuer.regionMatches(true, 0, "http://", 0, 7))) {
            throw new SettingRejectedException("the issuer is an http(s) address");
        }
        if (clientId.isEmpty()) {
            throw new SettingRejectedException("the client id is required");
        }
        String scopes = c.scopes() == null || c.scopes().isBlank() ? DEFAULT_SCOPES
                : c.scopes().replace(',', ' ').strip().replaceAll("\\s+", " ");
        String name = c.name() == null ? "" : c.name().strip();
        List<String> domains = domains(c.allowedDomains()).domains();
        if (!domains.isEmpty() && !c.requireVerifiedEmail()) {
            throw new SettingRejectedException("allowed domains are checked on a verified email: requireVerifiedEmail must be "
                    + "true while there are any");
        }
        List<String> emails = emails(c.allowedEmails()).emails();
        requireDomainBeside(emails, domains);
        for (String v : List.of(issuer, clientId, scopes, name, String.join(",", domains))) {
            if (v.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE) {
                throw new SettingRejectedException("a value is longer than " + MAX_VALUE + " bytes");
            }
        }
        return new Connection(issuer, clientId, scopes, name, c.requireVerifiedEmail(), domains, emails);
    }

    /** @throws SettingRejectedException 도메인이 아닌 것이 있을 때 */
    public static AllowedDomains domains(List<String> written) {
        try {
            return AllowedDomains.of(written);
        } catch (IllegalArgumentException e) {
            throw new SettingRejectedException(e.getMessage());
        }
    }

    /** @throws SettingRejectedException email 주소가 아닌 것이 있을 때 */
    public static AllowedEmails emails(List<String> written) {
        try {
            return AllowedEmails.of(written);
        } catch (IllegalArgumentException e) {
            throw new SettingRejectedException(e.getMessage());
        }
    }

    // 도메인이 없으면 누구나 들어온다 — 사람을 하나씩 적은 뜻과 반대가 된다.
    static void requireDomainBeside(List<String> emails, List<String> domains) {
        if (!emails.isEmpty() && domains.isEmpty()) {
            throw new SettingRejectedException("allowed emails are exceptions to the allowed domains: with no allowed domain "
                    + "everyone the IdP admits signs in. Name at least one domain, or remove the allowed emails too");
        }
    }

    private static String joined(List<String> domains) {
        return domains.isEmpty() ? null : String.join(",", domains);
    }

    private Map<String, String> rows() {
        return settings.findBySettingKeyIn(KEYS).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
    }

    private void put(String key, String value, String actor, LocalDateTime at) {
        if (value == null) {
            settings.deleteById(key);
            return;
        }
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor)
                    .updatedAt(at).build());
        } else {
            row.change(value, actor, at);
            settings.save(row);
        }
    }
}
