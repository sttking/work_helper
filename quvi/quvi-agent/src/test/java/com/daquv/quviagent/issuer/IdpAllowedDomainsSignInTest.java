package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.AllowedDomains;
import com.daquv.quviagent.account.AllowedEmails;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.IdpLogin;
import com.daquv.quviagent.account.LoginService;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.settings.IdpConnectionSettings;

/**
 * invariant — once the deployment names allowed domains, an IdP identity outside them neither makes an account nor enters the
 * one it was bound to before, gets no session, is told so by a code of its own, and leaves an Audit Log line.
 *
 * Rule: PID-I41 · PID-I42
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example", "quvi.agent.idp.client-id=quring-rp",
        "quvi.agent.idp.client-secret=rp-secret-7f3a", "quvi.agent.idp.allowed-domains=example.com"})
@AutoConfigureMockMvc
class IdpAllowedDomainsSignInTest {

    private static final String GOOGLE = "https://accounts.google.com";
    private static final QuringSignInTest.FakeIdp IDP = QuringSignInTest.FakeIdp.start();

    @DynamicPropertySource
    static void idp(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.idp.issuer-uri", IDP::issuer);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private IdpConnectionSettings connection;
    @Autowired
    private SignedPayloads signed;
    @Autowired
    private IdpIdentities identities;
    @Autowired
    private LoginService login;
    @Autowired
    private AccountAudit audit;

    @BeforeEach
    void clean() {
        for (String t : List.of("quvi_user", "quvi_login_session", "quring_user_idp_identity", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        allowEmails();
    }

    private MockHttpServletResponse signIn(String sub, String email, boolean verified) throws Exception {
        MockHttpServletResponse start = mvc.perform(get("/api/auth/idp/start").param("returnTo", "/c")).andReturn()
                .getResponse();
        var q = UriComponentsBuilder.fromUri(URI.create(start.getRedirectedUrl())).build().getQueryParams();
        IDP.next(sub, email, List.of(), q.getFirst("nonce"));
        IDP.claim("email_verified", verified);
        return mvc.perform(get("/api/auth/idp/callback").cookie(start.getCookie(AuthCookies.IDP_STATE))
                .param("code", "idp-code").param("state", q.getFirst("state"))).andReturn().getResponse();
    }

    private void allowEmails(String... emails) {
        IdpConnectionSettings.Connection c = connection.get().orElseThrow();
        connection.save("sys", new IdpConnectionSettings.Connection(c.issuerUri(), c.clientId(), c.scopes(), c.name(),
                c.requireVerifiedEmail(), c.allowedDomains(), List.of(emails)), IdpConnectionSettings.SecretChange.KEEP);
    }

    private void account(String id, String expiresAt) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed, expires_at) VALUES (?, '', 'Guest', NULL, 0, 0, 0, " + expiresAt + ")",
                id);
    }

    private void assertRefused(MockHttpServletResponse response, String actor, String reason) {
        assertThat(response.getRedirectedUrl()).isEqualTo("/login?error=auth.idpDomainNotAllowed");
        assertThat(response.getCookie(AuthCookies.LOGIN)).isNull();
        assertThat(count("quvi_login_session")).isZero();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'LOGIN_REFUSED' AND "
                + (actor == null ? "actor IS NULL" : "actor = '" + actor + "'"), String.class)).containsExactly(reason);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    void anIdentityOutsideMakesNoAccount() throws Exception {
        assertRefused(signIn("sub-out", "someone@personal.example", true), null, "DOMAIN_NOT_ALLOWED");
        assertThat(count("quvi_user")).isZero();
        assertThat(count("quring_user_idp_identity")).isZero();
    }

    @Test
    void anUnverifiedEmailOfAnAllowedDomainMakesNoAccount() throws Exception {
        assertRefused(signIn("sub-unverified", "someone@example.com", false), null, "NO_VERIFIED_EMAIL");
        assertThat(count("quvi_user")).isZero();
    }

    @Test
    void anIdentityBoundBeforeTheDomainsWereSetNoLongerEnters() throws Exception {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES ('old@personal.example', '', 'Old', NULL, 0, 0, 0)");
        jdbc.update("INSERT INTO quring_user_idp_identity (issuer, subject, user_id, bound_at)"
                + " VALUES (?, 'sub-old', 'old@personal.example', CURRENT_TIMESTAMP)", IDP.issuer());

        assertRefused(signIn("sub-old", "old@personal.example", true), "old@personal.example", "DOMAIN_NOT_ALLOWED");
    }

    @Test
    void anIdentityInsideGetsItsAccountAndSession() throws Exception {
        MockHttpServletResponse in = signIn("sub-in", "Someone@Example.com", true);

        assertThat(in.getRedirectedUrl()).isEqualTo("/c");
        assertThat(in.getCookie(AuthCookies.LOGIN)).isNotNull();
        assertThat(count("quvi_user")).isEqualTo(1);
    }

    @Test
    void anAllowedEmailOutsideTheDomainsEntersTheAccountMadeForIt() throws Exception {
        account("guest@personal.example", "TIMESTAMP '2999-01-01 00:00:00'");
        allowEmails("guest@personal.example");

        assertThat(signIn("sub-guest", "Guest@personal.example", true).getCookie(AuthCookies.LOGIN)).isNotNull();
        assertThat(jdbc.queryForList("SELECT user_id FROM quring_user_idp_identity", String.class))
                .containsExactly("guest@personal.example");
        assertThat(count("quvi_user")).isEqualTo(1);
    }

    @Test
    void anAllowedEmailDoesNotEnterUnverifiedNorBesideItsAddressNorAfterItsAccountExpired() throws Exception {
        allowEmails("guest@personal.example");
        assertRefused(signIn("sub-guest", "guest@personal.example", false), null, "NO_VERIFIED_EMAIL");

        jdbc.update("DELETE FROM quring_audit_log");
        assertRefused(signIn("sub-other", "other@personal.example", true), null, "DOMAIN_NOT_ALLOWED");
        assertThat(count("quvi_user")).isZero();

        account("guest@personal.example", "TIMESTAMP '2001-01-01 00:00:00'");
        assertThat(signIn("sub-guest", "guest@personal.example", true).getRedirectedUrl())
                .isEqualTo("/login?error=auth.accountUnavailable");
        assertThat(count("quvi_login_session")).isZero();
    }

    @Test
    void anEmailTakenOffTheListNoLongerEntersFromTheVeryNextSignIn() throws Exception {
        allowEmails("guest@personal.example");
        assertThat(signIn("sub-guest", "guest@personal.example", true).getCookie(AuthCookies.LOGIN)).isNotNull();
        jdbc.update("DELETE FROM quvi_login_session");

        allowEmails();
        assertRefused(signIn("sub-guest", "guest@personal.example", true), "guest@personal.example", "DOMAIN_NOT_ALLOWED");
    }

    // 들이면 그 주소를 목록에서 빼도 끊을 계정을 찾지 못한다.
    @Test
    void anIdentityBoundToAnotherAccountDoesNotEnterItByAnAllowedEmail() throws Exception {
        account("old@personal.example", "NULL");
        jdbc.update("INSERT INTO quring_user_idp_identity (issuer, subject, user_id, bound_at)"
                + " VALUES (?, 'sub-old', 'old@personal.example', CURRENT_TIMESTAMP)", IDP.issuer());
        allowEmails("renamed@personal.example");

        assertRefused(signIn("sub-old", "renamed@personal.example", true), "old@personal.example", "DOMAIN_NOT_ALLOWED");
    }

    @Test
    void aPersonalGoogleAccountOfAnAllowedEmailEntersWithoutAnOrganization() {
        IdpLogin listed = google("guest@personal.example", "guest@example.com");
        assertThat(enter(listed, "g-1", "guest@personal.example")).isNotNull();
        // 회사 주소로 만든 개인 계정 — 도메인은 맞지만 hd 가 없다.
        assertThat(enter(listed, "g-2", "guest@example.com")).isNotNull();
        assertThatThrownBy(() -> enter(listed, "g-3", "other@example.com")).isInstanceOf(AuthRejected.class);

        assertThat(listed.start("/").location()).as("the account chooser is not narrowed to the organization")
                .doesNotContain("hd=");
        assertThat(google().start("/").location()).contains("hd=example.com");
    }

    private String enter(IdpLogin google, String sub, String email) {
        IdpLogin.Start start = google.start("/");
        var q = UriComponentsBuilder.fromUri(URI.create(start.location())).build().getQueryParams();
        IDP.next(sub, email, List.of(), q.getFirst("nonce"));
        IDP.claim("iss", GOOGLE);
        return google.finish("idp-code", q.getFirst("state"), start.stateCookie(), null).sessionCookie();
    }

    private IdpLogin google(String... emails) {
        EgressHttpClient toFake = new EgressHttpClient(5_000) {
            @Override
            public String getJson(EgressTarget target, String url, Map<String, String> headers, long timeoutMs)
                    throws IOException {
                // This is the JVM's first HTTP call when this test runs first: on a starved CPU it outlasted IdpLogin's 10 seconds.
                return super.getJson(target, url.replace(GOOGLE, IDP.issuer()), headers, 60_000)
                        .replace("\"issuer\":\"" + IDP.issuer() + "\"", "\"issuer\":\"" + GOOGLE + "\"");
            }
        };
        return new IdpLogin(GOOGLE, "quring-rp", "rp-secret-7f3a", "", "https://quring.example/callback", "Google", true,
                AllowedDomains.of(List.of("example.com")), AllowedEmails.of(List.of(emails)), toFake, signed, identities, login,
                audit, Clock.systemUTC());
    }
}
