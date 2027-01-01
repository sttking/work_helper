package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailView;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 메일 통로의 SMTP 설정은 화면에서 저장한 값이 env 보다 우선하고, 지우면 env 로 돌아가며, 비밀번호는
 * 평문으로 저장되지도 화면에 실리지도 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>저장한 적 없으면 env 값으로 보내고, 저장하면 저장한 값으로 보낸다. 지우면 다시 env 다.</li>
 *   <li>비밀번호는 암호문으로 저장되고, 화면에는 어디서 온 것인지만 실린다.</li>
 *   <li>비밀번호를 비워 저장하면 지금 쓰는 비밀번호가 남는다 — 화면에서 넣은 적 없으면 env 의 것이다.</li>
 *   <li>비밀번호를 비운 채 그 비밀번호가 가던 host·port·로그인 이름을 바꾸면 저장도 시험 발송도 거절한다.</li>
 *   <li>로그인 이름을 비우면 저장된 비밀번호도 버린다.</li>
 *   <li>시험 발송의 설정은 입력 중인 값이고 저장되지 않는다 — 비밀번호 칸이 비면 지금 쓰는 비밀번호를 쓴다.</li>
 * </ul>
 */
class NotificationMailSettingsTest {

    private final Map<String, String> rows = new HashMap<>();
    private NotificationMailSettings settings;

    @BeforeEach
    void setUp() {
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(new byte[32]), false);
        // SMTP 설정과 허용 도메인은 배포 행의 컬럼에 산다 — 저장된 값을 한 자리에서 보도록 두 칸을 rows 에 비춘다.
        UniverseConfigRepository configs = UniverseConfigRows.inMemory(new HashMap<>(), row -> {
            mirror("relay", row.getNotificationMailRelay());
            mirror("allowedDomains", row.getNotificationMailAllowedDomains());
        });
        settings = new NotificationMailSettings(configs, cipher,
                true, "env-relay.example.com", 25, "env-user", "env-secret", false, "env@example.com");
    }

    private void mirror(String field, String value) {
        if (value == null) rows.remove("deployment/" + field);
        else rows.put("deployment/" + field, value);
    }

    private static NotificationMailRequest request(String username, String password) {
        return new NotificationMailRequest(true, "smtp.example.com", 587, username, password, true, "q@example.com", null);
    }

    @Test
    void savedValuesWinOverEnvUntilCleared() {
        assertThat(settings.current().host()).isEqualTo("env-relay.example.com");
        assertThat(settings.view(true).source()).isEqualTo("env");

        settings.save("admin", request("mailer", "s3cret"));
        NotificationMailRelay saved = settings.current();
        assertThat(saved.host()).isEqualTo("smtp.example.com");
        assertThat(saved.port()).isEqualTo(587);
        assertThat(saved.starttls()).isTrue();
        assertThat(saved.password()).isEqualTo("s3cret");
        assertThat(settings.view(true).source()).isEqualTo("screen");

        settings.clear();
        assertThat(settings.current().host()).isEqualTo("env-relay.example.com");
        assertThat(settings.current().password()).isEqualTo("env-secret");
    }

    @Test
    void thePasswordIsStoredSealedAndNeverShown() {
        settings.save("admin", request("mailer", "s3cret"));

        assertThat(rows.values()).noneMatch(json -> json.contains("s3cret"));
        NotificationMailView view = settings.view(true);
        assertThat(view.passwordFrom()).isEqualTo("screen");
        assertThat(view.toString()).doesNotContain("s3cret");
        assertThat(settings.current().toString()).doesNotContain("s3cret");
    }

    @Test
    void aBlankPasswordKeepsTheOneInUse() {
        settings.save("admin", envTarget("env-user", ""));
        assertThat(settings.current().password()).isEqualTo("env-secret");
        assertThat(settings.view(true).passwordFrom()).isEqualTo("env");

        settings.save("admin", request("mailer", "s3cret"));
        settings.save("admin", request("mailer", null));
        assertThat(settings.current().password()).isEqualTo("s3cret");
    }

    @Test
    void aBlankPasswordIsRefusedWhenTheRelayItWentToChanges() {
        // 저장한 적 없으면 지금 쓰는 비밀번호는 env 의 것이고, env 릴레이가 아닌 곳으로는 보낼 수 없다.
        assertThatThrownBy(() -> settings.save("admin", request("mailer", "")))
                .hasMessageContaining(NotificationMailSettings.RETYPE_PASSWORD);
        assertThatThrownBy(() -> settings.trial(request("mailer", null)))
                .hasMessageContaining(NotificationMailSettings.RETYPE_PASSWORD);
        assertThat(rows).isEmpty();

        settings.save("admin", request("mailer", "s3cret"));
        String saved = rows.toString();
        for (NotificationMailRequest moved : new NotificationMailRequest[] {
                new NotificationMailRequest(true, "evil.example.com", 587, "mailer", "", true, "q@example.com", null),
                new NotificationMailRequest(true, "smtp.example.com", 2525, "mailer", "", true, "q@example.com", null),
                new NotificationMailRequest(true, "smtp.example.com", 587, "other", "", true, "q@example.com", null)}) {
            assertThatThrownBy(() -> settings.save("admin", moved))
                    .hasMessageContaining(NotificationMailSettings.RETYPE_PASSWORD);
            assertThatThrownBy(() -> settings.trial(moved))
                    .hasMessageContaining(NotificationMailSettings.RETYPE_PASSWORD);
        }
        assertThat(rows.toString()).isEqualTo(saved);

        // 새로 입력한 비밀번호가 있으면 어디로든 옮길 수 있다.
        settings.save("admin", new NotificationMailRequest(true, "evil.example.com", 587, "mailer", "typed", true,
                "q@example.com", null));
        assertThat(settings.current().password()).isEqualTo("typed");
    }

    private static NotificationMailRequest envTarget(String username, String password) {
        return new NotificationMailRequest(true, "env-relay.example.com", 25, username, password, false,
                "q@example.com", null);
    }

    @Test
    void aTrialUsesTheTypedValuesWithoutSavingThem() {
        settings.save("admin", request("mailer", "s3cret"));
        String before = Map.copyOf(rows).toString();

        NotificationMailRelay trial = settings.trial(new NotificationMailRequest(false, "SMTP.example.com", 587,
                "mailer", "", false, "x@example.com", null));

        assertThat(trial.from()).isEqualTo("x@example.com");
        assertThat(trial.starttls()).isFalse();
        assertThat(trial.password()).isEqualTo("s3cret");
        assertThat(Map.copyOf(rows).toString()).isEqualTo(before);
        assertThat(settings.current().from()).isEqualTo("q@example.com");
    }

    @Test
    void clearingTheUsernameDropsTheSavedPassword() {
        settings.save("admin", request("mailer", "s3cret"));
        settings.save("admin", request(null, null));

        assertThat(rows.values()).noneMatch(json -> json.contains(SecretCipher.MARKER) || json.contains(SecretCipher.MARKER_V1));
        assertThat(settings.current().username()).isNull();
    }
}
