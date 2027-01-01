package com.daquv.quviagent.mcpregistry;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.mcp.RejectableToken;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.permission.McpServerRegistrations;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PersonalMcpServerSetting;

/**
 * 사람이 자기 대화에만 쓰려고 스스로 등록한 MCP Server. 등록에 권한은 필요 없고, 배포의 설정과 Group 이 닫을 수 있다 — 닫히면 이미 등록한 것도
 * 붙지 않는다. 등록부({@link McpServers})와 섞이지 않는다: 등록부의 읽기에는 하나도 서지 않는다.
 *
 * <p>불변식: 이 서버와 그 인가 서버로 가는 요청은 모두 {@link PersonalRoutes} 의 길로 간다. 키는 봉인해 두고 어느 읽기·감사에도 싣지 않는다.
 */
public class PersonalMcpServers implements PersonalServers, AccountDeletions {

    public static final int MAX_PER_PERSON = 20;
    private static final int ADDRESS_MAX = 500;
    // 봉인하면 길어진다 — 4000 자 칸에 든다.
    private static final int KEY_MAX = 2_500;
    // my_ 를 붙여도 등록부의 이름과 같은 길이(32자)에 든다.
    private static final Pattern NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,27}[a-z0-9])?");
    private static final Pattern PRINTABLE = Pattern.compile("[\\x21-\\x7e]+");
    private static final String BEARER = "Bearer ";

    /** 등록하지 않는다 — 글은 영어 한두 문장이고 비밀이 없다. */
    public static final class Refused extends RuntimeException {
        Refused(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * 그 사람의 등록 하나.
     *
     * @param name      {@code my_} 가 붙은 이름
     * @param connected 지금 부를 수 있는가 — 동의가 필요한 서버면 동의했을 때만
     * @param closed    배포의 설정이 이 주소를 닫은 까닭, 영어 한 문장. 닫히지 않았으면 null
     */
    public record Mine(String name, URI address, McpAuthMode signIn, boolean connected, String closed, String account,
                       Instant registeredAt, Instant updatedAt) {
    }

    private final QuringPersonalMcpServerRepository repository;
    private final McpServers shared;
    private final McpOAuthService grants;
    private final ProtectedResources resources;
    private final PersonalRoutes routes;
    private final PersonalMcpServerSetting setting;
    private final Memberships memberships;
    private final AtRestCipher cipher;
    private final ObjectProvider<IssuerSettings> issuer;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final Clock clock = Clock.systemUTC();

    PersonalMcpServers(QuringPersonalMcpServerRepository repository, McpServers shared, McpOAuthService grants,
                       ProtectedResources resources, PersonalRoutes routes, PersonalMcpServerSetting setting,
                       Memberships memberships, AtRestCipher cipher, ObjectProvider<IssuerSettings> issuer, AuditLog audit,
                       PlatformTransactionManager transactions) {
        this.repository = repository;
        this.shared = shared;
        this.grants = grants;
        this.resources = resources;
        this.routes = routes;
        this.setting = setting;
        this.memberships = memberships;
        this.cipher = cipher;
        this.issuer = issuer;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactions);
    }

    // ===== 대화에 붙는 것 =====

    @Override
    public List<Attached> of(String person) {
        return open(person).stream().filter(this::callable)
                .map(s -> new Attached(server(s), tokenOf(s), routes.of(person))).toList();
    }

    /** 그 사람이 동의로 붙는 것, 아직 동의하지 않은 것까지. 닫힌 것은 없다. */
    List<McpServer> byConsent(String person) {
        return open(person).stream().filter(s -> s.mode() == McpAuthMode.OAUTH).map(PersonalMcpServers::server).toList();
    }

    private List<QuringPersonalMcpServer> open(String person) {
        if (person == null) {
            return List.of();
        }
        List<QuringPersonalMcpServer> rows = repository.findByUserIdOrderByServerNameAsc(person);
        if (rows.isEmpty() || closedBecause(person).isPresent()) {
            return List.of();
        }
        PersonalMcpServerSetting.Limits limits = setting.limits();
        return rows.stream().filter(s -> closedAt(s.url(), limits) == null).toList();
    }

    private static McpServer server(QuringPersonalMcpServer s) {
        return new McpServer(PREFIX + s.getServerName(), s.url(), false, false, s.mode(), null, null);
    }

    // 이름은 풀지 않는다 — 풀어야 사내인지 아는 https 이름은 연결할 때 PersonalRoutes 가 막는다.
    private static String closedAt(URI address, PersonalMcpServerSetting.Limits limits) {
        if (!limits.allows(address.getHost())) {
            return "this deployment lets people have servers of their own only at: " + String.join(", ", limits.hosts());
        }
        return !limits.privateAddresses() && PersonalRoutes.onlyInternal(address)
                ? "a System Admin has not opened addresses of the internal network to servers people register for themselves" : null;
    }

    // 동의하지 않은 서버는 붙이지 않는다 — 붙이면 그 사람의 모든 대화가 동의 안내를 먼저 만난다.
    private boolean callable(QuringPersonalMcpServer s) {
        return switch (s.mode()) {
            case OAUTH -> grants.connectedAt(s.getUserId(), s.url()).isPresent();
            case PERSONAL_KEY -> s.getSecretEnc() != null;
            case NONE -> true;
            default -> false;
        };
    }

    // 열린 대화가 쥔 것이라 요청마다 등록이 그대로인지 다시 본다.
    private Supplier<String> tokenOf(QuringPersonalMcpServer attached) {
        String person = attached.getUserId();
        URI address = attached.url();
        Supplier<String> now = () -> {
            QuringPersonalMcpServer s = repository.findByUserIdAndServerName(person, attached.getServerName())
                    .filter(r -> r.getAddress().equals(attached.getAddress()) && r.mode() == attached.mode())
                    .filter(r -> closedBecause(person).isEmpty() && closedAt(address, setting.limits()) == null)
                    .orElseThrow(() -> new McpClientException(PREFIX + attached.getServerName()
                            + " is no longer registered or no longer allowed"));
            return switch (s.mode()) {
                case OAUTH -> grants.token(person, address);
                case PERSONAL_KEY -> cipher.open(s.getSecretEnc());
                default -> null;
            };
        };
        if (attached.mode() != McpAuthMode.OAUTH) {
            return now;
        }
        return new RejectableToken() {
            @Override
            public String get() {
                return now.get();
            }

            @Override
            public String rejected(String sent) {
                return grants.rejected(person, address, sent);
            }
        };
    }

    // ===== 그 사람이 보는 것 =====

    public List<Mine> list(String person) {
        PersonalMcpServerSetting.Limits limits = setting.limits();
        return repository.findByUserIdOrderByServerNameAsc(person).stream().map(s -> {
            String closed = closedAt(s.url(), limits);
            return new Mine(PREFIX + s.getServerName(), s.url(), s.mode(), closed == null && callable(s), closed,
                    s.mode() == McpAuthMode.OAUTH ? grants.connection(person, s.url())
                            .map(McpOAuthService.Connection::account).orElse(null) : null,
                    s.getRegisteredAt().toInstant(ZoneOffset.UTC), s.getUpdatedAt().toInstant(ZoneOffset.UTC));
        }).toList();
    }

    /** 이 사람이 등록할 수 없는 까닭, 영어 한 문장. 지우는 것은 닫혀 있어도 된다. */
    public Optional<String> closedBecause(String person) {
        if (!setting.limits().enabled()) {
            return Optional.of("this deployment does not let people register MCP Servers for themselves; a System Admin opens it");
        }
        return memberships.isOff(GroupFeature.PERSONAL_MCP_SERVERS, person)
                ? Optional.of("a Group this person belongs to has turned off registering MCP Servers for oneself") : Optional.empty();
    }

    // ===== 등록 =====

    /**
     * 아무것도 보내지 않고 볼 수 있는 것만 본다 — 카드를 띄우기 전에 부른다. 이름도 풀지 않는다: 모델이 지은 주소로 사람의 확인 없이 바깥에
     * 나가는 것이 없다.
     *
     * @return 저장할 주소
     * @throws Refused 받을 수 없는 이름이나 주소다
     */
    public URI admissible(String person, String name, String address) {
        closedBecause(person).ifPresent(why -> {
            throw new Refused(why);
        });
        String own = bare(name);
        if (!NAME.matcher(own).matches()) {
            throw new Refused("a name is 1-29 lowercase letters, digits or '-', starting and ending with a letter or digit");
        }
        URI url = parse(address);
        PersonalMcpServerSetting.Limits limits = setting.limits();
        if (!limits.allows(url.getHost())) {
            throw new Refused("this deployment lets people register servers only at: " + String.join(", ", limits.hosts()));
        }
        if (!PersonalRoutes.https(url) && !limits.privateAddresses()
                && !(McpServerRegistrations.loopbackAllowed() && McpServerRegistrations.isLoopbackHost(url))) {
            throw new Refused("the address must start with https://");
        }
        List<QuringPersonalMcpServer> mine = repository.findByUserIdOrderByServerNameAsc(person);
        if (mine.stream().anyMatch(s -> s.getServerName().equals(own))) {
            throw new Refused("you already registered " + PREFIX + own + "; delete it first, or choose another name");
        }
        if (mine.stream().anyMatch(s -> McpServers.sameResource(s.getAddress(), url.toString()))) {
            throw new Refused("you already registered a server at that address");
        }
        if (mine.size() >= MAX_PER_PERSON) {
            throw new Refused("you already have " + MAX_PER_PERSON + " servers of your own; delete one first");
        }
        if (shared.attachable().stream().anyMatch(s -> McpServers.sharesServer(
                String.join(" ", s.listed().stream().map(URI::toString).toList()), url.toString()))) {
            throw new Refused("that server is already registered here for everybody; connect to it in my-mcp-credentials");
        }
        return url;
    }

    /**
     * 서버에 닿아 본 뒤에 저장한다. 키를 주면 그 키로 도구 목록을 읽어 보고, 주지 않으면 사람이 로그인할 수 있는 서버인지, 그것도 아니면 아무것도
     * 없이 답하는 서버인지 본다.
     *
     * @param key 사람이 카드에 친 것. 없으면 null
     * @return 동의가 남았으면 그 사람이 열 주소. 바로 쓸 수 있으면 비어 있다
     * @throws Refused 받을 수 없다 — 아무것도 저장하지 않았다
     */
    public Optional<String> register(String person, String name, String address, String key) {
        URI url = admissible(person, name, address);
        String secret = key == null || key.isBlank() ? null : cleanKey(key);
        PcRoute route = routes.of(person);
        McpAuthMode signIn;
        try (PcRoute.Scope scope = PcRoute.along(route)) {
            route.check(url);
            signIn = secret != null ? McpAuthMode.PERSONAL_KEY : signsPeopleIn(url) ? McpAuthMode.OAUTH : McpAuthMode.NONE;
            if (signIn != McpAuthMode.OAUTH) {
                readTools(url, secret, route);
            }
        } catch (McpClientException e) {
            throw new Refused(reason(e, url));
        }
        String own = bare(name);
        LocalDateTime now = now();
        try {
            tx.executeWithoutResult(status -> repository.saveAndFlush(new QuringPersonalMcpServer(person, own, url.toString(),
                    signIn, secret == null ? null : cipher.seal(secret), now)));
        } catch (DataIntegrityViolationException e) {
            throw new Refused("you already registered " + PREFIX + own);
        }
        record(person, AuditEntry.Action.MCP_SERVER_CHANGED, own, "register");
        if (secret != null) {
            record(person, AuditEntry.Action.MCP_CONNECTION_CHANGED, own, "connect");
        }
        return signIn == McpAuthMode.OAUTH ? Optional.of(grants.reconnect(person, url)) : Optional.empty();
    }

    /** @throws Refused 키로 붙는 그 이름의 서버가 없거나 서버가 새 키를 받지 않는다 — 지금 키가 그대로 남는다 */
    public void replaceKey(String person, String name, String key) {
        closedBecause(person).ifPresent(why -> {
            throw new Refused(why);
        });
        QuringPersonalMcpServer s = mine(person, name).filter(r -> r.mode() == McpAuthMode.PERSONAL_KEY)
                .orElseThrow(() -> new Refused("you have no server " + name + " that takes a key"));
        String secret = cleanKey(key);
        try {
            readTools(s.url(), secret, routes.of(person));
        } catch (McpClientException e) {
            throw new Refused(reason(e, s.url()));
        }
        Integer changed = tx.execute(status -> repository.replaceKey(person, s.getServerName(), cipher.seal(secret), now()));
        if (changed == null || changed == 0) {
            throw new Refused("you have no server " + name + " that takes a key");
        }
        record(person, AuditEntry.Action.MCP_CONNECTION_CHANGED, s.getServerName(), "connect");
    }

    /** 새로 동의할 주소. @throws Refused 로그인으로 붙는 그 이름의 서버가 없다 */
    public String connectUrl(String person, String name) {
        closedBecause(person).ifPresent(why -> {
            throw new Refused(why);
        });
        return mine(person, name).filter(s -> s.mode() == McpAuthMode.OAUTH).map(s -> grants.reconnect(person, s.url()))
                .orElseThrow(() -> new Refused("you have no server " + name + " that you sign in to"));
    }

    public Optional<Mine> find(String person, String name) {
        String full = PREFIX + bare(name);
        return list(person).stream().filter(s -> s.name().equals(full)).findFirst();
    }

    /**
     * 등록과 quring 이 쥔 키·동의를 지운다.
     *
     * @param by 지운 사람 — 그 사람 자신이거나 사람을 관리하는 사람
     * @return 지울 것이 있었는가
     */
    public boolean remove(String by, String person, String name) {
        Optional<QuringPersonalMcpServer> found = mine(person, name);
        if (found.isEmpty()) {
            return false;
        }
        QuringPersonalMcpServer s = found.get();
        Integer gone = tx.execute(status -> repository.deleteByUserIdAndServerName(person, s.getServerName()));
        if (gone == null || gone == 0) {
            return false;
        }
        record(by, AuditEntry.Action.MCP_SERVER_CHANGED, s.getServerName(), by.equals(person) ? "remove" : "remove:" + person);
        // 같은 주소가 그새 모두의 서버로 섰으면 그 동의는 그 서버의 것이기도 하다.
        if (s.mode() == McpAuthMode.OAUTH && shared.nameAt(s.getAddress()).isEmpty()) {
            grants.disconnect(by, person, s.url(), PREFIX + s.getServerName());
        }
        return true;
    }

    // 같은 id 의 새 계정이 전 사람의 키로 부르지 않게 한다.
    @Override
    public void accountDeleted(String userId) {
        repository.deleteByUserId(userId);
    }

    /** 지금 at-rest 키가 아닌 것으로 봉인된 키를 옮긴다 — 키 교체 뒤 기동 때 부른다. */
    int resealAll() {
        int moved = 0;
        for (QuringPersonalMcpServer s : repository.findAll()) {
            String was = s.getSecretEnc();
            if (was != null && !cipher.isCurrent(was)) {
                Integer n = tx.execute(status -> repository.reseal(s.getUserId(), s.getServerName(), was, cipher.reseal(was)));
                moved += n == null ? 0 : n;
            }
        }
        return moved;
    }

    /** 동의를 시작하고 끝내는 요청이 탈 길 — 등록부의 서버가 아니면 모두 이 길이다. 그새 등록을 지운 사람의 표도 여기 걸린다. */
    PcRoute routeFor(String person, String address) {
        return shared.nameAt(address).isPresent() ? null : routes.of(person);
    }

    /** 그 사람이 그 주소에 등록한 서버의 이름, {@code my_} 가 붙은 것 — 등록이 닫혀 있어도 답한다. */
    Optional<String> nameAt(String person, String address) {
        return repository.findByUserIdOrderByServerNameAsc(person).stream()
                .filter(s -> McpServers.sameResource(s.getAddress(), address)).map(s -> PREFIX + s.getServerName()).findFirst();
    }

    // ===== 내부 =====

    private Optional<QuringPersonalMcpServer> mine(String person, String name) {
        return repository.findByUserIdAndServerName(person, bare(name));
    }

    private static String bare(String name) {
        String own = name == null ? "" : name.strip();
        return own.startsWith(PREFIX) ? own.substring(PREFIX.length()) : own;
    }

    private static URI parse(String address) {
        String written = address == null ? "" : address.strip();
        URI url;
        try {
            url = new URI(written);
        } catch (URISyntaxException e) {
            throw new Refused("the address is not a web address");
        }
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http") || url.getHost() == null || url.getRawFragment() != null) {
            throw new Refused("the address is one absolute web address, such as https://mcp.example.com/mcp");
        }
        // 주소는 읽기와 카드에 그대로 선다.
        if (url.getRawUserInfo() != null) {
            throw new Refused("the address must not carry a user name or a password");
        }
        if (written.length() > ADDRESS_MAX) {
            throw new Refused("the address is longer than " + ADDRESS_MAX + " characters");
        }
        return url;
    }

    private static String cleanKey(String typed) {
        String key = typed == null ? "" : typed.strip();
        if (key.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            key = key.substring(BEARER.length()).strip();
        }
        if (key.length() > KEY_MAX || !PRINTABLE.matcher(key).matches()) {
            throw new Refused("that is not a key: it is empty, holds a space or a line break, or is longer than " + KEY_MAX
                    + " characters");
        }
        return key;
    }

    // quring 이 스스로 client 로 설 수 있는 인가 서버일 때만이다 — 미리 등록한 client 를 요구하는 서버(GitHub)는 키로 붙는다.
    private boolean signsPeopleIn(URI url) {
        try {
            ProtectedResources.Metadata metadata = resources.read(url);
            if (metadata.authorizationServers().isEmpty()
                    || !McpServers.sameResource(metadata.resource(), url.toString())
                    && !McpServers.sameResource(metadata.resource(), url.getScheme() + "://" + url.getRawAuthority())) {
                return false;
            }
            IssuerSettings quring = issuer.getIfAvailable();
            if (quring != null && metadata.authorizationServers().stream().anyMatch(a -> McpServers.sameResource(a, quring.issuer()))) {
                throw new Refused("that server takes this deployment's own sign-in, so only a person who may register MCP Servers"
                        + " for everybody can add it");
            }
            ProtectedResources.AuthorizationServer server = resources.authorizationServer(metadata.authorizationServers().get(0));
            return server.endpoints() && server.pkce() && server.registers();
        } catch (ProtectedResources.Unreadable e) {
            return false;
        }
    }

    private void readTools(URI url, String secret, PcRoute route) {
        HttpMcpClient client = HttpMcpClient.stateless(url, () -> secret, route);
        try {
            client.listTools();
        } finally {
            client.close();
        }
    }

    // 서버가 낸 글은 옮기지 않는다 — 카드를 누른 사람의 답에 서는 문장이다.
    private static String reason(McpClientException e, URI url) {
        if (e instanceof PersonalRoutes.AddressRefused) {
            return e.getMessage();
        }
        if (e instanceof McpConsentRequired || e.httpStatus() == 401 || e.httpStatus() == 403) {
            return url.getHost() + " did not let this in (HTTP " + e.httpStatus() + "). It takes a key of yours: pass key as"
                    + " {\"secret\": true} and type one that is valid there. Nothing was saved";
        }
        return e.httpStatus() > 0 ? url.getHost() + " answered HTTP " + e.httpStatus() + ", not as an MCP server. Nothing was saved"
                : "no MCP server answered at " + url.getHost() + ". Nothing was saved";
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.now(clock).truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    }

    private void record(String actor, AuditEntry.Action action, String own, String what) {
        audit.record(new AuditEntry(Instant.now(clock), null, null, actor, action, "mcp-server:" + PREFIX + own, null, what,
                null, null));
    }
}
