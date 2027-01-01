package com.daquv.quviagent.issuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.IdpIdentities;
import com.daquv.quviagent.account.LoginService;
import com.daquv.quviagent.account.MyAccount;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.account.People;
import com.daquv.quviagent.account.ProvisionedPeople;
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

/**
 * invariant — only an Access Admin changes accounts, built-in roles, their IdP mappings and role-carrying Signup Codes,
 * and nobody adds a role to themself or deletes their own account, however they spell their id; the last Access Admin
 * neither loses the role nor is deleted, also when two Access Admins remove each other at the same moment. What an Access Admin
 * changes is in the person's next token, with nothing remembered in between: a withdrawn role is gone from it and a
 * revoked account gets none. A Signup Code an administrator issues admits a person with its roles into its Groups, and
 * admits no one once the account expiry it carries has passed. No account is given a Universe that is being dissolved or
 * is gone, by a Signup Code or by choosing a default, also when the dissolution is marked at that same moment. A password an administrator issues is
 * shown once, kept nowhere, and must be changed at the first sign-in; a sign-in step passed with the password before it goes no further. Every change is an audit line that carries no password and no code.
 * An Access Admin resets another person's second factor, never their own. Outside clients cut off with an account are
 * recorded under whoever caused it, never under the account holder unless they changed their own password. An id that differs
 * from an existing or deleted account's only in letter case makes no second account, whichever way the account is made.
 *
 * Rule: AR-I19, AR-I23, AU-I5, CNM-I16a, PID-I8, PID-I19, PID-I20, PID-I21, PID-I22, PID-I23, PID-I24, PID-I26, PID-I30, PID-I44, UNI-I12
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class QuringPeopleTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT_PASSWORD = "pw-root-5b2e81";
    private static final String DANA_PASSWORD = "pw-dana-c40a77";
    private static final String SAM_PASSWORD = "pw-sam-19fd3c";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private PersonRuns personRuns;
    @Autowired
    private AccessTokens accessTokens;
    @Autowired
    private Accounts accounts;
    @Autowired
    private People people;
    @Autowired
    private ProvisionedPeople provisioned;
    @Autowired
    private IdpIdentities identities;
    @Autowired
    private LoginService login;
    @Autowired
    private MyAccount account;
    @Autowired
    private PlatformTransactionManager txm;

    private final Map<String, String> tokens = new HashMap<>();
    private final List<String> secrets = new ArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_user_idp_identity",
                "quvi_role_idp_mapping", "quring_mcp_oauth_grant", "quring_audit_log",
                "quvi_signup_code")) {
            jdbc.update("DELETE FROM " + t);
        }
        GroupRows.clear(jdbc);
        GroupRows.clearUniverses(jdbc);
        GroupRows.universe(jdbc, 7);
        GroupRows.universe(jdbc, 9);
        user("root", ROOT_PASSWORD, null);
        role("root", "ACCESS_ADMIN");
        user("sam", SAM_PASSWORD, null);
        role("sam", "SYSTEM_ADMIN");
        user("dana", DANA_PASSWORD, 7L);
        role("dana", "UNIVERSE_ADMIN");
        role("dana", "SL_EDITOR");
        secrets.addAll(List.of(ROOT_PASSWORD, DANA_PASSWORD, SAM_PASSWORD));
    }

    @AfterEach
    void clearUniverses() {
        GroupRows.clearUniverses(jdbc);
    }

    @Test
    void onlyAnAccessAdminChangesAccountsAndRolesAndOthersReadAsFarAsTheirRoleReaches() throws Exception {
        user("eve", "pw-eve-0a0a0a", 7L);
        user("fay", "pw-fay-0b0b0b", 8L);
        for (String who : List.of("dana", "sam")) {
            String token = token(who);
            assertThat(send(token, "/api/admin/users", Map.of("id", "zed", "name", "Zed")).getStatus()).as(who)
                    .isEqualTo(403);
            assertThat(send(token, "/api/admin/users/eve/roles", Map.of("roles", List.of("AUDITOR"))).getStatus())
                    .as(who).isEqualTo(403);
            assertThat(send(token, "/api/admin/users/eve/revoke", null).getStatus()).as(who).isEqualTo(403);
            assertThat(send(token, "/api/admin/users/eve/delete", null).getStatus()).as(who).isEqualTo(403);
            assertThat(send(token, "/api/admin/users/eve/reset-password", null).getStatus()).as(who).isEqualTo(403);
            assertThat(send(token, "/api/admin/role-idp-mappings", Map.of("mappings", List.of())).getStatus()).as(who)
                    .isEqualTo(403);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_role WHERE user_id = 'eve'",
                Integer.class)).isZero();
        // 거절된 문턱마다 Permission 한 줄이 남는다 — 누가 막혔는지 감사 기록에서 보인다.
        for (String who : List.of("dana", "sam")) {
            assertThat(refusedAccessAdminGates(who)).as(who).isEqualTo(6);
        }
        assertThat(mvc.perform(get("/api/admin/users")).andReturn().getResponse().getStatus()).isEqualTo(401);

        // System Admin 은 모두를, Universe Admin 은 자기 Universe 의 사람만 읽는다. 바꿀 수 있다고 말하는 것은 Access Admin 뿐이다.
        JsonNode bySam = body(read(token("sam"), "/api/admin/users"));
        assertThat(ids(bySam.path("items"))).containsExactly("dana", "eve", "fay", "root", "sam");
        assertThat(bySam.path("canChange").asBoolean()).isFalse();
        assertThat(ids(body(read(token("dana"), "/api/admin/users")).path("items"))).containsExactly("dana", "eve");
        JsonNode byRoot = body(read(token("root"), "/api/admin/users"));
        assertShape(PeopleApi.AccountList.class, byRoot);
        assertThat(byRoot.path("canChange").asBoolean()).isTrue();
    }

    @Test
    void anAccessAdminCreatesAnAccountWhosePasswordIsShownOnceAndMustBeChanged() throws Exception {
        MockHttpServletResponse made = send(token("root"), "/api/admin/users",
                Map.of("id", "gil", "name", "Gil", "roles", List.of("AUDITOR")));
        assertThat(made.getStatus()).as(made.getContentAsString()).isEqualTo(200);
        assertThat(made.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        JsonNode issued = body(made);
        assertShape(PeopleApi.AccountIssued.class, issued);
        String password = issued.path("password").asText();
        secrets.add(password);
        assertThat(issued.path("account").path("roles").get(0).asText()).isEqualTo("AUDITOR");
        assertThat(issued.path("account").path("mustChangePassword").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT user_pwd FROM quvi_user WHERE user_id = 'gil'", String.class))
                .isNotEqualTo(password);

        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "gil", "password", password)));
        assertThat(step.path("status").asText()).as("a password someone else chose is changed first")
                .isEqualTo("changePassword");
        assertThat(body(read(token("root"), "/api/admin/users")).toString()).doesNotContain(password);

        assertThat(send(token("root"), "/api/admin/users", Map.of("id", "gil", "name", "Again")).getStatus())
                .isEqualTo(409);
        assertThat(send(token("root"), "/api/admin/users",
                Map.of("id", "hal", "name", "Hal", "roles", List.of("SL_EDITOR", "SL_MAINTAINER"))).getStatus())
                .as("one Semantic Layer level per grant").isEqualTo(400);
        assertThat(send(token("root"), "/api/admin/users", Map.of("id", "hal", "name", "Hal", "roles",
                List.of("SYSTEM_ADMIN"), "expiresAt", System.currentTimeMillis() + 86_400_000L)).getStatus())
                .as("a deployment-wide role never meets an expiry").isEqualTo(400);
    }

    @Test
    void aWithdrawnRoleIsGoneFromTheNextTokenAndARevokedAccountGetsNone() throws Exception {
        assertThat(roles(runToken("dana"))).containsExactly("SL_EDITOR", "UNIVERSE_ADMIN");
        Cookie session = signIn("dana", DANA_PASSWORD);

        JsonNode changed = body(send(token("root"), "/api/admin/users/dana/roles", Map.of("roles", List.of("SL_EDITOR"))));
        assertShape(PeopleApi.Account.class, changed);

        assertThat(roles(runToken("dana"))).containsExactly("SL_EDITOR");
        assertThat(roles(browserToken(session))).containsExactly("SL_EDITOR");

        assertThat(send(token("root"), "/api/admin/users/dana/revoke", null).getStatus()).isEqualTo(200);
        assertThat(personRuns.startRun("dana")).isFalse();
        assertThat(mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse().getStatus())
                .isEqualTo(403);

        assertThat(send(token("root"), "/api/admin/users/dana/restore", null).getStatus()).isEqualTo(200);
        assertThat(roles(runToken("dana"))).as("restoring brings the account back as it was")
                .containsExactly("SL_EDITOR");
    }

    @Test
    void nobodyAddsARoleToThemselfAndTheLastAccessAdminKeepsTheRoleAndTheAccount() throws Exception {
        String root = token("root");
        MockHttpServletResponse self = send(root, "/api/admin/users/root/roles",
                Map.of("roles", List.of("ACCESS_ADMIN", "AUDITOR")));
        assertThat(self.getStatus()).isEqualTo(403);

        MockHttpServletResponse last = send(root, "/api/admin/users/root/roles", Map.of("roles", List.of()));
        assertThat(last.getStatus()).isEqualTo(409);
        assertThat(body(last).path("code").asText()).isEqualTo("account.lastAccessAdmin");
        assertThat(send(root, "/api/admin/users/root/delete", null).getStatus()).isEqualTo(400);
        assertThat(send(root, "/api/admin/users/sam/revoke", null).getStatus())
                .as("an account holding System Admin is not revoked").isEqualTo(400);

        assertThat(send(root, "/api/admin/users/sam/roles", Map.of("roles", List.of("SYSTEM_ADMIN", "ACCESS_ADMIN")))
                .getStatus()).isEqualTo(200);
        assertThat(send(root, "/api/admin/users/root/roles", Map.of("roles", List.of())).getStatus())
                .as("withdrawing one's own role is allowed while another Access Admin stands").isEqualTo(200);
        assertThat(send(token("sam"), "/api/admin/users/root/delete", null).getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'root'"
                + " AND deleted_at IS NOT NULL AND user_pwd = ''", Integer.class)).as("a tombstone").isEqualTo(1);
        assertThat(send(token("sam"), "/api/admin/users", Map.of("id", "root", "name", "Root again")).getStatus())
                .as("a deleted id is not born again").isEqualTo(409);
        assertThat(postJson("/api/auth/login", Map.of("loginId", "root", "password", ROOT_PASSWORD)).getStatus())
                .isEqualTo(401);
    }

    @Test
    void anIdThatDiffersOnlyInLetterCaseMakesNoSecondAccount() throws Exception {
        String root = token("root");
        String code = body(send(root, "/api/admin/signup-codes", Map.of("universeId", 9))).path("code").asText();
        user("Kim@acme.example", "pw-kim-6f6f6f", null);
        user("Lee@acme.example", "pw-lee-7a7a7a", null);
        assertThat(send(root, "/api/admin/users/Lee@acme.example/delete", null).getStatus()).isEqualTo(204);

        for (String id : List.of("kim@acme.example", "lee@acme.example")) {
            MockHttpServletResponse added = send(root, "/api/admin/users", Map.of("id", id, "name", "Again"));
            assertThat(added.getStatus()).as("an administrator adds " + id).isEqualTo(409);
            assertThat(body(added).path("code").asText()).isEqualTo("account.idTaken");
            MockHttpServletResponse signup = postJson("/api/auth/signup", Map.of("signupCode", code, "loginId", id,
                    "name", "Again", "password", "pw-again-8b8b8b"));
            assertThat(signup.getStatus()).as("a Signup Code admits " + id).isEqualTo(409);
            assertThat(body(signup).path("code").asText()).isEqualTo("auth.signupIdTaken");
        }
        assertThatThrownBy(() -> provisioned.create("lee@acme.example", "Again", true))
                .isInstanceOfSatisfying(CustomRoles.Rejected.class,
                        e -> assertThat(e.code()).isEqualTo("account.tombstone"));
        assertThatThrownBy(() -> identities.accountFor("https://idp.example", "sub-lee", "lee@acme.example", "Again"))
                .isInstanceOf(AuthRejected.class);

        assertThat(identities.accountFor("https://idp.example", "sub-kim", "kim@acme.example", "Kim"))
                .as("the first IdP sign-in finds the one account").isEqualTo("Kim@acme.example");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE LOWER(user_id) LIKE '%@acme.example'",
                Integer.class)).isEqualTo(2);
    }

    // 대소문자를 가리지 않는 DB 에서는 다른 표기의 id 도 같은 계정을 찾는다 — 자기 id 를 달리 적어 문턱을 넘지 못한다.
    @Test
    void theirOwnAccountNamedInAnotherLetterCaseIsStillTheirOwn() throws Exception {
        String root = token("root");
        role("sam", "ACCESS_ADMIN");
        userIds("VARCHAR_IGNORECASE(100)");
        try {
            assertThat(send(root, "/api/admin/users/ROOT/roles",
                    Map.of("roles", List.of("ACCESS_ADMIN", "SYSTEM_ADMIN"))).getStatus())
                    .as("adding a role to themself").isEqualTo(403);
            assertThat(jdbc.queryForList("SELECT role_cd FROM quvi_user_role WHERE user_id = 'root'", String.class))
                    .containsExactly("ACCESS_ADMIN");

            assertThat(send(root, "/api/admin/users/ROOT/delete", null).getStatus())
                    .as("deleting their own account while another Access Admin stands").isEqualTo(400);
            assertThat(accounts.isLive("root")).isTrue();

            assertThat(send(root, "/api/admin/users/DANA/delete", null).getStatus())
                    .as("another person's account").isEqualTo(204);
        } finally {
            userIds("VARCHAR(100)");
        }
    }

    @Test
    void twoAccessAdminsWithdrawingEachOtherAtOnceLeaveOne() throws Exception {
        role("sam", "ACCESS_ADMIN");
        theSecondIsRefused(() -> people.replaceRoles("root", "sam", List.of()),
                () -> people.replaceRoles("sam", "root", List.of()));
    }

    @Test
    void twoAccessAdminsDeletingEachOtherAtOnceLeaveOne() throws Exception {
        role("sam", "ACCESS_ADMIN");
        theSecondIsRefused(() -> people.delete("root", "sam"), () -> people.delete("sam", "root"));
    }

    // 첫 일을 commit 하지 않은 채 둘째를 시작한다 — 둘째는 첫째의 끝을 기다렸다가 한 명 남은 것을 보아야 한다.
    private void theSecondIsRefused(Runnable first, Runnable second) throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = new TransactionTemplate(txm).execute(s -> {
                first.run();
                Future<?> started = other.submit(second);
                waitsForThisTransaction(started);
                return started;
            });
            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(CustomRoles.Rejected.class)
                    .hasStackTraceContaining("the last Access Admin neither loses the role nor is deleted");
        } finally {
            other.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT r.user_id FROM quvi_user_role r JOIN quvi_user u ON u.user_id = r.user_id"
                + " WHERE r.role_cd = 'ACCESS_ADMIN' AND u.deleted_at IS NULL", String.class)).containsExactly("root");
    }

    // Not a set time: on a busy machine the second may not have read its own role yet, and is then refused as no Access Admin.
    private void waitsForThisTransaction(Future<?> second) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID = SESSION_ID()",
                Integer.class) == 0) {
            assertThat(second.isDone()).as("the second waits for the first").isFalse();
            assertThat(System.nanoTime()).as("the second reaches the lock").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    @Test
    void aSignupCodeAnAccessAdminIssuesAdmitsAPersonWithItsRolesAndUniverse() throws Exception {
        long nine = GroupRows.group(jdbc, "Nine", 9L);
        MockHttpServletResponse issued = send(token("root"), "/api/admin/signup-codes",
                Map.of("roles", List.of("AUDITOR"), "groupIds", List.of(String.valueOf(nine)), "maxUses", 2));
        assertThat(issued.getStatus()).as(issued.getContentAsString()).isEqualTo(200);
        assertThat(issued.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        JsonNode made = body(issued);
        assertShape(PeopleApi.SignupCodeIssued.class, made);
        String code = made.path("code").asText();
        secrets.add(code);
        assertThat(code).matches("[A-Z2-9]{5}(-[A-Z2-9]{5}){3}");

        assertThat(postJson("/api/auth/signup", Map.of("signupCode", code, "loginId", "ivy", "name", "Ivy",
                "password", "pw-ivy-7e7e7e")).getStatus()).isEqualTo(204);
        secrets.add("pw-ivy-7e7e7e");
        JsonNode claims = claims(runToken("ivy"));
        assertThat(texts(claims.path("quvi_roles"))).containsExactly("AUDITOR");
        assertThat(claims.path("quvi_universe_id").asLong()).as("through the code's Group").isEqualTo(9L);
        assertThat(made.path("signupCode").path("universeId").asLong()).as("quvi's own signup reads the same")
                .isEqualTo(9L);

        JsonNode listed = body(read(token("root"), "/api/admin/signup-codes"));
        assertShape(PeopleApi.SignupCodeList.class, listed);
        assertThat(listed.path("items").get(0).path("usedCount").asInt()).isEqualTo(1);
        assertThat(listed.toString()).as("the code is shown only when it is made").doesNotContain(code);

        // Universe Admin 은 자기 Universe 의 역할 없는 코드만 다룬다.
        String dana = token("dana");
        assertThat(send(dana, "/api/admin/signup-codes", Map.of("roles", List.of("AUDITOR"))).getStatus())
                .isEqualTo(403);
        assertThat(refusedAccessAdminGates("dana")).as("issuing a code that carries roles").isEqualTo(1);
        assertThat(send(dana, "/api/admin/signup-codes", Map.of("universeId", 9)).getStatus()).isEqualTo(403);
        assertThat(body(send(dana, "/api/admin/signup-codes", Map.of())).path("signupCode").path("universeId").asLong())
                .as("its own Universe").isEqualTo(7L);
        String rootCode = made.path("signupCode").path("id").asText();
        assertThat(send(dana, "/api/admin/signup-codes/" + rootCode + "/delete", null).getStatus()).isEqualTo(403);
        assertThat(refusedAccessAdminGates("dana")).as("revoking a code that carries roles").isEqualTo(2);
        assertThat(send(token("root"), "/api/admin/signup-codes", Map.of("roles", List.of("ACCESS_ADMIN"),
                "universeId", 9)).getStatus()).as("a code carries no deployment-wide role").isEqualTo(400);

        assertThat(body(send(token("root"), "/api/admin/signup-codes/" + rootCode + "/delete", null)).path("state")
                .asText()).isEqualTo("revoked");
        assertThat(body(postJson("/api/auth/signup", Map.of("signupCode", code, "loginId", "joy", "name", "Joy",
                "password", "pw-jo-3c3c3c"))).path("code").asText()).isEqualTo("auth.signupUnavailable");
    }

    @Test
    void aSignupCodeAdmitsNoOneOnceTheAccountExpiryItCarriesHasPassed() throws Exception {
        JsonNode made = body(send(token("root"), "/api/admin/signup-codes", Map.of("universeId", 9, "maxUses", 3,
                "accountExpiresAt", System.currentTimeMillis() + 86_400_000L)));
        String code = made.path("code").asText();
        assertThat(made.path("signupCode").path("state").asText()).isEqualTo("usable");
        assertThat(postJson("/api/auth/signup", Map.of("signupCode", code, "loginId", "kim", "name", "Kim",
                "password", "pw-kim-4d4d4d")).getStatus()).as("the account expiry lies ahead").isEqualTo(204);

        jdbc.update("UPDATE quvi_signup_code SET account_expires_at = DATEADD('DAY', -2, CURRENT_TIMESTAMP)");
        MockHttpServletResponse refused = postJson("/api/auth/signup", Map.of("signupCode", code, "loginId", "lee",
                "name", "Lee", "password", "pw-lee-5e5e5e"));
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat(body(refused).path("code").asText()).isEqualTo("auth.signupUnavailable");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user WHERE user_id = 'lee'", Integer.class))
                .as("the login id stays free").isZero();

        JsonNode listed = body(read(token("root"), "/api/admin/signup-codes")).path("items").get(0);
        assertThat(listed.path("state").asText()).isEqualTo("expired");
        assertThat(listed.path("usedCount").asInt()).as("no use is counted").isEqualTo(1);
    }

    @Test
    void noAccountIsGivenAUniverseBeingDissolvedOrGone() throws Exception {
        String code = body(send(token("root"), "/api/admin/signup-codes", Map.of("universeId", 9))).path("code")
                .asText();
        Map<String, String> form = Map.of("signupCode", code, "loginId", "kim", "name", "Kim", "password",
                "pw-kim-4d4d4d");
        GroupRows.reach(jdbc, "dana", 9L);
        Cookie dana = signIn("dana", DANA_PASSWORD);

        for (String state : List.of("dissolving", "gone")) {
            jdbc.update("dissolving".equals(state) ? "UPDATE quvi_universe SET status = 'DELETING' WHERE universe_id = 9"
                    : "DELETE FROM quvi_universe WHERE universe_id = 9");
            MockHttpServletResponse signup = postJson("/api/auth/signup", form);
            assertThat(signup.getStatus()).as(state).isEqualTo(400);
            assertThat(body(signup).path("code").asText()).as(state).isEqualTo("auth.signupUnavailable");
            MockHttpServletResponse chosen = chooseDefault(dana, 9L);
            assertThat(chosen.getStatus()).as(state).isEqualTo(400);
            assertThat(body(chosen).path("code").asText()).as(state).isEqualTo("universe.notYours");
        }
        assertThat(standingIn(9L)).isEmpty();
        assertThat(standingIn(7L)).as("the earlier choice stays").containsExactly("dana");
        assertThat(jdbc.queryForObject("SELECT used_count FROM quvi_signup_code", Integer.class))
                .as("no use is counted").isZero();

        GroupRows.universe(jdbc, 9);
        assertThat(postJson("/api/auth/signup", form).getStatus()).isEqualTo(204);
        assertThat(chooseDefault(dana, 9L).getStatus()).isEqualTo(204);
        assertThat(standingIn(9L)).containsExactly("dana", "kim");
    }

    @Test
    void aSignupAndADefaultChoiceWaitForTheDissolutionMarkAndAreThenRefused() throws Exception {
        String code = body(send(token("root"), "/api/admin/signup-codes", Map.of("universeId", 9))).path("code")
                .asText();
        GroupRows.reach(jdbc, "dana", 9L);

        waitsForTheMarkAndIsRefused(() -> login.signup(code, "kim", "Kim", "pw-kim-4d4d4d"), "auth.signupUnavailable");
        jdbc.update("UPDATE quvi_universe SET status = NULL WHERE universe_id = 9");
        waitsForTheMarkAndIsRefused(() -> account.chooseDefaultUniverse("dana", 9L), "universe.notYours");

        assertThat(standingIn(9L)).isEmpty();
    }

    // quvi-data 의 해체 표시처럼 Universe 줄을 먼저 잠그고, 커밋하기 전에 계정 쓰기를 시작한다.
    private void waitsForTheMarkAndIsRefused(Runnable write, String code) throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = new TransactionTemplate(txm).execute(s -> {
                jdbc.update("UPDATE quvi_universe SET status = 'DELETING' WHERE universe_id = 9");
                Future<?> started = other.submit(write);
                waitsForThisTransaction(started);
                return started;
            });
            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS)).cause()
                    .isInstanceOf(AuthRejected.class).extracting("code").isEqualTo(code);
        } finally {
            other.shutdownNow();
        }
    }

    private MockHttpServletResponse chooseDefault(Cookie session, long universe) throws Exception {
        return mvc.perform(post("/api/auth/account/default-universe").cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of("universeId", universe))))
                .andReturn().getResponse();
    }

    private List<String> standingIn(long universe) {
        return jdbc.queryForList("SELECT user_id FROM quvi_user WHERE universe_id = ? ORDER BY user_id", String.class,
                universe);
    }

    @Test
    void aPasswordResetIsShownOnceEndsTheSessionsAndIsAuditedWithoutTheValue() throws Exception {
        Cookie session = signIn("dana", DANA_PASSWORD);

        MockHttpServletResponse reset = send(token("root"), "/api/admin/users/dana/reset-password", null);
        assertThat(reset.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        String password = body(reset).path("password").asText();
        secrets.add(password);

        assertThat(mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse().getStatus())
                .as("the old sign-in ends").isEqualTo(401);
        assertThat(postJson("/api/auth/login", Map.of("loginId", "dana", "password", DANA_PASSWORD)).getStatus())
                .isEqualTo(401);
        assertThat(body(postJson("/api/auth/login", Map.of("loginId", "dana", "password", password))).path("status")
                .asText()).isEqualTo("changePassword");

        send(token("root"), "/api/admin/role-idp-mappings",
                Map.of("mappings", List.of(Map.of("role", "AUDITOR", "attribute", "groups", "value", "audit"))));
        List<Map<String, Object>> lines = jdbc.queryForList("SELECT * FROM quring_audit_log WHERE actor = 'root'"
                + " AND verb IN ('ACCOUNT_CHANGED', 'SIGNUP_CODE_CHANGED', 'ROLE_IDP_MAPPING_CHANGED')");
        assertThat(lines).extracting(l -> l.get("REASON")).contains("password-reset", "replace");
        for (Map<String, Object> line : jdbc.queryForList("SELECT * FROM quring_audit_log")) {
            for (String secret : secrets) {
                assertThat(line.toString()).doesNotContain(secret);
            }
        }
    }

    @Test
    void aSignInStepPassedWithTheOldPasswordEndsWithTheReset() throws Exception {
        jdbc.update("UPDATE quvi_user SET must_change_password = 1 WHERE user_id = 'dana'");
        String change = ticketAt("changePassword");
        secondFactor("dana");
        String second = ticketAt("secondFactor");

        String issued = body(send(token("root"), "/api/admin/users/dana/reset-password", null)).path("password").asText();

        for (MockHttpServletResponse late : List.of(
                postJson("/api/auth/password", Map.of("ticket", change, "password", "pw-dana-late-1")),
                postJson("/api/auth/second-factor", Map.of("ticket", second, "code", "000000")),
                postJson("/api/auth/second-factor/enroll", Map.of("ticket", second)),
                postJson("/api/auth/second-factor/enroll/confirm", Map.of("ticket", second, "code", "000000")))) {
            assertThat(late.getStatus()).isEqualTo(401);
            assertThat(body(late).path("code").asText()).isEqualTo("auth.ticketExpired");
            assertThat(late.getCookie(AuthCookies.LOGIN)).isNull();
        }
        jdbc.update("DELETE FROM quvi_user_second_factor WHERE user_id = 'dana'");
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "dana", "password", issued)));
        assertThat(step.path("status").asText()).as("the issued password still stands").isEqualTo("changePassword");
        assertThat(body(postJson("/api/auth/password", Map.of("ticket", step.path("ticket").asText(), "password",
                "pw-dana-own-2"))).path("status").asText()).isEqualTo("signedIn");
    }

    private String ticketAt(String expected) throws Exception {
        JsonNode step = body(postJson("/api/auth/login", Map.of("loginId", "dana", "password", DANA_PASSWORD)));
        assertThat(step.path("status").asText()).isEqualTo(expected);
        return step.path("ticket").asText();
    }

    @Test
    void anAccountMadeWithoutAPasswordShowsNoneAndIsNoWayInByPassword() throws Exception {
        MockHttpServletResponse made = send(token("root"), "/api/admin/users",
                Map.of("id", "gil@acme.example", "name", "Gil", "withPassword", false));
        assertThat(made.getStatus()).as(made.getContentAsString()).isEqualTo(200);
        assertThat(body(made).has("password")).isFalse();
        assertThat(body(made).path("account").path("hasPassword").asBoolean()).isFalse();
        assertThat(body(made).path("account").path("mustChangePassword").asBoolean()).isFalse();
        assertThat(postJson("/api/auth/login", Map.of("loginId", "gil@acme.example", "password", "")).getStatus())
                .isNotEqualTo(200);
    }

    @Test
    void aRemovedPasswordEndsTheSessionsAndGrantsAndIsAudited() throws Exception {
        Cookie session = signIn("dana", DANA_PASSWORD);
        jdbc.update("INSERT INTO quring_mcp_oauth_grant (grant_id, user_id, refresh_jti, created_at)"
                + " VALUES ('g-dana', 'dana', 'j-dana', CURRENT_TIMESTAMP)");
        assertThat(send(token("sam"), "/api/admin/users/dana/remove-password", null).getStatus()).isEqualTo(403);

        MockHttpServletResponse removed = send(token("root"), "/api/admin/users/dana/remove-password", null);
        assertThat(removed.getStatus()).as(removed.getContentAsString()).isEqualTo(200);
        assertThat(body(removed).path("hasPassword").asBoolean()).isFalse();

        assertThat(mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        assertThat(postJson("/api/auth/login", Map.of("loginId", "dana", "password", DANA_PASSWORD)).getStatus())
                .isEqualTo(401);
        assertThat(jdbc.queryForList("SELECT actor || ' ' || target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb IN ('GRANT_REVOKED', 'ACCOUNT_CHANGED')", String.class))
                .containsExactlyInAnyOrder("root user:dana PASSWORD_REMOVED", "root user:dana password-remove");
        assertThat(send(token("root"), "/api/admin/users/dana/remove-password", null).getStatus()).isEqualTo(409);
    }

    @Test
    void twoAccessAdminsLosingTheirPasswordsAtOnceLeaveOneWhoCanSignIn() throws Exception {
        role("sam", "ACCESS_ADMIN");
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = new TransactionTemplate(txm).execute(s -> {
                people.removePassword("root", "sam");
                Future<?> started = other.submit(() -> people.removePassword("sam", "root"));
                waitsForThisTransaction(started);
                return started;
            });
            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS)).cause()
                    .isInstanceOf(CustomRoles.Rejected.class).extracting("code").isEqualTo("account.lastAccessAdmin");
        } finally {
            other.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT user_id FROM quvi_user WHERE user_pwd <> '' AND user_id IN ('root', 'sam')",
                String.class)).containsExactly("root");
    }

    @Test
    void aRevokedClientConsentNamesWhoeverCausedItAsActor() throws Exception {
        user("eve", "pw-eve-0a0a0a", 7L);
        for (String person : List.of("dana", "eve", "sam")) {
            jdbc.update("INSERT INTO quring_mcp_oauth_grant (grant_id, user_id, refresh_jti, created_at)"
                    + " VALUES (?, ?, ?, CURRENT_TIMESTAMP)", "g-" + person, person, "j-" + person);
        }

        assertThat(send(token("root"), "/api/admin/users/dana/reset-password", null).getStatus()).isEqualTo(200);
        assertThat(send(token("root"), "/api/admin/users/eve/delete", null).getStatus()).isLessThan(300);
        assertThat(mvc.perform(post("/api/auth/account/password").cookie(signIn("sam", SAM_PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(
                        Map.of("currentPassword", SAM_PASSWORD, "password", "pw-sam-new-77"))))
                .andReturn().getResponse().getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_mcp_oauth_grant", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT actor || ' ' || target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'GRANT_REVOKED'", String.class)).containsExactlyInAnyOrder(
                "root user:dana PASSWORD_RESET", "root user:eve ACCOUNT_DELETED", "sam all PASSWORD_CHANGED");
    }

    @Test
    void anAccessAdminResetsAnotherPersonsSecondFactorButNeverTheirOwn() throws Exception {
        String root = token("root");
        secondFactor("root");
        secondFactor("dana");

        assertThat(send(root, "/api/admin/users/root/reset-second-factor", null).getStatus()).isEqualTo(403);
        assertThat(secondFactorRows("root")).as("the factor and the recovery code both stay").isEqualTo(2);

        assertThat(send(root, "/api/admin/users/dana/reset-second-factor", null).getStatus()).isEqualTo(200);
        assertThat(secondFactorRows("dana")).isZero();
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'ACCOUNT_CHANGED'"
                + " AND reason = 'second-factor-reset'", String.class)).containsExactly("user:dana");
    }

    @Test
    void aBuiltInRoleMappingNeverGivesADeploymentWideRoleAndItsPreviewIsTheSignInsJudgement() throws Exception {
        String root = token("root");
        assertThat(send(root, "/api/admin/role-idp-mappings", Map.of("mappings",
                List.of(Map.of("role", "ACCESS_ADMIN", "attribute", "groups", "value", "admins")))).getStatus())
                .isEqualTo(400);

        JsonNode preview = body(send(root, "/api/admin/role-idp-mappings/preview", Map.of(
                "mappings", List.of(Map.of("role", "AUDITOR", "attribute", "groups", "value", "audit"),
                        Map.of("role", "SL_EDITOR", "attribute", "dept", "value", "data"),
                        Map.of("role", "SYSTEM_ADMIN", "attribute", "groups", "value", "audit")),
                "attributes", Map.of("groups", List.of("staff", "audit"), "dept", "sales"))));
        assertShape(PeopleApi.RoleIdpPreview.class, preview);
        assertThat(preview.path("lines")).extracting(l -> l.path("result").asText())
                .containsExactly("takes", "noMatch", "deploymentWide");
        assertThat(texts(preview.path("roles"))).containsExactly("AUDITOR");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_role_idp_mapping", Integer.class))
                .as("a preview saves nothing").isZero();
    }

    @Test
    void onlyAnAccessAdminSetsTheScreenCheckModeOneAccountAtATimeNeverOwnNeverFullForAnAdministrator() throws Exception {
        user("eve", "pw-eve-0a0a0a", 7L);
        for (String who : List.of("dana", "sam")) {
            assertThat(send(token(who), "/api/admin/users/eve/ui-probe", Map.of("mode", "READ_ONLY")).getStatus())
                    .as(who).isEqualTo(403);
        }
        String root = token("root");
        assertThat(send(root, "/api/admin/users/root/ui-probe", Map.of("mode", "READ_ONLY")).getStatus())
                .as("not their own account").isEqualTo(403);
        assertThat(send(root, "/api/admin/users/eve/ui-probe", Map.of("mode", "SOMETIMES")).getStatus()).isEqualTo(400);
        assertThat(send(root, "/api/admin/users/eve/ui-probe", Map.of()).getStatus()).isEqualTo(400);
        assertThat(send(root, "/api/admin/users/nobody/ui-probe", Map.of("mode", "FULL")).getStatus()).isEqualTo(404);
        assertThat(send(root, "/api/admin/users/sam/ui-probe", Map.of("mode", "FULL")).getStatus())
                .as("Full is refused for an administrator, whoever gave the role").isEqualTo(400);

        assertThat(body(read(root, "/api/admin/users")).path("items").get(1).path("uiProbe").asText())
                .as("a new account is Off").isEqualTo("OFF");
        MockHttpServletResponse made = send(root, "/api/admin/users/eve/ui-probe", Map.of("mode", "FULL"));
        assertThat(made.getStatus()).as(made.getContentAsString()).isEqualTo(200);
        assertThat(body(made).path("uiProbe").asText()).isEqualTo("FULL");
        assertThat(send(root, "/api/admin/users/sam/ui-probe", Map.of("mode", "READ_ONLY")).getStatus())
                .as("an administrator may be Read only").isEqualTo(200);
        assertThat(send(root, "/api/admin/users/eve/ui-probe", Map.of("mode", "full")).getStatus())
                .as("the same value changes nothing").isEqualTo(200);

        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'UI_PROBE_CHANGED'"
                + " AND target = 'user:eve'", String.class)).containsExactly("OFF:FULL");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'UI_PROBE_CHANGED'"
                + " AND target = 'user:sam'", String.class)).containsExactly("OFF:READ_ONLY");
    }

    @Test
    void grantingAnAdministratorRoleToAFullAccountDropsItToReadOnlyAtOnceWithALineOfItsOwn() throws Exception {
        user("eve", "pw-eve-0a0a0a", 7L);
        String root = token("root");
        assertThat(send(root, "/api/admin/users/eve/ui-probe", Map.of("mode", "FULL")).getStatus()).isEqualTo(200);

        assertThat(send(root, "/api/admin/users/eve/roles", Map.of("roles", List.of("AUDITOR"))).getStatus())
                .isEqualTo(200);
        assertThat(uiProbeOf("eve")).as("a role that is not an administrator keeps it").isEqualTo(2);

        assertThat(send(root, "/api/admin/users/eve/roles", Map.of("roles", List.of("SYSTEM_ADMIN"))).getStatus())
                .isEqualTo(200);
        assertThat(uiProbeOf("eve")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'UI_PROBE_CHANGED'"
                + " AND target = 'user:eve' ORDER BY logged_at, reason", String.class))
                .containsExactlyInAnyOrder("OFF:FULL", "FULL:READ_ONLY:roles");

        // The mode goes with the account: a deleted account recreated under the same id does not inherit it.
        assertThat(send(root, "/api/admin/users/eve/ui-probe", Map.of("mode", "READ_ONLY")).getStatus()).isEqualTo(200);
        assertThat(send(root, "/api/admin/users/eve/delete", null).getStatus()).isEqualTo(204);
        assertThat(uiProbeOf("eve")).isZero();
    }

    private int uiProbeOf(String id) {
        return jdbc.queryForObject("SELECT ui_probe_allowed FROM quvi_user WHERE user_id = ?", Integer.class,
                id);
    }

    // ===== 돕는 것 =====

    private void userIds(String type) {
        for (String table : List.of("quvi_user", "quvi_user_role")) {
            jdbc.execute("ALTER TABLE " + table + " ALTER COLUMN user_id SET DATA TYPE " + type);
        }
    }

    private int refusedAccessAdminGates(String actor) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'"
                + " AND target = 'role:ACCESS_ADMIN' AND actor = ? AND allowed = 0", Integer.class, actor);
    }

    private void user(String id, String password, Long universe) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, ?, 0, 0, 0)", id, hasher.hash(password), id,
                universe);
        // 사람은 Group 을 거쳐 Universe 에 닿는다 — 고른 Universe 에 닿는 Group 에 넣는다.
        if (universe != null) {
            GroupRows.reach(jdbc, id, universe);
        }
    }

    private void role(String user, String role) {
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'test', CURRENT_TIMESTAMP)",
                Ids.newLong(), user, role);
    }

    private void secondFactor(String user) {
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step)"
                + " VALUES (?, 'TOTP', 'sealed', 'ACTIVE', 0)", user);
        jdbc.update("INSERT INTO quvi_user_recovery_code (user_id, code_hash) VALUES (?, 'h')", user);
    }

    private int secondFactorRows(String user) {
        return jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM quvi_user_second_factor WHERE user_id = ?)"
                + " + (SELECT COUNT(*) FROM quvi_user_recovery_code WHERE user_id = ?)", Integer.class, user, user);
    }

    private String token(String who) throws Exception {
        String held = tokens.get(who);
        if (held == null) {
            String password = switch (who) {
                case "root" -> ROOT_PASSWORD;
                case "sam" -> SAM_PASSWORD;
                default -> DANA_PASSWORD;
            };
            held = "Bearer " + browserToken(signIn(who, password));
            tokens.put(who, held);
        }
        return held;
    }

    private Cookie signIn(String id, String password) throws Exception {
        MockHttpServletResponse r = postJson("/api/auth/login", Map.of("loginId", id, "password", password));
        assertThat(body(r).path("status").asText()).as(r.getContentAsString()).isEqualTo("signedIn");
        return r.getCookie(AuthCookies.LOGIN);
    }

    private String browserToken(Cookie session) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private MockHttpServletResponse read(String auth, String path) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, auth)).andReturn().getResponse();
    }

    private MockHttpServletResponse send(String auth, String path, Object body) throws Exception {
        var request = post(path).header(HttpHeaders.AUTHORIZATION, auth);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse postJson(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    // 실행을 시작한 그 사람에게 지금 찍는 토큰 — 그 순간의 계정을 싣는다.
    private String runToken(String userId) {
        assertThat(personRuns.startRun(userId)).isTrue();
        return accessTokens.mint(accounts.usable(userId).orElseThrow(), "https://quring.example",
                AccessTokens.QURING_CLIENT, Duration.ofMinutes(5)).token();
    }

    private static List<String> roles(String jwt) throws IOException {
        return texts(claims(jwt).path("quvi_roles"));
    }

    private static JsonNode claims(String jwt) throws IOException {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static List<String> ids(JsonNode items) {
        List<String> out = new ArrayList<>();
        items.forEach(n -> out.add(n.path("id").asText()));
        return out;
    }

    private static void assertShape(Class<?> type, JsonNode body) throws Exception {
        assertThat(JSON.readTree(JSON.writeValueAsString(JSON.treeToValue(body, type)))).isEqualTo(body);
    }
}
