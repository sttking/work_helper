package com.daquv.quviagent.mcpregistry;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Optional;
import java.util.TreeSet;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpEndpoints;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.oauth.OAuthClientRegistration;
import com.daquv.quviagent.permission.McpServerRegistrations;
import com.daquv.quviagent.permission.PermissionCatalog;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.toolscreen.ToolScreenStore;

/**
 * quring 에 등록한 MCP Server — 배포 전체의 것이고, 모든 대화와 앱이 붙는 서버는 이 목록뿐이다. quvi-data 도 한 항목이다. 이름은
 * 앱이 manifest 에 쓰는 이름이자 서버가 낸 도구 이름의 머리다.
 *
 * <p>불변식: 키·토큰·동의를 두지 않는다 — 서버를 부르는 토큰은 그 사람의 것이다(서버가 quring 을 인가 서버로 믿으면 quring 이 부를 때마다
 * 새로 찍고, 아니면 그 사람이 서버의 인가 서버에서 동의한 grant). 그래서 등록이 배포 전체의 것이어도 한 호출이 할 수 있는 것은 그 사람의
 * 것이다.
 *
 * <p>불변식: 서버는 스스로 보호 자원임을 밝힌 것만 선다(RFC 9728) — 그 메타데이터가 이 주소를 자원으로 말해야 한다. 이 quring 을 인가
 * 서버로 말하는 서버가 알린 scope 는 서버의 말 그대로 두고, 그 서버의 등록 이름 아래 Permission 이 된다({@link ServerScopes}).
 */
@Service
public class McpServers {

    static final int ADDRESS_MAX = 1000;
    private static final String REGISTER = "register";
    private static final String REMOVE = "remove";
    private static final String EDIT = "edit";
    private static final int SCOPES_MAX = 64;

    /** 받지 않는다 — {@code status} 는 화면에 줄 HTTP 상태. */
    public static final class Refused extends RuntimeException {
        private final int status;
        private final String code;

        Refused(int status, String code, String message) {
            super(message, null, false, false);
            this.status = status;
            this.code = code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    private final QuringMcpServerRepository repository;
    private final QuringMcpServerScopeRepository scopes;
    private final QuringMcpServerCredentialRepository credentials;
    private final ToolScreenStore toolScreens;
    private final AtRestCipher cipher;
    private final McpServerRegistrations registrations;
    private final Permissions permissions;
    private final PermissionCatalog catalog;
    private final ProtectedResources resources;
    private final McpServerProbes probes;
    private final ObjectProvider<IssuerSettings> issuer;
    private final PlatformTransactionManager transactions;
    private final AuditLog audit;
    private final Clock clock;

    McpServers(QuringMcpServerRepository repository, QuringMcpServerScopeRepository scopes,
               QuringMcpServerCredentialRepository credentials, ToolScreenStore toolScreens, AtRestCipher cipher,
               McpServerRegistrations registrations, Permissions permissions, PermissionCatalog catalog,
               ProtectedResources resources, McpServerProbes probes, ObjectProvider<IssuerSettings> issuer,
               PlatformTransactionManager transactions, AuditLog audit) {
        this.repository = repository;
        this.scopes = scopes;
        this.credentials = credentials;
        this.toolScreens = toolScreens;
        this.cipher = cipher;
        this.registrations = registrations;
        this.permissions = permissions;
        this.catalog = catalog;
        this.resources = resources;
        this.probes = probes;
        this.issuer = issuer;
        this.transactions = transactions;
        this.audit = audit;
        this.clock = Clock.systemUTC();
    }

    /** @param state ok | unreached | http | malformed — 서버의 메타데이터를 읽는 데서 어디까지 갔는가. viaPc 면 quring 이 읽지 않는 서버다 */
    public record Reach(String name, String state) {
    }

    /** 등록한 서버마다 닿는지 — 서버가 스스로 밝힌 메타데이터를 읽어 본다(등록 전 점검의 reach 단계와 같다). 아무것도 바꾸지 않는다. */
    public List<Reach> reach() {
        return repository.findAllByOrderByNameAsc().stream().map(s -> {
            if (s.reachedViaPc()) {
                return new Reach(s.getName(), "viaPc");
            }
            try {
                resources.readFrom(McpEndpoints.uris(s.getAddress()), null);
                return new Reach(s.getName(), "ok");
            } catch (ProtectedResources.Unreadable e) {
                return new Reach(s.getName(), e.stage().name().toLowerCase(Locale.ROOT));
            } catch (RuntimeException e) {
                return new Reach(s.getName(), "unreached");
            }
        }).toList();
    }

    /** 등록한 서버 모두 — 이름순이고, 부를 때마다 읽는다. 이 버전이 모르는 인증 방식의 서버는 빠진다. */
    public List<McpServer> attachable() {
        return repository.findAllByOrderByNameAsc().stream().filter(s -> s.authModeEnum() != McpAuthMode.UNREAD)
                .map(McpServers::server).toList();
    }

    /**
     * 그 순간 그 사람이 가진, 그 서버가 알린 scope — 호출마다 새로 읽는다. 서버가 알리지 않은 이름은 어느 Custom Role 에 묶여 있어도
     * 싣지 않는다.
     */
    public Set<String> scopesHeld(String userId, String name) {
        Set<String> held = new TreeSet<>();
        for (QuringMcpServerScope s : scopes.findAllByServerNameOrderByScopeCdAsc(name)) {
            try {
                if (permissions.holds(userId, ServerScopes.permission(name, s.getScopeCd()))) {
                    held.add(s.getScopeCd());
                }
            } catch (IllegalArgumentException e) {
                // 읽는 사이에 서버가 빠졌다 — 선언이 없으면 아무것도 열지 않는다(PID-I14).
            }
        }
        return held;
    }

    /** @throws Refused 그 권한이 없다 — 거절은 감사에 남는다 */
    public List<McpServersApi.McpServer> list(String userId) {
        holder(userId);
        return repository.findAllByOrderByNameAsc().stream().map(this::view).toList();
    }

    /** @throws Refused 권한·주소(감사에 남는다)·이름이 받을 수 없거나, 그 이름이 이미 있다 */
    public McpServersApi.McpServer register(String userId, String name, String address, boolean asksBeforeWrites) {
        return register(userId, new McpServersApi.McpServerInput(name, address, asksBeforeWrites));
    }

    /**
     * 대화에서 등록한다 — quring 이 닿지 못한 서버는 {@code route} 로 읽고, PC 를 거쳐야 닿는 서버로 적는다.
     *
     * @throws Refused {@link #register(String, McpServersApi.McpServerInput)} 와 같다
     */
    public McpServersApi.McpServer registerFrom(PcRoute route, String userId, String name, String address, boolean asksBeforeWrites) {
        return register(userId, new McpServersApi.McpServerInput(name, address, asksBeforeWrites), route, null, null);
    }

    /** 대화에서 미리 등록한 client 와 함께 등록한다 — {@code route} 는 위와 같다. */
    public McpServersApi.McpServer registerFrom(PcRoute route, String userId, McpServersApi.McpServerInput input) {
        return register(userId, input, route, null, null);
    }

    /** {@code host}·{@code callId} — client 의 비밀을 암호화된 채 읽어 온 원격 서버와 그 명령의 호출. */
    public McpServersApi.McpServer registerFrom(PcRoute route, String userId, McpServersApi.McpServerInput input,
                                                String host, String callId) {
        return register(userId, input, route, host, callId);
    }

    /** @throws Refused 권한·주소(감사에 남는다)·이름·인증 설정이 받을 수 없거나, 그 이름이 이미 있다 */
    public McpServersApi.McpServer register(String userId, McpServersApi.McpServerInput input) {
        return register(userId, input, null, null, null);
    }

    private McpServersApi.McpServer register(String userId, McpServersApi.McpServerInput input, PcRoute route, String host,
                                             String callId) {
        if (input == null) {
            throw new Refused(400, "request.invalid", "registration body is required");
        }
        try {
            registrations.admit(userId, input.address());
        } catch (McpServerRegistrations.Refused e) {
            throw McpServerRegistrations.NOT_HELD.equals(e.reason())
                    ? new Refused(403, "auth.forbidden", e.getMessage())
                    : new Refused(400, e.blocked().code(), e.getMessage());
        }
        QuringMcpServer saved = store(userId, input, route);
        record(userId, input.name(), host == null ? REGISTER : REGISTER + ":secret:from:" + host, callId);
        return view(saved);
    }

    /**
     * 첫 기동이 옛 quvi 의 등록 한 줄을 옮긴다 — 사람이 아니라 권한을 보지 않고, 금지 주소와 이름·메타데이터는 사람의 등록과 같이 본다.
     * 감사는 남기지 않는다: 부르는 쪽이 옮긴 개수를 한 줄로 남긴다.
     *
     * @throws Refused 받을 수 없는 주소·이름이거나 이미 있거나 서버가 스스로 밝히지 않는다
     */
    public void registerEarlier(String actor, String name, String address, boolean asksBeforeWrites) {
        McpServerRegistrations.Blocked blocked = registrations.blockedAmong(address).orElse(null);
        if (blocked != null) {
            throw new Refused(400, blocked.code(), blocked.message());
        }
        store(actor, name, address, asksBeforeWrites);
    }

    private QuringMcpServer store(String registeredBy, String name, String address, boolean asksBeforeWrites) {
        return store(registeredBy, new McpServersApi.McpServerInput(name, address, asksBeforeWrites), null);
    }

    private QuringMcpServer store(String registeredBy, McpServersApi.McpServerInput input, PcRoute route) {
        String name = input.name();
        checkName(name);
        String stripped = input.address().strip();
        if (stripped.length() > ADDRESS_MAX) {
            throw new Refused(400, "request.invalid", "the address is longer than " + ADDRESS_MAX + " characters");
        }
        if (sameAddressRegistered(stripped)) {
            throw new Refused(409, "mcpServer.addressTaken", "an MCP Server is already registered at that address");
        }
        McpAuthMode authMode = parseAuthMode(input.authMode());
        String headerName = cleanHeaderName(authMode, input.authHeaderName());
        String headerPrefix = cleanOptional(input.authHeaderPrefix(), 64);
        String oauthClientId = cleanOptional(input.oauthClientId(), 512);
        String oauthTokenUrl = cleanOptional(input.oauthTokenUrl(), ADDRESS_MAX);
        String oauthScope = cleanOptional(input.oauthScope(), 512);
        String secretEnc = sealAuthSecret(authMode, input.authSecret());
        validateAuthFields(authMode, secretEnc, oauthClientId, oauthTokenUrl);

        Declared declared = authMode == McpAuthMode.OAUTH
                ? declare(name, McpEndpoints.uris(stripped), route)
                : new Declared(false, Set.of(), false);
        try {
            return new TransactionTemplate(transactions).execute(status -> {
                QuringMcpServer server = repository.saveAndFlush(QuringMcpServer.builder().name(name)
                        .address(stripped).asksBeforeWrites(Boolean.TRUE.equals(input.asksBeforeWrites()))
                        .quringIssued(declared.quringIssued()).reachedViaPc(declared.viaPc())
                        .authMode(authMode.name()).authHeaderName(headerName).authHeaderPrefix(headerPrefix)
                        .authSecretEnc(secretEnc).oauthClientId(oauthClientId).oauthTokenUrl(oauthTokenUrl)
                        .oauthScope(oauthScope)
                        .registeredBy(registeredBy).registeredAt(LocalDateTime.ofInstant(
                                Instant.now(clock).truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC)).build());
                if (!declared.scopes().isEmpty()) {
                    scopes.saveAll(declared.scopes().stream()
                            .map(scope -> QuringMcpServerScope.builder().serverName(name).scopeCd(scope).build())
                            .toList());
                }
                return server;
            });
        } catch (DataIntegrityViolationException e) {
            throw new Refused(409, "mcpServer.nameTaken", "an MCP Server is already registered as " + name);
        }
    }

    private static McpAuthMode parseAuthMode(String raw) {
        try {
            return McpAuthMode.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new Refused(400, "request.invalid", e.getMessage());
        }
    }

    private static String cleanHeaderName(McpAuthMode mode, String raw) {
        if (mode != McpAuthMode.SHARED_HEADER && mode != McpAuthMode.PERSONAL_KEY) {
            return null;
        }
        String value = raw == null || raw.isBlank() ? "Authorization" : raw.strip();
        if (value.length() > 128 || value.contains(":") || value.contains("\r") || value.contains("\n")) {
            throw new Refused(400, "request.invalid", "invalid authHeaderName");
        }
        return value;
    }

    private static String cleanOptional(String raw, int max) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.strip();
        if (v.length() > max) {
            throw new Refused(400, "request.invalid", "field exceeds max length " + max);
        }
        return v;
    }

    private String sealAuthSecret(McpAuthMode mode, String secret) {
        if (secret == null || secret.isBlank()) {
            return null;
        }
        if (mode == McpAuthMode.NONE || mode == McpAuthMode.PERSONAL_KEY) {
            return null;
        }
        return cipher.seal(secret.strip());
    }

    private static void validateAuthFields(McpAuthMode mode, String secretEnc, String clientId, String tokenUrl) {
        if (mode == McpAuthMode.SHARED_HEADER && secretEnc == null) {
            throw new Refused(400, "request.invalid", "SHARED_HEADER requires authSecret");
        }
        if (mode == McpAuthMode.SERVICE_TOKEN) {
            if (tokenUrl == null || clientId == null) {
                throw new Refused(400, "request.invalid", "SERVICE_TOKEN requires oauthTokenUrl and oauthClientId");
            }
        }
    }

    /** @throws Refused 등록 이름이 될 수 없거나 이미 있다 */
    public void checkName(String name) {
        if (name == null || !AttachedServers.NAME.matcher(name).matches() || catalog.declaresComponent(name)) {
            throw new Refused(400, "mcpServer.nameInvalid", "a name is 1-32 lowercase letters, digits or '-', starting"
                    + " and ending with a letter or digit, and is not the name of a component of this deployment");
        }
        if (repository.findById(name).isPresent()) {
            throw new Refused(409, "mcpServer.nameTaken", "an MCP Server is already registered as " + name);
        }
    }

    /** @throws Refused 그 권한이 없다 — 거절은 감사에 남는다 */
    public McpServersApi.McpServerProbe probe(String userId, String address) {
        return probes.probe(userId, address);
    }

    /** @throws Refused 그 권한이 없다 — 거절은 감사에 남는다 */
    public McpServersApi.McpServerProbe probe(String userId, String address, String authMode) {
        return probes.probe(userId, address, authMode);
    }

    /**
     * 대화에서 읽어 본다 — quring 이 닿지 못한 서버는 {@code route} 로 다시 읽는다.
     *
     * @throws Refused 그 권한이 없다 — 거절은 감사에 남는다
     */
    public McpServersApi.McpServerProbe probeFrom(PcRoute route, String userId, String address) {
        return probes.probe(userId, address, null, route);
    }

    /** 그 사람이 지금 등록할 수 있는가 — 읽기만 하고 감사에 남기지 않는다. 대화가 도구를 내놓을지 가를 때 쓴다. */
    public boolean mayRegister(String userId) {
        return permissions.holds(userId, McpServerPermissions.MCP_SERVER_REGISTER);
    }

    /** 서버가 밝힌 것 — {@code quringIssued} 면 이 quring 을 인가 서버로 믿고 {@code scopes} 를 알렸다. */
    private record Declared(boolean quringIssued, Set<String> scopes, boolean viaPc) {
    }

    // MCP 인증 규격의 client 가 하는 대로 서버가 스스로 밝힌 보호 자원 메타데이터(RFC 9728)를 읽는다 — 그 서버가 이 quring 을 인가
    // 서버로 쓰는지는 부를 때가 아니라 등록할 때 안다. 믿지 않는 서버는 사람이 그 서버의 인가 서버에서 동의한 grant 로 부른다.
    private Declared declare(String name, List<URI> listed, PcRoute route) {
        ProtectedResources.Found found;
        try {
            found = resources.readFrom(listed, route);
        } catch (ProtectedResources.Unreadable e) {
            throw e.stage() == ProtectedResources.Stage.UNREACHED
                    ? new Refused(400, "mcpServer.unreached", "the server could not be reached: " + e.detail())
                    : new Refused(400, "mcpServer.metadataUnreadable", "the server's protected resource metadata could"
                            + " not be read: " + e.detail());
        }
        ProtectedResources.Metadata metadata = found.metadata();
        Optional<String> other = found.otherResource(listed.get(0));
        if (other.isPresent()) {
            throw new Refused(400, "mcpServer.resourceMismatch", "the metadata names another resource than the"
                    + (listed.size() == 1 ? "" : " first listed") + " address: " + other.get());
        }
        IssuerSettings quring = issuer.getIfAvailable();
        if (quring == null || metadata.authorizationServers().stream()
                .noneMatch(a -> sameResource(a, quring.issuer()))) {
            return new Declared(false, Set.of(), found.viaPc());
        }
        Set<String> declared = new LinkedHashSet<>(metadata.scopesSupported());
        if (declared.size() > SCOPES_MAX) {
            throw new Refused(400, "mcpServer.scopeInvalid", "the server declares more than " + SCOPES_MAX + " scopes");
        }
        Set<String> permissions = new LinkedHashSet<>();
        for (String scope : declared) {
            String permission;
            try {
                permission = ServerScopes.isToken(scope) ? ServerScopes.permission(name, scope) : null;
            } catch (IllegalArgumentException e) {
                permission = null;
            }
            // 두 scope 가 한 Permission 이 되면 한쪽을 따로 줄 수 없다.
            if (permission == null || !permissions.add(permission)) {
                throw new Refused(400, "mcpServer.scopeInvalid", "a scope is a word of up to " + ServerScopes.SCOPE_MAX
                        + " printable characters without a space that names one Permission of its own: " + scope);
            }
        }
        return new Declared(true, declared, found.viaPc());
    }

    // 끝의 / 와 scheme·host 의 대소문자는 같은 주소로 본다.
    static boolean sameResource(String a, String b) {
        return normalize(a) != null && normalize(a).equals(normalize(b));
    }

    private static String normalize(String url) {
        try {
            URI u = URI.create(url.strip());
            if (u.getScheme() == null || u.getHost() == null) {
                return null;
            }
            String path = u.getPath() == null ? "" : u.getPath().replaceAll("/+$", "");
            return u.getScheme().toLowerCase(Locale.ROOT) + "://" + u.getHost().toLowerCase(Locale.ROOT)
                    + (u.getPort() == -1 ? "" : ":" + u.getPort()) + path;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 도구 이름의 머리와 Permission 을 바꾸지 않는 칸만 고친다 — 쓰기 전에 묻는지. 주소·이름·scope 가 바뀌는 것은 빼고 다시 넣는다.
     *
     * @throws Refused 그 권한이 없거나(감사에 남는다) 그 이름이 없다
     */
    @Transactional
    public McpServersApi.McpServer edit(String userId, String name, Boolean asksBeforeWrites) {
        holder(userId);
        if (name == null || repository.findById(name).isEmpty()) {
            throw new Refused(404, "mcpServer.notFound", "no MCP Server is registered as " + name);
        }
        if (asksBeforeWrites != null) {
            repository.updateAsksBeforeWrites(name, asksBeforeWrites ? 1 : 0);
            record(userId, name, EDIT);
        }
        return view(repository.findById(name).orElseThrow());
    }

    /** @throws Refused 그 권한이 없거나(감사에 남는다) 그 이름이 없다 */
    @Transactional
    public void remove(String userId, String name) {
        holder(userId);
        if (name == null || repository.deleteByName(name) == 0) {
            throw new Refused(404, "mcpServer.notFound", "no MCP Server is registered as " + name);
        }
        scopes.deleteByServerName(name);
        credentials.deleteByServerName(name);
        toolScreens.purge(name);
        record(userId, name, REMOVE);
    }

    /** 등록의 식별자 — 여럿을 적은 주소면 첫 서버다. */
    private static String identity(QuringMcpServer s) {
        return McpEndpoints.parse(s.getAddress()).get(0);
    }

    /** 두 주소 칸에 같은 서버가 있는가 — 한 서버가 두 이름으로 붙으면 대화가 그 도구를 두 번 만난다. */
    static boolean sharesServer(String a, String b) {
        return McpEndpoints.parse(a).stream().anyMatch(x -> McpEndpoints.parse(b).stream().anyMatch(y -> sameResource(x, y)));
    }

    /** 그 식별자로 등록된 서버의 이름. */
    Optional<String> nameAt(String address) {
        return repository.findAllByOrderByNameAsc().stream().filter(s -> sameResource(identity(s), address))
                .map(QuringMcpServer::getName).findFirst();
    }

    private boolean sameAddressRegistered(String address) {
        return repository.findAllByOrderByNameAsc().stream().anyMatch(s -> sharesServer(s.getAddress(), address));
    }

    /** 식별자 하나로 등록된 서버의 주소 칸에 적은 서버 모두 — 등록되지 않은 주소면 그것 하나다. */
    List<URI> listedAt(String address) {
        return repository.findAllByOrderByNameAsc().stream().filter(s -> sameResource(identity(s), address)).findFirst()
                .map(s -> McpEndpoints.uris(s.getAddress())).orElseGet(() -> List.of(URI.create(address)));
    }

    private void holder(String userId) {
        if (!permissions.admit(userId, McpServerPermissions.MCP_SERVER_REGISTER)) {
            throw new Refused(403, "auth.forbidden", "MCP Servers need their permission");
        }
    }

    // 주소는 싣지 않는다 — 누가 어느 이름을 더하고 뺐는지만 남는다. 주소는 목록이 든다.
    private void record(String userId, String name, String kind) {
        record(userId, name, kind, null);
    }

    private void record(String userId, String name, String kind, String callId) {
        audit.record(new AuditEntry(Instant.now(clock), null, null, userId, AuditEntry.Action.MCP_SERVER_CHANGED,
                "mcp-server:" + name, null, kind, null, null, null, null, callId));
    }

    private static McpServer server(QuringMcpServer s) {
        List<URI> listed = McpEndpoints.uris(s.getAddress());
        return new McpServer(s.getName(), listed.get(0), s.asksBeforeWrites(), s.quringIssued(),
                s.authModeEnum(), s.getAuthHeaderName(), s.getAuthHeaderPrefix(), s.reachedViaPc(), listed);
    }

    private McpServersApi.McpServer view(QuringMcpServer s) {
        return new McpServersApi.McpServer(s.getName(), s.getAddress(), s.asksBeforeWrites(), s.quringIssued(),
                s.getRegisteredBy(),
                s.getRegisteredAt().toInstant(ZoneOffset.UTC).toString(),
                s.getAuthMode(), s.getAuthHeaderName(), s.getAuthHeaderPrefix(),
                s.getOauthClientId(), s.getOauthTokenUrl(), s.getOauthScope(),
                s.getAuthSecretEnc() != null && !s.getAuthSecretEnc().isBlank(), s.reachedViaPc(),
                toolScreens.count(s.getName()));
    }

    // ===== 개인별 API Key 관리 (PERSONAL_KEY 모드) =====

    public List<McpServersApi.PersonalCredentialSummary> listMyCredentials(String userId) {
        return credentials.findByUserIdOrderByServerNameAsc(userId).stream()
                .map(c -> new McpServersApi.PersonalCredentialSummary(c.getServerName(),
                        c.getUpdatedAt().toInstant(ZoneOffset.UTC).toString()))
                .toList();
    }

    @Transactional
    public McpServersApi.PersonalCredentialSummary saveMyCredential(String userId, String serverName, String secret) {
        QuringMcpServer server = repository.findById(serverName == null ? "" : serverName)
                .orElseThrow(() -> new Refused(404, "mcpServer.notFound", "no MCP Server is registered as " + serverName));
        if (server.authModeEnum() != McpAuthMode.PERSONAL_KEY) {
            throw new Refused(400, "mcpServer.notPersonalKey",
                    "MCP Server " + serverName + " does not use PERSONAL_KEY authentication");
        }
        if (secret == null || secret.isBlank()) {
            throw new Refused(400, "request.invalid", "secret is required");
        }
        LocalDateTime now = LocalDateTime.ofInstant(Instant.now(clock).truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
        String sealed = cipher.seal(secret.strip());
        QuringMcpServerCredential row = credentials.findByServerNameAndUserId(serverName, userId)
                .map(existing -> {
                    existing.updateSecret(sealed, now);
                    return existing;
                })
                .orElseGet(() -> new QuringMcpServerCredential(serverName, userId, sealed, now));
        credentials.save(row);
        connection(userId, serverName, "connect");
        return new McpServersApi.PersonalCredentialSummary(serverName, now.toInstant(ZoneOffset.UTC).toString());
    }

    @Transactional
    public void deleteMyCredential(String userId, String serverName) {
        deleteCredential(userId, userId, serverName);
    }

    /** @param by 지운 사람 — 그 사람 자신이거나 사람을 관리하는 사람. 줄의 행위자이고, 남이 지웠으면 줄이 누구의 것인지도 든다 */
    @Transactional
    public boolean deleteCredential(String by, String userId, String serverName) {
        if (credentials.deleteByServerNameAndUserId(serverName, userId) == 0) {
            return false;
        }
        connection(by, serverName, by.equals(userId) ? "disconnect" : "disconnect:" + userId);
        return true;
    }

    // 키도 키의 앞부분도 싣지 않는다.
    private void connection(String userId, String serverName, String what) {
        audit.record(new AuditEntry(Instant.now(clock), null, null, userId, AuditEntry.Action.MCP_CONNECTION_CHANGED,
                "mcp-server:" + serverName, null, what, null, null));
    }

    // ===== 호출부 인증 조회 (내부용 — 비밀 원문은 밖으로 내지 않는다) =====

    record ServerAuthConfig(McpAuthMode authMode, String headerName, String headerPrefix,
                            String secret, String oauthClientId, String oauthTokenUrl, String oauthScope) {
    }

    Optional<ServerAuthConfig> authConfig(String serverName) {
        return repository.findById(serverName).map(row -> new ServerAuthConfig(
                row.authModeEnum(),
                row.getAuthHeaderName(),
                row.getAuthHeaderPrefix(),
                row.getAuthSecretEnc() == null ? null : cipher.open(row.getAuthSecretEnc()),
                row.getOauthClientId(),
                row.getOauthTokenUrl(),
                row.getOauthScope()));
    }

    Optional<String> personalSecret(String serverName, String userId) {
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return credentials.findByServerNameAndUserId(serverName, userId)
                .map(c -> cipher.open(c.getSecretEnc()));
    }

    Optional<OAuthClientRegistration> preRegisteredOAuth(String serverUrl) {
        return repository.findAllByOrderByNameAsc().stream()
                .filter(s -> s.authModeEnum() == McpAuthMode.OAUTH && sameResource(identity(s), serverUrl))
                .filter(s -> s.getOauthClientId() != null && !s.getOauthClientId().isBlank())
                .findFirst()
                .map(s -> new OAuthClientRegistration(
                        s.getOauthClientId(),
                        s.getAuthSecretEnc() == null ? null : cipher.open(s.getAuthSecretEnc()),
                        s.getOauthScope()));
    }
}
