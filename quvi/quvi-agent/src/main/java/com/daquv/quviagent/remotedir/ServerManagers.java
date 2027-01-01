package com.daquv.quviagent.remotedir;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.CommandRules;
import com.daquv.quviagent.commandrule.RuleKind;
import com.daquv.quviagent.limit.LimitKind;
import com.daquv.quviagent.limit.LimitVersions;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.remotedir.CustomerDomainStore.CustomerDomain;
import com.daquv.quviagent.remotedir.ReachFileReader.ReachRow;

/**
 * 서버 화면이 읽는 것과 관리자의 쓰기 — 도메인 관리자가 고객사 도메인의 사람 목록·보관 계정·호스트 키 고정·항상 승인받기 패턴을(RD-I29, RD-I31,
 * RD-I4), 박스 관리자가 박스·사람 스위치와 박스의 항상 승인받기 패턴을(RD-I30, RD-I4) 바꾼다. 화면의 문과 대화의 확인 카드가 같은 이 서비스를 부른다.
 *
 * <p>불변식: 쓰기마다 그 순간의 권한을 다시 묻고, 바뀐 것 하나가 Audit Log 한 줄이다. 사람 목록·스위치·패턴은 바뀐 뒤의 전체가 한 판으로 남는다(BND-I3).
 * 한도가 닫은 Allowance 는 같은 트랜잭션에서 끝난다(BND-I4). 값이 그대로인 쓰기는 아무것도 남기지 않는다. 보관 계정의
 * 비밀은 받기만 한다 — 어떤 답·Audit Log 줄·거절에도 비밀이 없고, 사용자 이름과 비밀의 종류만 보인다.
 */
@Service
public class ServerManagers {

    public static final String EMPTY = "empty";
    public static final String TOO_LONG = "too-long";
    public static final String DUPLICATE = "duplicate";
    public static final String NOT_FOUND = "not-found";
    /** 보관 계정(사람용·에이전트용)은 {@code password} 도메인에만 둔다 — 다른 도메인의 계정은 화면이 보이지 않아 지울 수도 없다. */
    public static final String NOT_PASSWORD = "not-password";

    private static final int MAX_ID = 100;
    private static final int MAX_BOX = 255;
    private static final String PASSWORD = "password";

    /** 쓰기의 답 — 값, 아니면 거절 이유(400), 아니면 권한 없음(403). */
    public record Outcome<T>(T value, String reason, boolean forbidden) {

        static <T> Outcome<T> ok(T value) {
            return new Outcome<>(value, null, false);
        }

        static <T> Outcome<T> refused(String reason) {
            return new Outcome<>(null, reason, false);
        }

        static <T> Outcome<T> denied() {
            return new Outcome<>(null, null, true);
        }

        public boolean isOk() {
            return reason == null && !forbidden;
        }
    }

    public record Person(String userId, String name) {}

    /** {@code gone} — 더는 로그인할 수 없는 계정이라 아무것도 쓰지 못한다. */
    public record AddedPerson(String userId, String name, boolean gone) {}

    /** 도메인을 쓸 수 있는 사람: 도메인 관리자 모두와 도메인 관리자가 더한 사람. */
    public record DomainUsers(List<Person> always, List<AddedPerson> added, boolean canEdit) {}

    /** 에이전트용 계정 — 사용자 이름과 비밀의 종류({@code password}·{@code key})뿐이다. */
    public record AgentAccount(String username, String auth) {}

    /**
     * 설정은 디렉토리의 파일 그대로 읽기 전용이다(RD-I28). {@code targetHost}·{@code jumpHost} 는 {@code host[:port]}. 보관 계정 칸은
     * {@code password} 도메인만 채운다 — {@code account}(사람용 계정의 요약)는 도메인 관리자에게만, {@code hasAccount}·{@code agentAccount}·
     * {@code hostKeyPinned} 는 도메인을 보는 누구에게나.
     */
    public record CustomerServer(String name, String auth, String targetHost, String targetDir, String jumpHost,
                                 boolean agentAllowed, DomainUsers users, boolean hasAccount, KeptAccounts.Summary account,
                                 AgentAccount agentAccount, boolean hostKeyPinned, List<String> alwaysAsk) {}

    /** 사람의 호스트 한 줄. {@code route} 는 이 사람의 경로이고, 닿지 않으면 null 이다. */
    public record ServerRow(String host, String kind, String route, Integer tier, CustomerServer customer) {}

    /**
     * {@code candidates} 는 도메인 관리자에게만 — 목록에 더할 수 있는 쓸 수 있는 계정 모두. {@code readOnlyCommands} 는 기본 규칙의 읽기 전용
     * 목록 이름이다 — 화면의 읽을거리이지 판정이 아니다.
     */
    public record ServersView(boolean reachAvailable, String generatedAt, boolean canManageDomains, boolean canManageBoxes,
                              List<ServerRow> rows, List<Person> candidates, List<String> readOnlyCommands) {}

    /** {@code why} — {@code no-account}·{@code box-off}·{@code person-off}, 쓸 수 있으면 null. */
    public record BoxRow(String host, Integer tier, String account, boolean usable, String why, boolean enabled,
                         List<String> alwaysAsk) {}

    public record PersonSwitch(String userId, String name, boolean enabled, String updatedBy, LocalDateTime updatedAt) {}

    /** {@code people} 은 박스 관리자에게만. {@code mine} 은 읽는 사람 자신의 스위치다. */
    public record BoxesView(boolean canManage, boolean available, boolean mine, List<BoxRow> boxes,
                            List<PersonSwitch> people) {}

    private final ReachFileReader reach;
    private final CustomerDomainStore domains;
    private final CustomerDomainAccess access;
    private final Accounts accounts;
    private final Permissions permissions;
    private final QuringDomainUserRepository domainUsers;
    private final QuringBoxSwitchRepository boxSwitches;
    private final QuringPersonBoxSwitchRepository personSwitches;
    private final KeptAccounts kept;
    private final DomainHostKeys hostKeys;
    private final AlwaysAskPatterns patterns;
    private final LimitVersions limits;
    private final Allowances allowances;
    private final AuditLog audit;

    ServerManagers(ReachFileReader reach, CustomerDomainStore domains, CustomerDomainAccess access, Accounts accounts,
                   Permissions permissions, QuringDomainUserRepository domainUsers, QuringBoxSwitchRepository boxSwitches,
                   QuringPersonBoxSwitchRepository personSwitches, KeptAccounts kept, DomainHostKeys hostKeys,
                   AlwaysAskPatterns patterns, LimitVersions limits, Allowances allowances, AuditLog audit) {
        this.reach = reach;
        this.domains = domains;
        this.access = access;
        this.accounts = accounts;
        this.permissions = permissions;
        this.domainUsers = domainUsers;
        this.boxSwitches = boxSwitches;
        this.personSwitches = personSwitches;
        this.kept = kept;
        this.hostKeys = hostKeys;
        this.patterns = patterns;
        this.limits = limits;
        this.allowances = allowances;
        this.audit = audit;
    }

    public boolean managesDomains(String person) {
        return permissions.holds(person, RemoteDirPermissions.DOMAIN_MANAGE);
    }

    public boolean managesBoxes(String person) {
        return permissions.holds(person, RemoteDirPermissions.BOX_MANAGE);
    }

    // ===== 읽기 =====

    /** 레일에 서버를 세우는가 — 이 사람의 호스트가 있거나, 도메인·박스를 관리한다. */
    public boolean shown(String me) {
        return managesDomains(me) || managesBoxes(me) || !reach.read().rowsOf(me).isEmpty() || !access.usableBy(me).isEmpty();
    }

    public ServersView view(String me) {
        ReachFileReader.Snapshot snapshot = reach.read();
        boolean domainManager = managesDomains(me);
        Map<String, String> routes = new LinkedHashMap<>();
        access.usableBy(me).forEach(u -> routes.put(u.domain().name(), u.route()));
        // 도메인 관리자는 경로를 모를 때도(reach 파일을 지금 읽지 못해도) 모든 도메인의 목록을 고친다.
        List<CustomerDomain> visible = domainManager ? domains.list()
                : domains.list().stream().filter(d -> routes.containsKey(d.name())).toList();
        List<Person> always = managers();
        Map<String, CustomerServer> servers = new LinkedHashMap<>();
        for (CustomerDomain d : visible) {
            servers.put(d.name(), server(d, domainManager, always));
        }
        List<ServerRow> rows = new ArrayList<>();
        Set<String> seen = new TreeSet<>();
        for (ReachRow r : snapshot.rowsOf(me)) {
            // 한 호스트의 첫 행이 그 호스트를 대신한다.
            if (!seen.add(r.host())) {
                continue;
            }
            CustomerServer c = r.isInternalBox() ? null : servers.get(r.host());
            String route = c != null && routes.containsKey(c.name()) ? routes.get(c.name()) : r.route();
            rows.add(new ServerRow(r.host(), r.isInternalBox() ? "internal" : "customer", route, r.tier(), c));
        }
        for (CustomerServer c : servers.values()) {
            if (seen.add(c.name())) {
                rows.add(new ServerRow(c.name(), "customer", routes.get(c.name()), null, c));
            }
        }
        List<Person> candidates = domainManager
                ? accounts.usableNames().entrySet().stream().map(e -> new Person(e.getKey(), e.getValue())).toList()
                : List.of();
        return new ServersView(snapshot.readable(), snapshot.generatedAt(), domainManager, managesBoxes(me), rows, candidates,
                CommandRules.readOnlyCommandNames());
    }

    public BoxesView boxes(String me) {
        ReachFileReader.Snapshot snapshot = reach.read();
        boolean manager = managesBoxes(me);
        boolean mine = personOn(me);
        Map<String, String> myAccounts = new LinkedHashMap<>();
        Map<String, Integer> tiers = new TreeMap<>();
        for (ReachRow r : snapshot.rowsOf(me)) {
            if (r.isInternalBox()) {
                myAccounts.putIfAbsent(r.host(), r.user());
                tiers.putIfAbsent(r.host(), r.tier());
            }
        }
        Map<String, QuringBoxSwitch> switches = new LinkedHashMap<>();
        boxSwitches.findAll().forEach(s -> switches.put(s.getBoxName(), s));
        Set<String> owners = new TreeSet<>();
        if (manager) {
            snapshot.byUser().forEach((person, rows) -> rows.stream().filter(ReachRow::isInternalBox).forEach(r -> {
                tiers.putIfAbsent(r.host(), r.tier());
                owners.add(person);
            }));
            switches.keySet().forEach(box -> tiers.putIfAbsent(box, null));
        }
        List<BoxRow> boxes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : tiers.entrySet()) {
            String host = e.getKey();
            String account = myAccounts.get(host);
            boolean on = switches.containsKey(host) ? switches.get(host).isEnabled() : true;
            String why = account == null ? "no-account" : !on ? "box-off" : !mine ? "person-off" : null;
            boxes.add(new BoxRow(host, e.getValue(), account, why == null, why, on, patterns.of(RuleKind.FLEET, host)));
        }
        List<PersonSwitch> people = List.of();
        if (manager) {
            Map<String, QuringPersonBoxSwitch> set = new TreeMap<>();
            personSwitches.findAll().forEach(s -> set.put(s.getUserId(), s));
            Set<String> everyone = new TreeSet<>(owners);
            everyone.addAll(set.keySet());
            List<PersonSwitch> out = new ArrayList<>();
            for (String person : everyone) {
                QuringPersonBoxSwitch s = set.get(person);
                out.add(new PersonSwitch(person, accounts.usable(person).map(Account::name).orElse(null),
                        s == null || s.isEnabled(), s == null ? null : s.getUpdatedBy(), s == null ? null : s.getUpdatedAt()));
            }
            people = List.copyOf(out);
        }
        return new BoxesView(manager, snapshot.readable(), mine, List.copyOf(boxes), people);
    }

    /** 한 도메인의 사람 목록 — 없는 도메인이면 비어 있다. */
    public Optional<DomainUsers> domainUsers(String me, String domain) {
        return domains.find(domain).map(d -> new DomainUsers(managers(), added(d.name()), managesDomains(me)));
    }

    // ===== 도메인 관리자의 쓰기 =====

    public Outcome<DomainUsers> addDomainUser(String actor, String domain, String userId) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        String id = userId == null ? "" : userId.strip();
        if (id.isEmpty()) {
            return Outcome.refused(EMPTY);
        }
        if (id.length() > MAX_ID) {
            return Outcome.refused(TOO_LONG);
        }
        if (accounts.usable(id).isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        // 도메인 관리자는 늘 목록에 있다.
        if (domainUsers.existsById(new QuringDomainUser.Key(d.get().name(), id))
                || permissions.holds(id, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.refused(DUPLICATE);
        }
        domainPeople(actor, d.get().name(), () -> domainUsers.save(new QuringDomainUser(d.get().name(), id, actor, now())));
        record(actor, "domain-user:" + d.get().name() + ":" + id, "add");
        return Outcome.ok(new DomainUsers(managers(), added(d.get().name()), true));
    }

    public Outcome<DomainUsers> removeDomainUser(String actor, String domain, String userId) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        String id = userId == null ? "" : userId.strip();
        if (id.isEmpty()) {
            return Outcome.refused(EMPTY);
        }
        QuringDomainUser.Key key = new QuringDomainUser.Key(d.get().name(), id);
        if (!domainUsers.existsById(key)) {
            return Outcome.refused(NOT_FOUND);
        }
        domainPeople(actor, d.get().name(), () -> {
            domainUsers.deleteById(key);
            // 목록에서 빠져도 다른 길로 쓸 수 있으면 닫힌 것이 아니다.
            if (!access.open(d.get(), id)) {
                allowances.closedFor(actor, id, RemoteCalls.SHIP, d.get().name());
            }
        });
        record(actor, "domain-user:" + d.get().name() + ":" + id, "remove");
        return Outcome.ok(new DomainUsers(managers(), added(d.get().name()), true));
    }

    /** 에이전트용 계정의 요약 — 도메인 관리자에게만. 도메인을 보는 누구에게나 가는 {@link AgentAccount} 에는 점프 계정과 sudo 비밀번호가 있는지가 없다. */
    public Optional<KeptAccounts.Summary> agentSummary(String person, String domain) {
        return managesDomains(person) ? kept.summary(domain, KeptAccounts.Kind.AGENT) : Optional.empty();
    }

    /** 보관 계정을 두거나 바꾼다 — 비밀은 봉인해 두고 답에 싣지 않는다. 거절 이유는 {@link KeptAccounts.Refusal} 의 코드다. */
    public Outcome<CustomerServer> setAccount(String actor, String domain, KeptAccounts.Kind kind, KeptAccounts.Input input) {
        return setAccount(actor, domain, kind, input, null, null);
    }

    /** {@code host}·{@code callId} — 계정을 읽어 온 원격 서버와 그 명령의 호출. 사람이 친 계정이면 null 이다. */
    public Outcome<CustomerServer> setAccount(String actor, String domain, KeptAccounts.Kind kind, KeptAccounts.Input input,
                                              String host, String callId) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domain == null ? Optional.empty() : domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        if (!PASSWORD.equals(d.get().auth())) {
            return Outcome.refused(NOT_PASSWORD);
        }
        if (input == null || input.target() == null) {
            return Outcome.refused(EMPTY);
        }
        try {
            kept.set(d.get().name(), input, actor, kind);
        } catch (KeptAccounts.Refused e) {
            return Outcome.refused(e.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SERVER_ACCESS_CHANGED,
                accountTarget(d.get().name(), kind), null, host == null ? "set" : "set:from:" + host, null, null, null, null, callId));
        return Outcome.ok(server(d.get(), true, managers()));
    }

    public Outcome<CustomerServer> removeAccount(String actor, String domain, KeptAccounts.Kind kind) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domain == null ? Optional.empty() : domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        if (kept.remove(d.get().name(), actor, kind)) {
            record(actor, accountTarget(d.get().name(), kind), "remove");
        }
        return Outcome.ok(server(d.get(), true, managers()));
    }

    /** 고정한 호스트 키를 잊는다 — 다음 접속에서 접속하는 사람이 지문을 다시 확인한다. */
    public Outcome<CustomerServer> forgetHostKeys(String actor, String domain) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domain == null ? Optional.empty() : domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        if (hostKeys.forget(d.get().name(), actor)) {
            record(actor, "domain-host-key:" + d.get().name(), "forget");
        }
        return Outcome.ok(server(d.get(), true, managers()));
    }

    /** 고객사 도메인의 항상 승인받기 패턴 — 답은 그 뒤의 패턴 목록이다. */
    public Outcome<List<String>> addDomainPattern(String actor, String domain, String pattern) {
        return domainPattern(actor, domain, pattern, true);
    }

    public Outcome<List<String>> removeDomainPattern(String actor, String domain, String pattern) {
        return domainPattern(actor, domain, pattern, false);
    }

    private Outcome<List<String>> domainPattern(String actor, String domain, String pattern, boolean add) {
        if (!permissions.admit(actor, RemoteDirPermissions.DOMAIN_MANAGE)) {
            return Outcome.denied();
        }
        Optional<CustomerDomain> d = domain == null ? Optional.empty() : domains.find(domain);
        if (d.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        String name = d.get().name();
        String refused = pattern(actor, RuleKind.CUSTOMER, name, pattern, add);
        if (refused != null) {
            return Outcome.refused(refused);
        }
        record(actor, "always-ask:customer:" + name, add ? "add" : "remove", pattern);
        return Outcome.ok(patterns.of(RuleKind.CUSTOMER, name));
    }

    // ===== 박스 관리자의 쓰기 =====

    /** 사내 박스의 항상 승인받기 패턴 — 답은 그 뒤의 박스 표다. */
    public Outcome<BoxesView> addBoxPattern(String actor, String box, String pattern) {
        return boxPattern(actor, box, pattern, true);
    }

    public Outcome<BoxesView> removeBoxPattern(String actor, String box, String pattern) {
        return boxPattern(actor, box, pattern, false);
    }

    private Outcome<BoxesView> boxPattern(String actor, String box, String pattern, boolean add) {
        if (!permissions.admit(actor, RemoteDirPermissions.BOX_MANAGE)) {
            return Outcome.denied();
        }
        String name = box == null ? "" : box.strip();
        if (name.isEmpty()) {
            return Outcome.refused(EMPTY);
        }
        if (name.length() > MAX_BOX) {
            return Outcome.refused(TOO_LONG);
        }
        // 선언에서 빠진 박스의 패턴도 뺄 수 있다 — 더하는 것은 박스인 것에만.
        if (add && !isBox(name) && !boxSwitches.existsById(name)) {
            return Outcome.refused(NOT_FOUND);
        }
        String refused = pattern(actor, RuleKind.FLEET, name, pattern, add);
        if (refused != null) {
            return Outcome.refused(refused);
        }
        record(actor, "always-ask:fleet:" + name, add ? "add" : "remove", pattern);
        return Outcome.ok(boxes(actor));
    }


    public Outcome<BoxesView> setBoxSwitch(String actor, String box, boolean enabled) {
        if (!permissions.admit(actor, RemoteDirPermissions.BOX_MANAGE)) {
            return Outcome.denied();
        }
        String name = box == null ? "" : box.strip();
        if (name.isEmpty()) {
            return Outcome.refused(EMPTY);
        }
        if (name.length() > MAX_BOX) {
            return Outcome.refused(TOO_LONG);
        }
        Optional<QuringBoxSwitch> now = boxSwitches.findById(name);
        if (now.isEmpty() && !isBox(name)) {
            return Outcome.refused(NOT_FOUND);
        }
        if (now.map(QuringBoxSwitch::isEnabled).orElse(true) != enabled) {
            limits.change(LimitKind.BOX_SWITCH, name, actor,
                    () -> Map.of("enabled", boxSwitches.findById(name).map(QuringBoxSwitch::isEnabled).orElse(true)), () -> {
                        boxSwitches.save(new QuringBoxSwitch(name, enabled, actor, now()));
                        if (!enabled) {
                            allowances.closed(actor, RemoteCalls.FLEET, name);
                        }
                        return null;
                    });
            record(actor, "box-switch:" + name, enabled ? "on" : "off");
        }
        return Outcome.ok(boxes(actor));
    }

    /** 자기 스위치는 바꾸지 못한다(403) — 사람이 멈추는 길은 [지금 모두 중지] 와 대화에서 박스를 빼는 것이다. */
    public Outcome<BoxesView> setPersonSwitch(String actor, String person, boolean enabled) {
        if (!permissions.admit(actor, RemoteDirPermissions.BOX_MANAGE)) {
            return Outcome.denied();
        }
        String typed = person == null ? "" : person.strip();
        if (typed.isEmpty()) {
            return Outcome.refused(EMPTY);
        }
        if (typed.length() > MAX_ID) {
            return Outcome.refused(TOO_LONG);
        }
        // 찾은 계정의 id 로 판정하고 남긴다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 도 그 계정을 찾는다.
        Optional<String> live = accounts.known(List.of(typed)).keySet().stream().findFirst();
        String id = live.orElse(typed);
        if (id.equals(actor)) {
            return Outcome.denied();
        }
        Optional<QuringPersonBoxSwitch> now = personSwitches.findById(id);
        if (now.isEmpty() && live.isEmpty()) {
            return Outcome.refused(NOT_FOUND);
        }
        if (now.map(QuringPersonBoxSwitch::isEnabled).orElse(true) != enabled) {
            limits.change(LimitKind.PERSON_BOX_SWITCH, id, actor, () -> Map.of("enabled", personOn(id)), () -> {
                personSwitches.save(new QuringPersonBoxSwitch(id, enabled, actor, now()));
                if (!enabled) {
                    allowances.closedFor(actor, id, RemoteCalls.FLEET, null);
                }
                return null;
            });
            record(actor, "person-box-switch:" + id, enabled ? "on" : "off");
        }
        return Outcome.ok(boxes(actor));
    }

    // ===== 안쪽 =====

    private void domainPeople(String actor, String domain, Runnable write) {
        limits.change(LimitKind.DOMAIN_USERS, domain, actor, () -> Map.of("users",
                domainUsers.findByDomainNameOrderByAddedAtAscUserIdAsc(domain).stream().map(QuringDomainUser::getUserId).sorted().toList()),
                () -> {
                    write.run();
                    return null;
                });
    }

    private String pattern(String actor, RuleKind kind, String host, String pattern, boolean add) {
        return limits.change(LimitKind.ALWAYS_ASK, kind.name().toLowerCase(Locale.ROOT) + ":" + host, actor,
                () -> Map.of("patterns", patterns.of(kind, host)),
                () -> add ? patterns.add(kind, host, pattern, actor) : patterns.remove(kind, host, pattern, actor));
    }

    private boolean personOn(String person) {
        return personSwitches.findById(person).map(QuringPersonBoxSwitch::isEnabled).orElse(true);
    }

    private boolean isBox(String name) {
        return reach.read().byUser().values().stream().flatMap(List::stream)
                .anyMatch(r -> r.isInternalBox() && name.equals(r.host()));
    }

    private CustomerServer server(CustomerDomain d, boolean domainManager, List<Person> always) {
        boolean password = PASSWORD.equals(d.auth());
        Optional<KeptAccounts.Summary> shared = password ? kept.summary(d.name(), KeptAccounts.Kind.SHARED) : Optional.empty();
        AgentAccount agent = password ? kept.summary(d.name(), KeptAccounts.Kind.AGENT)
                .map(a -> new AgentAccount(a.username(), a.auth())).orElse(null) : null;
        return new CustomerServer(d.name(), d.auth(), endpoint(d.statedHost(d.target()), d.targetPort()), d.targetDir(),
                d.jump() == null ? null : endpoint(d.statedHost(d.jump()), d.jump().port()), d.agentEnabled(),
                new DomainUsers(always, added(d.name()), domainManager), shared.isPresent(),
                domainManager ? shared.orElse(null) : null, agent, password && hostKeys.pinned(d.name()),
                patterns.of(RuleKind.CUSTOMER, d.name()));
    }

    private static String accountTarget(String domain, KeptAccounts.Kind kind) {
        return "domain-account:" + domain + ":" + kind.name().toLowerCase(Locale.ROOT);
    }

    private List<Person> managers() {
        return permissions.holders(RemoteDirPermissions.DOMAIN_MANAGE).stream()
                .map(id -> new Person(id, accounts.usable(id).map(Account::name).orElse(null))).toList();
    }

    private List<AddedPerson> added(String domain) {
        return domainUsers.findByDomainNameOrderByAddedAtAscUserIdAsc(domain).stream().map(u -> {
            Optional<Account> a = accounts.usable(u.getUserId());
            return new AddedPerson(u.getUserId(), a.map(Account::name).orElse(null), a.isEmpty());
        }).toList();
    }

    private static String endpoint(String host, int port) {
        return port == 22 ? host : host + ":" + port;
    }

    private void record(String actor, String target, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SERVER_ACCESS_CHANGED, target, null,
                code, null, null));
    }

    // 패턴은 관리자가 쓴 글이라 Audit Log 에는 그 크기만 남는다.
    private void record(String actor, String target, String code, String pattern) {
        int size = pattern == null ? 0 : pattern.strip().getBytes(StandardCharsets.UTF_8).length;
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SERVER_ACCESS_CHANGED, target, null,
                code, size, null));
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
