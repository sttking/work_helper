package com.daquv.quviagent.session;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.daquv.quviagent.askorder.Ask;
import com.daquv.quviagent.askorder.AskOrder;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.AskText;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;

/**
 * 사람들에게 Ask Order 의 순서대로 묻는다. 확인 카드를 세우지 않는다 — 누구에게 묻는지는 권한을 받은 사람이 Ask Order 를 만들 때 승인했고,
 * 에이전트는 그 이름만 고른다.
 */
public final class AskInOrderTool implements ToolHandler {

    public static final String NAME = "AskInOrder";
    static final int QUESTION_MAX = 1_000;
    static final int REASON_MAX = 1_000;
    static final int ABOUT_MAX = 200;
    static final int OPTION_MAX = 100;
    static final int OPTIONS_MAX = 6;
    static final int ARGUMENTS_MAX = 20_000;
    private static final List<String> OPERATIONS = List.of("orders", "start", "list", "withdraw");
    // 받는 사람이 볼 수 있는지 서버가 모르는 조회 결과가 표째로 건너가지 않게 한다.
    private static final Pattern TABLE = Pattern.compile("(?m)^\\s*\\|?\\s*:?-{3,}:?\\s*\\||```|<table", Pattern.CASE_INSENSITIVE);

    private final AskOrders orders;
    private final Asks asks;
    private final AskCards cards;
    private final SessionWaits waits;
    private final String sessionId;
    private final String person;
    private final Long universeId;
    private final ZoneId zone;

    AskInOrderTool(AskOrders orders, Asks asks, AskCards cards, SessionWaits waits, String sessionId, String person,
                   Long universeId, ZoneId zone) {
        this.orders = orders;
        this.asks = asks;
        this.cards = cards;
        this.waits = waits;
        this.sessionId = sessionId;
        this.person = person;
        this.universeId = universeId;
        this.zone = zone;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("operation", Map.of("type", "string", "enum", OPERATIONS, "description",
                "orders: the Ask Orders you may ask by. start: ask. list: what this conversation has asked and is still "
                        + "open, and whom it has reached. withdraw: take back one that is no longer needed"));
        properties.put("order", text(100, "start: the name of the Ask Order, from orders"));
        properties.put("about", text(ABOUT_MAX, "start: what the question is about, in one line that is the same whenever "
                + "the same thing is asked: a name or an id. If it is being asked already, that ask is returned"));
        properties.put("question", text(QUESTION_MAX, "start: one question to a person who does not know this "
                + "conversation, in their language. Plain words and links only"));
        properties.put("reason", text(REASON_MAX, "start: why you ask, and what you have looked up already. Shown to them"));
        properties.put("options", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items",
                Map.of("type", "string", "maxLength", OPTION_MAX), "description",
                "start: answers to pick from. They may always write their own. Leave it out for an open question"));
        properties.put("server", text(64, "start, for a decision: the MCP server of the tool, as orders gives it"));
        properties.put("tool", text(255, "start, for a decision: the tool that carries out the answer, one of those orders "
                + "gives for this Ask Order. Each person asked calls it with their own rights when they open the card, the "
                + "server puts its own question to them, and what they press is carried out under their name. Leave it out "
                + "to only learn something"));
        properties.put("arguments", Map.of("type", "object", "description", "start, for a decision: the tool's arguments"));
        properties.put("askId", text(32, "withdraw: which one, from start or list"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("operation"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Asks other people a question in the order an Ask Order sets: the first is asked, and when "
                        + "nobody has answered in the time the order gives, the next is asked too. The first answer ends it. "
                        + "Use it only when you need something that only such a person knows or decides, after you have "
                        + "looked for it yourself; never to report progress, and never for a question to the person you work "
                        + "for (AskUserQuestion). You pick the Ask Order by its name; whom it asks and for how long is not "
                        + "yours to choose or change. It asks for no confirmation: a card stands before those people that "
                        + "says whose agent asks. They may not be allowed to see what you see: put no figures, rows or "
                        + "contents of data you looked up into it, only words and links, which open with their own rights. "
                        + "The answer comes to this conversation as its next turn, so do not wait in this turn and do not "
                        + "register it with WaitFor. You are told once if nobody has answered, and a late answer still "
                        + "comes. Silence is never an answer. A question only asks: a change its answer calls "
                        + "for still needs its own confirmation. When the answer is itself a change that a tool makes, ask "
                        + "for a decision instead: pass server, tool and arguments, and do not make the change yourself")
                .parameters(schema)
                .build();
    }

    private static Map<String, Object> text(int max, String description) {
        return Map.of("type", "string", "maxLength", max, "description", description);
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Map<String, Object> given = arguments == null ? Map.of() : arguments;
        try {
            return switch (String.valueOf(given.get("operation"))) {
                case "orders" -> ToolResponse.success(Map.of("orders",
                        orders.usable(person, universeId).stream().map(AskInOrderTool::shown).toList()));
                case "start" -> start(given);
                case "list" -> ToolResponse.success(Map.of("asks",
                        asks.openIn(sessionId, person).stream().map(this::shown).toList()));
                case "withdraw" -> withdraw(string(given, "askId", 32));
                default -> throw new IllegalArgumentException("'operation' is one of " + String.join(", ", OPERATIONS));
            };
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (AskOrders.Rejected e) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, e.getMessage() + " Nobody was asked.");
        } catch (SessionService.Rejected e) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, e.getMessage() + ". Nobody was asked.");
        }
    }

    private String start(Map<String, Object> given) {
        String about = string(given, "about", ABOUT_MAX);
        AskText text = new AskText(plain("question", string(given, "question", QUESTION_MAX)),
                plain("reason", string(given, "reason", REASON_MAX)), options(given.get("options")), decision(given));
        waits.refuseUnlessWaitable(sessionId, person);
        Asks.Started started = asks.start(new Asks.Request(sessionId, person, universeId, string(given, "order", 100),
                about, text.write()));
        try {
            waits.startAsk(sessionId, person, about, started.ask().id());
        } catch (RuntimeException e) {
            // 답이 와도 전할 길이 없는 물음을 남기지 않는다.
            asks.withdraw(started.ask().id(), sessionId, person);
            throw e;
        }
        cards.stand();
        Map<String, Object> result = new LinkedHashMap<>(shown(started.ask()));
        result.put("message", started.already()
                ? "The same thing was being asked already, so nobody was asked again. Its answer comes here too."
                : started.ask().asked().isEmpty()
                        ? "Registered. The first person is asked when their working hours begin; the answer comes here as "
                                + "the next turn."
                        : "Asked. The answer comes to this conversation as its next turn.");
        return ToolResponse.success(result);
    }

    private String withdraw(String askId) {
        long id;
        try {
            id = Long.parseLong(askId);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("this conversation has not asked " + askId);
        }
        if (!asks.withdraw(id, sessionId, person)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "this conversation has no open ask " + askId);
        }
        waits.dropAsk(sessionId, person, id);
        cards.settled(asks.find(id), null);
        return ToolResponse.success(Map.of("askId", askId, "withdrawn", true));
    }

    // 받는 사람이 부를 도구는 Ask Order 를 만든 사람이 정해 둔 것뿐이다 — 남을 속여 다른 것을 누르게 하지 못한다.
    private AskText.Decision decision(Map<String, Object> given) {
        if (given.get("tool") == null && given.get("server") == null && given.get("arguments") == null) {
            return null;
        }
        if (given.get("options") != null) {
            throw new IllegalArgumentException("'options' is for a question; what can be decided is the server's to show");
        }
        AskOrder.Tool tool = new AskOrder.Tool(string(given, "server", 64), string(given, "tool", 255));
        String name = string(given, "order", 100);
        AskOrder order = orders.usable(person, universeId).stream()
                .filter(o -> o.definition().name().equalsIgnoreCase(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no Ask Order '" + name + "' you may ask by"));
        if (!order.definition().tools().contains(tool)) {
            throw new IllegalArgumentException("the Ask Order '" + name + "' does not take decisions with " + tool.tool()
                    + " of " + tool.server() + ". Which tools it takes is a person's to change");
        }
        Object raw = given.get("arguments");
        if (raw != null && !(raw instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("'arguments' is an object");
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> m) {
            m.forEach((k, v) -> arguments.put(String.valueOf(k), v));
        }
        if (JsonMappers.DEFAULT.valueToTree(arguments).toString().length() > ARGUMENTS_MAX) {
            throw new IllegalArgumentException("'arguments' is at most " + ARGUMENTS_MAX + " characters");
        }
        return new AskText.Decision(tool.server(), tool.tool(), arguments);
    }

    private static List<String> options(Object given) {
        if (given == null) {
            return List.of();
        }
        if (!(given instanceof List<?> all) || all.size() > OPTIONS_MAX || !all.stream().allMatch(o -> o instanceof String s
                && !s.isBlank() && s.strip().length() <= OPTION_MAX)) {
            throw new IllegalArgumentException("'options' is a list of at most " + OPTIONS_MAX + " texts of 1 to " + OPTION_MAX
                    + " characters");
        }
        return all.stream().map(o -> plain("options", ((String) o).strip())).distinct().toList();
    }

    private static String plain(String name, String value) {
        if (TABLE.matcher(value).find()) {
            throw new IllegalArgumentException("'" + name + "' holds a table or a block. The people asked may not be allowed "
                    + "to see it: say it in words, or link to where they can open it with their own rights");
        }
        return value;
    }

    private static Map<String, Object> shown(AskOrder order) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", order.definition().name());
        row.put("description", order.definition().description());
        row.put("steps", order.definition().steps().size());
        row.put("decidesWith", order.definition().tools().isEmpty() ? null : order.definition().tools());
        row.values().removeIf(v -> v == null);
        return row;
    }

    private Map<String, Object> shown(Ask ask) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("askId", String.valueOf(ask.id()));
        // 같은 것을 다른 사람의 대화가 물었으면 그 글은 그 대화의 것이다.
        row.put("question", person.equals(ask.asker()) ? AskText.of(ask).question() : null);
        row.put("state", ask.state().name().toLowerCase(Locale.ROOT));
        row.put("asked", ask.asked().stream().map(a -> Map.of("person", a.person(), "at", local(a.at()), "said",
                a.passed() ? "not theirs to decide" : "nothing yet")).toList());
        row.put("nextStepAt", ask.nextAt() == null ? null : local(ask.nextAt()));
        row.values().removeIf(v -> v == null);
        return row;
    }

    private String local(LocalDateTime utc) {
        return utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone == null ? ZoneOffset.UTC : zone)
                .truncatedTo(ChronoUnit.MINUTES).toOffsetDateTime().toString();
    }

    private static String string(Map<String, Object> given, String name, int max) {
        if (!(given.get(name) instanceof String s) || s.isBlank()) {
            throw new IllegalArgumentException("'" + name + "' is required");
        }
        if (s.strip().length() > max) {
            throw new IllegalArgumentException("'" + name + "' is at most " + max + " characters");
        }
        return s.strip();
    }
}
