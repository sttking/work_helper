package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginService;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.LoginStep;
import com.daquv.quviagent.account.MyAccount;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.AccountApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.screentext.ScreenTexts;
import com.daquv.quviagent.session.RoomPermissions;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.McpServerSetting;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.support.PublicAddresses;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 내 계정의 면 — 이름·비밀번호·2차 인증 해제와 복구 코드·내가 동의한 MCP 클라이언트. 사람은 로그인 세션 쿠키로만 안다: access
 * token 은 바깥 클라이언트도 받으니, 그 토큰으로 비밀번호·2차 인증·동의를 건드리지 못하게 이 면은 Bearer 를 보지 않는다.
 *
 * <p>계약: 쓰기는 모두 JSON 본문을 받는다 — 다른 사이트의 form 이 쿠키를 싣고 오는 길을 막는다.
 */
@RestController
class AccountController {

    static final String PATH = "/api/auth/account";
    private static final Pattern IPV4_LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final MyAccount account;
    private final LoginService login;
    private final Grants grants;
    private final Permissions permissions;
    private final SystemAdmins admins;
    private final ScreenTexts screenTexts;
    private final IssuerSettings issuer;
    private final McpServerSetting mcpServer;
    private final boolean secureCookie;

    AccountController(LoginSessions sessions, Accounts accounts, MyAccount account, LoginService login, Grants grants,
                      Permissions permissions, SystemAdmins admins, ScreenTexts screenTexts, IssuerSettings issuer,
                      McpServerSetting mcpServer,
                      @Value("${quvi.agent.login.secure-cookie:true}") boolean secureCookie) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.account = account;
        this.login = login;
        this.grants = grants;
        this.permissions = permissions;
        this.admins = admins;
        this.screenTexts = screenTexts;
        this.issuer = issuer;
        this.mcpServer = mcpServer;
        this.secureCookie = secureCookie;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(HttpServletRequest request) {
        String me = signedIn(request);
        MyAccount.Profile p = account.view(me);
        List<String> admin = new ArrayList<>();
        boolean systemAdmin = p.account().roles().contains(Role.SYSTEM_ADMIN);
        if (systemAdmin) {
            admin.add("signingKey.rotate");
        }
        if (admins.holds(me, SettingPermissions.WEB_SEARCH_CONFIGURE)) {
            admin.add("webSearch.configure");
        }
        if (admins.holds(me, SettingPermissions.CHAT_SURFACE_CONFIGURE)) {
            admin.add("chatSurfaces.configure");
        }
        if (admins.holds(me, SettingPermissions.CONVERSATION_RETENTION_CONFIGURE)) {
            admin.add("conversationRetention.configure");
        }
        if (admins.holds(me, SettingPermissions.ROOM_SETTINGS_CONFIGURE)) {
            admin.add("rooms.configure");
        }
        if (admins.holds(me, SettingPermissions.LLM_CONFIGURE)) {
            admin.add("llm.configure");
        }
        if (systemAdmin) {
            admin.add("idp.configure");
        }
        if (admins.holds(me, SettingPermissions.ORCHESTRATOR_ACCOUNT_MANAGE)) {
            admin.add("claudeAccounts.manage");
        }
        if (admins.holds(me, SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE)) {
            admin.add("orchestratorAdapters.configure");
        }
        if (systemAdmin) {
            admin.add("branding.configure");
            admin.add("sandboxProfiles.configure");
        }
        if (p.account().roles().contains(Role.ACCESS_ADMIN)) {
            admin.add("permissions.read");
        }
        if (screenTexts.mayEdit(me)) {
            admin.add("screenText.configure");
        }
        if (permissions.holds(me, McpServerPermissions.MCP_SERVER_REGISTER)) {
            admin.add("mcpServers.manage");
        }
        if (permissions.holds(me, RoomPermissions.NOTICE_ROOM_MANAGE)) {
            admin.add("noticeRooms.manage");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AccountApi.MyAccount(p.account().userId(), p.account().name(), p.passwordSignIn(),
                        new AccountApi.AuthenticatorStatus(p.secondFactor().enabled(),
                                p.secondFactor().requiredByPolicy(), p.secondFactor().recoveryCodesLeft()),
                        admin, p.account().universeIds(), p.account().universeId()));
    }

    /** 대화가 Universe 를 고르지 않았을 때 설 Universe — 그 사람의 Universe 가운데 하나여야 한다(PID-I30). */
    @PostMapping(path = PATH + "/default-universe", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> defaultUniverse(HttpServletRequest request, @RequestBody AccountApi.DefaultUniverseRequest body) {
        account.chooseDefaultUniverse(signedIn(request), body.universeId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = PATH + "/name", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> rename(HttpServletRequest request, @RequestBody AccountApi.NameRequest body) {
        account.rename(signedIn(request), body.name());
        return ResponseEntity.noContent().build();
    }

    /** 바뀌면 이 계정의 다른 세션과 grant 가 모두 끊기고, 이 브라우저에는 새 세션 쿠키가 선다. */
    @PostMapping(path = PATH + "/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changePassword(HttpServletRequest request, @RequestBody AccountApi.PasswordChangeRequest body) {
        LoginStep step = login.changeOwnPassword(signedIn(request), body.currentPassword(), body.password());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, AuthCookies.login(step.sessionCookie(), secureCookie)).build();
    }

    @PostMapping(path = PATH + "/second-factor/disable", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> disableSecondFactor(HttpServletRequest request,
                                          @RequestBody AccountApi.CurrentCodeRequest body) {
        account.disableSecondFactor(signedIn(request), body.code());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = PATH + "/second-factor/recovery-codes", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> recoveryCodes(HttpServletRequest request, @RequestBody AccountApi.CurrentCodeRequest body) {
        List<String> codes = account.replaceRecoveryCodes(signedIn(request), body.code());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AccountApi.RecoveryCodes(codes));
    }

    @GetMapping(PATH + "/clients")
    ResponseEntity<?> clients(HttpServletRequest request) {
        List<AccountApi.ConnectedClient> out = grants.connectedOf(signedIn(request)).stream()
                .map(g -> new AccountApi.ConnectedClient(g.grantId(), g.clientName(), epochMs(g.createdAt()),
                        epochMs(g.lastUsedAt())))
                .toList();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AccountApi.ConnectedClientList(out));
    }

    /** 거둔 동의의 refresh token 은 다음에 내밀 때 거절된다. 이미 받은 access token 은 제 수명까지 산다. */
    @PostMapping(path = PATH + "/clients/{id}/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> revoke(HttpServletRequest request, @PathVariable("id") String id) {
        if (!grants.revokeOwn(signedIn(request), id)) {
            return error(HttpStatus.NOT_FOUND, "account.clientNotFound", "no such connected client");
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * 밖의 MCP client 에 줄 주소 — 발급자가 토큰의 audience 로 아는 것과 같다. 브라우저 주소창에서 만들지 않는다: VPN·내부 주소로
     * 들어온 사람의 주소창은 밖의 client 가 닿는 주소가 아니고, 토큰은 발급자가 아는 주소에만 낸다.
     */
    @GetMapping(PATH + "/mcp-connection")
    ResponseEntity<?> mcpConnection(HttpServletRequest request) {
        signedIn(request);
        String itself = IssuerSettings.normalize(issuer.issuer());
        String own = IssuerSettings.normalize(issuer.endpoint(IssuerSettings.MCP_PATH));
        boolean open = mcpServer.open();
        // 데이터에 묻는 주소가 앞이다 — quring 을 운영하는 주소는 찾는 사람만 쓴다.
        List<AccountApi.McpSurface> surfaces = issuer.resources().stream()
                .filter(r -> !r.equals(itself) && (open || !r.equals(own)))
                .sorted(Comparator.comparing((String r) -> r.equals(own)).thenComparing(Comparator.naturalOrder()))
                .map(r -> new AccountApi.McpSurface(r, reachableFromInternet(r))).toList();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AccountApi.McpConnection(surfaces));
    }

    /**
     * 인터넷 너머에서 붙는 client(그 회사 서버가 대신 접속하는 Claude 앱의 커넥터 같은 것)가 닿을 수 있는 주소인가 — https 이고
     * host 가 사설·loopback 이 아닌 이름이나 공인 IP 일 때만 참이다.
     */
    // 이름은 풀지 않는다 — DNS 를 물으면 이 읽기가 배포의 DNS 에 묶이고 느려진다. 사설 이름이 공인 주소로 풀리는 배포는 경고를 못
    // 받을 뿐이고, 공인 이름이 사내에서만 열리는 배포도 같다: 이 값은 "확실히 안 닿는다" 만 말한다.
    static boolean reachableFromInternet(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || host.isBlank()) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        boolean ipv6 = host.startsWith("[");
        if (ipv6 || IPV4_LITERAL.matcher(host).matches()) {
            try {
                return PublicAddresses.isPublic(InetAddress.getByName(ipv6 ? host.substring(1, host.length() - 1) : host));
            } catch (UnknownHostException e) {
                return false; // literal 이라 이름 풀이가 일어나지 않는다
            }
        }
        return host.contains(".") && !host.equals("localhost") && !host.endsWith(".localhost")
                && !host.endsWith(".local") && !host.endsWith(".internal") && !host.endsWith(".lan");
    }

    private String signedIn(HttpServletRequest request) {
        Optional<String> userId = sessions.resolve(AuthCookies.read(request, AuthCookies.LOGIN))
                .filter(id -> accounts.usable(id).isPresent());
        return userId.orElseThrow(() -> new AuthRejected(AuthRejected.NOT_SIGNED_IN, 401, "sign in first"));
    }

    private static Long epochMs(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    @ExceptionHandler(AuthRejected.class)
    ResponseEntity<ErrorEnvelope> rejected(AuthRejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "body is not valid JSON");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
