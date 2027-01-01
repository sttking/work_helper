package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.support.QuviDataWallClock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * boundary — quring ↔ 같은 DB 의 quvi-data 2차 인증·복구 코드·로그인 세션 표. quvi-data 가 남긴 그대로의 줄(quvi-data 의
 * SecretCipher 가 같은 at-rest 키로 봉인한 TOTP 비밀, 키 없는 quvi-data 가 평문으로 둔 비밀, quvi-data 의 복구 코드 키와 옛 키로 해시한
 * 복구 코드, web_quvi 가 연 로그인 세션)로 quring 에 들어오고, quring 이 남긴 줄은 quvi-data 가 맞춰 보고 세는 모양이다.
 *
 * Rule: PID-A1, PID-I9, PID-I10
 */
// 설정을 ScreenIdleClockTest 와 같게 둔다 — 하나라도 다르면 context 가 하나 더 뜬다.
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.concurrent-limit=2",
        "quvi.agent.login.pause.max-failures=2", "quvi.agent.login.timeout-sweep-ms=3600000"})
@AutoConfigureMockMvc
class QuviSignInTablesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-shared-8c41d2";
    private static final String TOTP_SECRET = "KRUGKIDROVUWG2ZAMJZG653OEBTG66BA";
    // quvi-data 의 SecretCipher#encrypt 가 시험의 at-rest 키로 TOTP_SECRET 을 봉인한 값.
    private static final String QUVI_SEALED_TOTP =
            "QVS2:WDBLSJ4CEnZCjamq1KM5gTrM6tpjlcR6MlmUYFpUs66kxARNVCx8DslS/xj0QmrLAWSw+QHirtanAVaRek7pPQ==";
    // 시험 DB 의 quvi-data 복구 코드 키와 옛 키의 원문(db/quvi-sign-in.xml 이 봉인한 값으로 둔다).
    private static final byte[] QUVI_RECOVERY_KEY = "recovery-code-key-for-tests-0001".getBytes(StandardCharsets.UTF_8);
    private static final byte[] QUVI_LEGACY_KEY = "legacy-recovery-key-for-tests-02".getBytes(StandardCharsets.UTF_8);
    // quvi-data 의 로그인 세션 id 는 UUID.randomUUID() 다.
    private static final String WEB_OLDER = "6f1c2a3b-4d5e-4f60-8a71-b2c3d4e5f601";
    private static final String WEB_NEWER = "6f1c2a3b-4d5e-4f60-8a71-b2c3d4e5f602";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private LoginSessions loginSessions;

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_user_second_factor", "quvi_user_recovery_code",
                "quvi_login_session", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        // 로그인 실패 멈춤은 인스턴스 메모리라 context 를 함께 쓰는 다른 시험의 사람과 겹치지 않는 id 를 쓰고, 틀린 코드를 보내는
        // 시험은 저마다 다른 사람이다.
        for (String id : List.of("wen", "xia", "yul", "pia")) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password,"
                    + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, 0, 0, 0)", id, hasher.hash(PW), id);
        }
    }

    @Test
    void aSecondFactorQuviDataSealedOpensAndACodeWebQuviAcceptedIsNotTakenAgain() throws Exception {
        long step = System.currentTimeMillis() / 30_000;
        // web_quvi 가 방금 이 단계의 코드를 받았다 — quvi-data 는 받은 단계를 last_step 에 둔다.
        factor("wen", QUVI_SEALED_TOTP, step);

        String code = QuringSignInTest.totp(TOTP_SECRET, step);
        assertThat(secondStep("wen", code).getStatus()).as("the code web_quvi already took").isEqualTo(401);

        String next = QuringSignInTest.totp(TOTP_SECRET, step + 1);
        assertThat(body(secondStep("wen", next)).path("status").asText()).isEqualTo("signedIn");
        assertThat(jdbc.queryForObject("SELECT last_step FROM quvi_user_second_factor WHERE user_id = 'wen'",
                Long.class)).as("the step quvi-data checks its next code against").isEqualTo(step + 1);
        assertThat(jdbc.queryForObject("SELECT secret_enc FROM quvi_user_second_factor WHERE user_id = 'wen'",
                String.class)).as("left as quvi-data sealed it").isEqualTo(QUVI_SEALED_TOTP);
    }

    // 키 없이 도는 quvi-data 는 비밀을 봉인하지 않고 적는다 — quring 은 적힌 그대로 읽고, 그 줄을 바꾸지 않는다.
    @Test
    void aSecondFactorAQuviDataWithoutAKeyStoredInTheClearOpensAsWritten() throws Exception {
        factor("yul", TOTP_SECRET, 0);

        String code = QuringSignInTest.totp(TOTP_SECRET, System.currentTimeMillis() / 30_000);
        assertThat(body(secondStep("yul", code)).path("status").asText()).isEqualTo("signedIn");
        assertThat(jdbc.queryForObject("SELECT secret_enc FROM quvi_user_second_factor WHERE user_id = 'yul'",
                String.class)).isEqualTo(TOTP_SECRET);
    }

    @Test
    void recoveryCodesQuviDataHashedUnderItsKeyOrAnOldKeyAreAcceptedOnce() throws Exception {
        factor("xia", QUVI_SEALED_TOTP, 0);
        recoveryCode("xia", hash(QUVI_RECOVERY_KEY, "ABCDE23456"));
        recoveryCode("xia", hash(QUVI_LEGACY_KEY, "FGHJK78923"));

        assertThat(body(secondStep("xia", "abcde-23456")).path("status").asText()).isEqualTo("signedIn");
        assertThat(body(secondStep("xia", "FGHJK-78923")).path("status").asText()).isEqualTo("signedIn");
        assertThat(secondStep("xia", "ABCDE-23456").getStatus()).as("a recovery code works once").isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_recovery_code WHERE user_id = 'xia'",
                Integer.class)).isZero();
    }

    // quvi-data 가 맞춰 보는 길 그대로 — 그 키로 해시한 값이 그 사람의 줄에 있어야 web_quvi 에서 들어온다.
    @Test
    void anEnrolmentOnTheQuringLeavesWhatQuviDataChecks() throws Exception {
        Cookie session = signIn("pia");
        JsonNode started = body(mvc.perform(post("/api/auth/second-factor/enroll").cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse());
        String secret = started.path("secret").asText();
        JsonNode done = body(postJson("/api/auth/second-factor/enroll/confirm", Map.of("ticket",
                started.path("ticket").asText(), "code", QuringSignInTest.totp(secret, System.currentTimeMillis() / 30_000))));

        Map<String, Object> row = jdbc.queryForMap("SELECT factor_type, secret_enc, status, last_step"
                + " FROM quvi_user_second_factor WHERE user_id = 'pia'");
        assertThat(row).containsEntry("FACTOR_TYPE", "TOTP").containsEntry("STATUS", "ACTIVE");
        assertThat((String) row.get("SECRET_ENC")).startsWith(AtRestCipher.MARKER);
        assertThat(((Number) row.get("LAST_STEP")).longValue()).isPositive();
        List<String> stored = jdbc.queryForList("SELECT code_hash FROM quvi_user_recovery_code WHERE user_id = 'pia'",
                String.class);
        List<String> expected = new ArrayList<>();
        for (JsonNode shown : done.path("recoveryCodes")) {
            expected.add(hash(QUVI_RECOVERY_KEY, shown.asText().replace("-", "")));
        }
        assertThat(stored).hasSize(10).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void aQuringSignInCountsWebQuvisSessionsAndPushesTheOldestOut() throws Exception {
        LocalDateTime now = LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE);
        webSession(WEB_OLDER, "wen", now.minusMinutes(30), now.minusMinutes(1), 7200);
        webSession(WEB_NEWER, "wen", now.minusMinutes(20), now.minusMinutes(1), 7200);

        signIn("wen");

        Map<String, Object> older = jdbc.queryForMap("SELECT ended_at, ending FROM quvi_login_session"
                + " WHERE login_session_id = ?", WEB_OLDER);
        assertThat(older.get("ENDING")).as("the value web_quvi reads as pushed out").isEqualTo("pushed_out");
        assertThat(older.get("ENDED_AT")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT ended_at FROM quvi_login_session WHERE login_session_id = ?",
                Timestamp.class, WEB_NEWER)).isNull();
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'LOGOUT' AND actor = 'wen'",
                String.class)).containsExactly("pushed_out");
    }

    // quvi-data 는 끝나지 않았고 (쓰인 시각 + 유휴 + 2분) 이 지나지 않은 줄을 센다 — 시각은 quvi-data 의 벽시계다.
    @Test
    void aQuringSessionIsARowQuviDataCountsAsLive() throws Exception {
        signIn("pia");

        Map<String, Object> row = jdbc.queryForMap("SELECT login_session_id, touched_at, idle_seconds, ended_at"
                + " FROM quvi_login_session WHERE user_id = 'pia'");
        LocalDateTime quviNow = LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE);
        LocalDateTime touched = ((Timestamp) row.get("TOUCHED_AT")).toLocalDateTime();
        assertThat(Duration.between(touched, quviNow).abs()).isLessThan(Duration.ofMinutes(1));
        assertThat(row.get("ENDED_AT")).isNull();
        assertThat(((Number) row.get("IDLE_SECONDS")).intValue()).isEqualTo(7200);
        assertThat((String) row.get("LOGIN_SESSION_ID")).hasSize(36);
    }

    // web_quvi 의 세션 끝은 web_quvi 가 남긴다 — quring 의 정리는 quvi-data 처럼 줄만 지우고, 자기 세션만 끝으로 남긴다.
    @Test
    void theIdleSweepRemovesAStaleWebQuviRowWithoutALineAndEndsItsOwnWithOne() throws Exception {
        LocalDateTime now = LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE);
        webSession(WEB_OLDER, "wen", now.minusHours(4), now.minusHours(3), 600);
        signIn("pia");
        jdbc.update("UPDATE quvi_login_session SET touched_at = ? WHERE user_id = 'pia'",
                Timestamp.valueOf(now.minusHours(3)));

        loginSessions.endTimedOut();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_login_session WHERE user_id = 'wen'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT ending FROM quvi_login_session WHERE user_id = 'pia'", String.class))
                .isEqualTo("timeout");
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'LOGOUT'", String.class))
                .containsExactly("pia");
    }

    private void factor(String userId, String secretEnc, long lastStep) {
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step,"
                + " created_at, confirmed_at) VALUES (?, 'TOTP', ?, 'ACTIVE', ?, ?, ?)", userId, secretEnc, lastStep,
                Timestamp.valueOf(LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE)),
                Timestamp.valueOf(LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE)));
    }

    private void recoveryCode(String userId, String codeHash) {
        jdbc.update("INSERT INTO quvi_user_recovery_code (user_id, code_hash, created_at) VALUES (?, ?, ?)", userId,
                codeHash, Timestamp.valueOf(LocalDateTime.now(QuviDataWallClock.QUVI_DATA_ZONE)));
    }

    private void webSession(String id, String userId, LocalDateTime opened, LocalDateTime touched, int idleSeconds) {
        jdbc.update("INSERT INTO quvi_login_session (login_session_id, user_id, opened_at, touched_at, idle_seconds)"
                + " VALUES (?, ?, ?, ?, ?)", id, userId, Timestamp.valueOf(opened), Timestamp.valueOf(touched),
                idleSeconds);
    }

    // quvi-data 의 복구 코드 해시 — HMAC-SHA256(키, 접은 코드) 의 16진.
    private static String hash(byte[] key, String normalized) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8)));
    }

    private MockHttpServletResponse secondStep(String userId, String code) throws Exception {
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", userId, "password", PW)));
        assertThat(step.path("status").asText()).isEqualTo("secondFactor");
        return postJson("/api/auth/second-factor", Map.of("ticket", step.path("ticket").asText(), "code", code));
    }

    private Cookie signIn(String userId) throws Exception {
        MockHttpServletResponse r = postJson("/api/auth/login", Map.of("loginId", userId, "password", PW));
        assertThat(body(r).path("status").asText()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private MockHttpServletResponse postJson(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
