package com.daquv.quviagent.askorder;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.Ids;

/**
 * Ask Order 를 읽고 바꾸는 자리 — 권한({@code quring.ask-order.manage})·검사·감사가 여기 한 곳에 있다.
 *
 * <p>불변식: 기다리는 시간과 세는 방법, 근무 시간, 물을 수 있는 사람에는 기본값이 없다. 사람이 정하지 않은 것이 있으면 저장하지 않고 무엇이
 * 빠졌는지를 모두 말한다.
 */
@Service
public class AskOrders {

    private static final int MAX_NAME = 200;
    private static final int MAX_DESCRIPTION = 1000;
    private static final int MAX_TOOL_NAME = 255;
    private static final int DAY_MINUTES = 24 * 60;
    // 업무의 한도가 아니라 시각 계산이 넘치지 않게 하는 끝이다.
    private static final int MAX_WAIT_MINUTES = 366 * DAY_MINUTES;

    /** 저장할 수 없다 — {@code missing} 이면 사람이 아직 정하지 않은 것이 있다. */
    public static final class Rejected extends RuntimeException {
        private final boolean missing;

        Rejected(boolean missing, String message) {
            super(message, null, false, false);
            this.missing = missing;
        }

        public boolean missing() {
            return missing;
        }
    }

    /** 권한이 없다 — 거절 감사가 남았다. */
    public static final class Refused extends RuntimeException {
        Refused() {
            super("Ask Orders need the permission " + AskOrderPermissions.ASK_ORDER_MANAGE, null, false, false);
        }
    }

    private final QuringAskOrderRepository orders;
    private final QuringAskOrderStepRepository steps;
    private final QuringAskOrderPersonRepository people;
    private final QuringAskOrderToolRepository tools;
    private final QuringAskRepository asks;
    private final AttachedServers servers;
    private final Accounts accounts;
    private final Groups groups;
    private final Memberships memberships;
    private final Permissions permissions;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    AskOrders(QuringAskOrderRepository orders, QuringAskOrderStepRepository steps, QuringAskOrderPersonRepository people,
              QuringAskOrderToolRepository tools, QuringAskRepository asks, AttachedServers servers, Accounts accounts, Groups groups, Memberships memberships,
              Permissions permissions, AuditLog audit, PlatformTransactionManager transactions) {
        this.orders = orders;
        this.steps = steps;
        this.people = people;
        this.tools = tools;
        this.asks = asks;
        this.servers = servers;
        this.accounts = accounts;
        this.groups = groups;
        this.memberships = memberships;
        this.permissions = permissions;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactions);
    }

    public boolean mayManage(String person) {
        return permissions.holds(person, AskOrderPermissions.ASK_ORDER_MANAGE);
    }

    /** 이름 순. */
    public List<AskOrder> list(String actor) {
        require(actor);
        return tx.execute(s -> orders.findAllByName().stream().map(this::read).toList());
    }

    public AskOrder create(String actor, AskOrder.Definition definition) {
        require(actor);
        check(null, definition);
        AskOrder made = write(() -> {
            QuringAskOrder row = new QuringAskOrder(Ids.newLong());
            row.write(definition, actor, now());
            orders.saveAndFlush(row);
            writeSteps(row.getOrderId(), definition);
            return read(row);
        });
        record(actor, made.id(), "create");
        return made;
    }

    /** @param read 읽은 것 — 그 뒤에 바뀌었으면 거절한다 */
    public AskOrder update(String actor, AskOrder read, AskOrder.Definition definition) {
        require(actor);
        check(read, definition);
        AskOrder changed = write(() -> {
            if (orders.claim(read.id(), read.revision()) == 0) {
                throw changedMeanwhile();
            }
            QuringAskOrder row = orders.findById(read.id()).orElseThrow(AskOrders::changedMeanwhile);
            row.write(definition, actor, now());
            orders.saveAndFlush(row);
            people.deleteByOrderId(read.id());
            steps.deleteByOrderId(read.id());
            tools.deleteByOrderId(read.id());
            writeSteps(read.id(), definition);
            return read(row);
        });
        record(actor, read.id(), "update");
        return changed;
    }

    public void delete(String actor, AskOrder read) {
        require(actor);
        tx.executeWithoutResult(s -> {
            if (orders.delete(read.id(), read.revision()) == 0) {
                throw changedMeanwhile();
            }
            people.deleteByOrderId(read.id());
            steps.deleteByOrderId(read.id());
            tools.deleteByOrderId(read.id());
            asks.openOf(read.id()).forEach(ask -> asks.close(ask, QuringAsk.WITHDRAWN, null, String.valueOf(ask), now()));
        });
        record(actor, read.id(), "delete");
    }

    /** 그 사람의 에이전트가 그 대화에서 쓸 수 있는 것 모두, 이름순. */
    public List<AskOrder> usable(String asker, Long universeId) {
        return tx.execute(s -> orders.findAllByName().stream().map(this::read).filter(o -> !unread(o)
                && (o.definition().universeId() == null || o.definition().universeId().equals(universeId))
                && (o.definition().everyoneAsks()
                        || memberships.groupsOf(asker).contains(o.definition().askerGroupId()))).toList());
    }

    /**
     * 그 사람의 에이전트가 그 대화에서 이름으로 고른 것.
     *
     * @param universeId 묻는 대화의 Universe. 없으면 null
     * @throws Rejected 그런 것이 없거나 이 사람·대화가 쓸 수 없다
     */
    AskOrder usableBy(String name, String asker, Long universeId) {
        AskOrder order = tx.execute(s -> orders.findAllByName().stream()
                .filter(o -> name != null && o.getName().equalsIgnoreCase(name.strip())).findFirst().map(this::read)
                .orElse(null));
        if (order == null) {
            throw invalid("No Ask Order '" + name + "'. Whom to ask is never made up; a person makes an Ask Order.");
        }
        AskOrder.Definition d = order.definition();
        if (unread(order) || !d.everyoneAsks() && !memberships.groupsOf(asker).contains(d.askerGroupId())) {
            throw invalid("This person's agents may not ask by the Ask Order '" + d.name() + "'");
        }
        if (d.universeId() != null && !d.universeId().equals(universeId)) {
            throw invalid("The Ask Order '" + d.name() + "' is for conversations of the Universe " + d.universeId());
        }
        return order;
    }

    /** 지금도 그 사람의 이름이나 그 사람의 Group 이 올라 있는가. */
    boolean stillNames(Long orderId, String person) {
        if (people.findByOrderId(orderId).stream().anyMatch(p -> p.getUserId().equals(person))) {
            return true;
        }
        List<Long> in = memberships.groupsOf(person);
        return steps.findByOrderId(orderId).stream().anyMatch(s -> s.getGroupId() != null && in.contains(s.getGroupId()));
    }

    /**
     * 열린 수를 정한 Ask Order 로 묻는 일을 하나씩 돌게 한다. 트랜잭션의 첫 문장이어야 한다 — 먼저 읽으면 MySQL 은 줄을 잡은 뒤에도 그때의
     * 모습으로 센다.
     */
    void holdRoom(AskOrder order) {
        if (order.definition().openLimit() != null) {
            orders.hold(order.id());
        }
    }

    /** @throws Rejected 지금 묻고 있는 것이 이미 정한 수만큼이다 */
    void requireRoom(AskOrder order) {
        Integer limit = order.definition().openLimit();
        if (limit != null && asks.underWay(order.id()) >= limit) {
            throw invalid("The Ask Order '" + order.definition().name() + "' takes " + limit
                    + " asks at a time and that many are being asked. Ask again once one has ended.");
        }
    }

    /** 지금 정해져 있는 하루의 수. 없으면 null. */
    Integer dayLimit(Long orderId) {
        return orders.findById(orderId).map(QuringAskOrder::getDayLimit).orElse(null);
    }

    /** 지금도 그 도구로 결정을 물을 수 있는가. */
    public boolean allows(long orderId, AskOrder.Tool tool) {
        return tx.execute(s -> tools.findByOrderId(orderId).stream()
                .anyMatch(t -> t.getServer().equals(tool.server()) && t.getTool().equals(tool.tool())));
    }

    /**
     * 저장할 수 있는가. 쓰지 않는다.
     *
     * @param now 바꾸는 것의 지금 모습, 새로 만들면 null
     * @throws Rejected 빠진 것이 있거나 값이 틀렸다
     */
    public void check(AskOrder now, AskOrder.Definition d) {
        if (now != null && unread(now)) {
            throw invalid("This Ask Order holds a value a newer version of the product wrote. Change it once the update "
                    + "is over.");
        }
        List<String> missing = missing(d);
        if (!missing.isEmpty()) {
            throw new Rejected(true, "Not decided yet: " + String.join("; ", missing) + ". There is no default for any "
                    + "of these: ask the person, do not choose for them.");
        }
        if (d.name().length() > MAX_NAME || d.description().length() > MAX_DESCRIPTION) {
            throw invalid("name takes up to " + MAX_NAME + " characters and description up to " + MAX_DESCRIPTION);
        }
        if (orders.findAllByName().stream().anyMatch(o -> o.getName().equalsIgnoreCase(d.name())
                && (now == null || !o.getOrderId().equals(now.id())))) {
            throw nameTaken();
        }
        if (d.universeId() != null && !groups.linkedUniverses().contains(d.universeId())) {
            throw invalid("No Group reaches the Universe " + d.universeId());
        }
        if (d.askerGroupId() != null) {
            requireGroup(d.askerGroupId());
        }
        checkHours(d.workHours());
        Set<String> named = new HashSet<>();
        for (int i = 0; i < d.steps().size(); i++) {
            checkStep(i + 1, d.steps().get(i), named);
        }
        checkTools(now, d.tools());
        checkLimit("openLimit", d.openLimit());
        checkLimit("dayLimit", d.dayLimit());
    }

    private static List<String> missing(AskOrder.Definition d) {
        List<String> out = new ArrayList<>();
        if (blank(d.name())) {
            out.add("name");
        }
        if (blank(d.description())) {
            out.add("description (what kind of work it is for)");
        }
        if (d.everyoneAsks() == null || !d.everyoneAsks() && d.askerGroupId() == null) {
            out.add("askers (everyone, or one Group)");
        }
        if (d.steps().isEmpty()) {
            out.add("steps (whom to ask, in order)");
        }
        for (int i = 0; i < d.steps().size(); i++) {
            AskOrder.Step step = d.steps().get(i);
            if (step.people().isEmpty() && step.groupId() == null) {
                out.add("step " + (i + 1) + ": whom to ask");
            }
            if (step.waitMinutes() == null) {
                out.add("step " + (i + 1) + ": waitMinutes (how long to wait before the next step is asked too)");
            }
            if (step.counts() == null) {
                out.add("step " + (i + 1) + ": counts (work = working hours only, always = day and night)");
            }
        }
        AskOrder.WorkHours hours = d.workHours();
        if (hours == null ? d.steps().stream().anyMatch(s -> s.counts() == WaitCounts.WORK)
                : hours.days().isEmpty() || hours.from() == null || hours.to() == null || blank(hours.zone())) {
            out.add("working hours (workDays, workFrom and workTo)");
        }
        return out;
    }

    private void checkHours(AskOrder.WorkHours hours) {
        if (hours == null) {
            return;
        }
        if (hours.from() < 0 || hours.to() > DAY_MINUTES || hours.from() >= hours.to()) {
            throw invalid("workFrom must be before workTo on the same day");
        }
        try {
            ZoneId.of(hours.zone());
        } catch (DateTimeException e) {
            throw invalid("workZone must be a time zone name such as Asia/Seoul");
        }
    }

    private void checkStep(int no, AskOrder.Step step, Set<String> named) {
        if (step.groupId() != null && !step.people().isEmpty()) {
            throw invalid("Step " + no + " takes people or one Group, not both");
        }
        if (step.waitMinutes() < 1 || step.waitMinutes() > MAX_WAIT_MINUTES) {
            throw invalid("Step " + no + ": waitMinutes must be from 1 to " + MAX_WAIT_MINUTES);
        }
        if (step.groupId() != null) {
            requireGroup(step.groupId());
        }
        for (String person : step.people()) {
            if (accounts.usable(person).isEmpty()) {
                throw invalid("Step " + no + ": no usable account '" + person + "'");
            }
            if (!named.add(person)) {
                throw invalid("'" + person + "' is named twice; a person asked once is still able to answer after the "
                        + "next step is asked");
            }
        }
    }

    private void checkTools(AskOrder now, List<AskOrder.Tool> wanted) {
        if (new HashSet<>(wanted).size() != wanted.size()) {
            throw invalid("'tools' names a tool twice");
        }
        for (AskOrder.Tool t : wanted) {
            if (blank(t.server()) || blank(t.tool()) || t.tool().length() > MAX_TOOL_NAME) {
                throw invalid("each of 'tools' is {server, tool}: a registered MCP Server's name and one of its tools");
            }
            // 이미 있던 것은 서버의 등록이 빠졌어도 다른 것을 고치는 일을 막지 않는다.
            if (now != null && now.definition().tools().contains(t)) {
                continue;
            }
            McpServer server = servers.inConversation().stream().filter(s -> s.name().equals(t.server())).findFirst()
                    .orElseThrow(() -> invalid("No MCP Server is registered as '" + t.server() + "'"));
            if (!server.authMode().callsAsPerson()) {
                throw invalid("The MCP Server '" + t.server() + "' is not called with each person's own credential, so it "
                        + "cannot tell who decides");
            }
        }
    }

    private static void checkLimit(String field, Integer limit) {
        if (limit != null && limit < 1) {
            throw invalid(field + " must be 1 or more; leave it out for no limit");
        }
    }

    private void requireGroup(Long id) {
        if (groups.live(id).isEmpty()) {
            throw invalid("No Group " + id);
        }
    }

    private static boolean unread(AskOrder order) {
        return order.definition().everyoneAsks() == null
                || order.definition().steps().stream().anyMatch(s -> s.counts() == WaitCounts.UNREAD);
    }

    private void writeSteps(Long orderId, AskOrder.Definition definition) {
        List<AskOrder.Step> all = definition.steps();
        for (int i = 0; i < all.size(); i++) {
            AskOrder.Step step = all.get(i);
            steps.save(new QuringAskOrderStep(orderId, i + 1, step));
            for (int p = 0; p < step.people().size(); p++) {
                people.save(new QuringAskOrderPerson(orderId, i + 1, p + 1, step.people().get(p)));
            }
        }
        for (int i = 0; i < definition.tools().size(); i++) {
            tools.save(new QuringAskOrderTool(orderId, i + 1, definition.tools().get(i)));
        }
    }

    private AskOrder read(QuringAskOrder row) {
        Map<Integer, List<String>> named = new TreeMap<>();
        people.findByOrderId(row.getOrderId())
                .forEach(p -> named.computeIfAbsent(p.getStepNo(), n -> new ArrayList<>()).add(p.getUserId()));
        List<AskOrder.Step> all = steps.findByOrderId(row.getOrderId()).stream()
                .map(s -> new AskOrder.Step(named.get(s.getStepNo()), s.getGroupId(), s.getWaitMinutes(), s.getCounts()))
                .toList();
        Boolean everyone = row.getAskers() == AskerKind.UNREAD ? null : row.getAskers() == AskerKind.EVERYONE;
        return new AskOrder(row.getOrderId(), row.getRevision(), new AskOrder.Definition(row.getName(),
                row.getDescription(), row.getUniverseId(), everyone, row.getAskerGroupId(), row.workHours(), all,
                tools.findByOrderId(row.getOrderId()).stream().map(t -> new AskOrder.Tool(t.getServer(), t.getTool())).toList(),
                row.getOpenLimit(), row.getDayLimit()),
                row.getUpdatedBy(), row.getUpdatedAt());
    }

    private AskOrder write(Supplier<AskOrder> work) {
        try {
            return tx.execute(s -> work.get());
        } catch (DataIntegrityViolationException e) {
            // 같은 이름을 다른 인스턴스가 먼저 적었다.
            throw nameTaken();
        }
    }

    private void require(String actor) {
        if (!permissions.admit(actor, AskOrderPermissions.ASK_ORDER_MANAGE)) {
            throw new Refused();
        }
    }

    private void record(String actor, Long id, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.ASK_ORDER_CHANGED,
                "ask-order:" + id, null, kind, null, null));
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static Rejected invalid(String message) {
        return new Rejected(false, message);
    }

    private static Rejected nameTaken() {
        return invalid("Another Ask Order has this name");
    }

    private static Rejected changedMeanwhile() {
        return invalid("Someone else changed or deleted this Ask Order meanwhile. Read it again.");
    }
}
