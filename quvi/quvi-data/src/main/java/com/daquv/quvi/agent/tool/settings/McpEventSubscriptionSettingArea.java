package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.mcpevent.McpEventConditionService;
import com.daquv.quvi.service.mcpevent.McpEventRecipientSubscriptions;
import com.daquv.quvi.service.mcpevent.McpEventSubscriptions;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP Events 화면의 구독 — 운영자가 받는 곳을 구독하고(구독한 사람은 누른 운영자다), 이 Universe 의 어느 구독이든 끊는다. client 는
 * 자기만 구독하므로 client 구독을 만드는 길은 여기 없다.
 */
@Component
public class McpEventSubscriptionSettingArea implements SettingArea {

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    private final McpEventConditionService service;
    private final McpEventRecipientSubscriptions recipientSubscriptions;
    private final boolean enabled;

    public McpEventSubscriptionSettingArea(McpEventConditionService service,
                                           McpEventRecipientSubscriptions recipientSubscriptions,
                                           @Value("${quvi.mcp-event.enabled:false}") boolean enabled) {
        this.service = service;
        this.recipientSubscriptions = recipientSubscriptions;
        this.enabled = enabled;
    }

    @Override
    public String name() {
        return "eventSubscriptions";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "MCP Event subscriptions of this Universe: subscribe a Notification recipient to an approved, turned-on "
                + "event condition, or end any subscription.";
    }

    @Override
    public String screen() {
        return "MCP Events screen";
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public Set<String> ops() {
        return new LinkedHashSet<>(List.of(SettingEdit.ADD, SettingEdit.DELETE));
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("conditionId", "string").requiredOnAdd().note("add: the id of an approved, turned-on "
                        + "event condition from value.conditions."),
                SettingField.of("arguments", "object").note("add: subscription argument name → value, for the "
                        + "condition's parameters (value.conditions[].parameters). A parameter without defaultValue "
                        + "must be given; NUMBER takes a number, DATE takes YYYY-MM-DD."),
                SettingField.of("recipient", "string").requiredOnAdd().note("add: the name of a Notification "
                        + "recipient of this Universe from value.recipients. It gets the rows as the subscriber sees "
                        + "them, not filtered again by the Access Rules of whoever receives them; say so when the "
                        + "person chooses one."));
    }

    @Override
    public Object read(SettingScope scope) {
        String userId = scope.userId();
        ObjectNode out = MAPPER.createObjectNode();
        out.set("subscriptions", service.subscriptions(userId));
        out.set("recipients", recipientSubscriptions.recipients(userId));
        // 구독할 수 있는 조건 — 화면의 [받는 곳으로 구독] 이 고르기에 세우는 승인되고 켜진 것만.
        ArrayNode conditions = out.putArray("conditions");
        for (JsonNode c : service.list(userId).path("conditions")) {
            if (!subscribable(c)) continue;
            ObjectNode row = conditions.addObject();
            row.put("id", c.path("id").asText());
            row.put("name", c.path("name").asText());
            row.put("description", c.path("description").asText(null));
            row.set("parameters", c.path("parameters"));
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (!edit.values().isEmpty()) {
                throw SettingRefusal.invalid("op delete takes only id, no values: " + edit.values().keySet() + ".");
            }
            JsonNode s = subscriptionOf(scope, edit.id());
            Said who = describe(s);
            boolean recipient = "RECIPIENT".equals(s.path("mode").asText());
            return SettingPlan.of(who, List.of(ConfirmRequiredData.Change.of("subscription", who,
                    CardValue.word("value.ended")))).effect(Said.of(recipient
                    ? "effect.eventSubscriptions.deleteRecipient" : "effect.eventSubscriptions.deleteClient"));
        }
        return planSubscribe(scope, edit);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = scope.userId();
        if (SettingEdit.DELETE.equals(edit.op())) {
            subscriptionOf(scope, edit.id());
            service.cut(edit.id(), userId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", edit.id());
            out.put("ended", true);
            return out;
        }
        String id = recipientSubscriptions.subscribe(userId, edit.text("conditionId"), argumentsOf(edit),
                edit.text("recipient"));
        for (JsonNode s : service.subscriptions(userId)) {
            if (id.equals(s.path("id").asText())) return s;
        }
        return Map.of("id", id);
    }

    private SettingPlan planSubscribe(SettingScope scope, SettingEdit edit) {
        String userId = scope.userId();
        String conditionId = edit.text("conditionId");
        String recipient = edit.text("recipient") == null ? null : edit.text("recipient").strip();
        if (conditionId == null || conditionId.isBlank()) {
            throw SettingRefusal.missing("conditionId is required: an approved, turned-on event condition from "
                    + "value.conditions.");
        }
        if (recipient == null || recipient.isEmpty()) {
            throw SettingRefusal.missing("recipient is required: a Notification recipient name from value.recipients.");
        }
        JsonNode condition = null;
        List<String> live = new ArrayList<>();
        for (JsonNode c : service.list(userId).path("conditions")) {
            if (subscribable(c)) live.add(c.path("id").asText() + " " + c.path("name").asText());
            if (conditionId.equals(c.path("id").asText())) condition = c;
        }
        if (condition == null || !subscribable(condition)) {
            String why = condition == null ? "No event condition with id " + conditionId
                    : condition.path("name").asText() + (condition.path("enabled").asBoolean() ? " is not approved yet"
                    : " is turned off");
            throw SettingRefusal.invalid(why + " — a recipient subscribes to an approved, turned-on condition: "
                    + live + ".");
        }
        List<String> names = new ArrayList<>();
        recipientSubscriptions.recipients(userId).forEach(r -> names.add(r.path("name").asText()));
        if (!names.contains(recipient)) {
            throw SettingRefusal.invalid("`" + recipient + "` is not a Notification recipient of this Universe. "
                    + "Recipients: " + names + ".");
        }
        McpEventCondition definition = new McpEventCondition();
        definition.setName(condition.path("name").asText());
        definition.setParameters(MAPPER.convertValue(condition.path("parameters"),
                MAPPER.getTypeFactory().constructCollectionType(List.class, McpEventCondition.Parameter.class)));
        Map<String, Object> arguments;
        try {
            arguments = McpEventSubscriptions.normalized(definition, argumentsOf(edit));
        } catch (RuntimeException e) {
            throw SettingRefusal.invalid("arguments: " + e.getMessage() + ". Parameters of " + definition.getName()
                    + ": " + condition.path("parameters") + ".");
        }
        String name = definition.getName();
        List<ConfirmRequiredData.Change> changes = List.of(
                ConfirmRequiredData.Change.named("event", Said.of("item.conditionId"), null, name),
                ConfirmRequiredData.Change.of("arguments", null,
                        arguments.isEmpty() ? CardValue.word("value.arguments.none")
                                : new CardValue(arguments.toString(), pairs(arguments), false)),
                ConfirmRequiredData.Change.of("recipient", null, recipient));
        String target = name + " → " + recipient;
        if (exists(scope, name, recipient, arguments)) {
            return SettingPlan.of(target, changes).lead(Said.of("lead.eventSubscriptions.addAgain", "target", target))
                    .effect(Said.of("effect.eventSubscriptions.addAgain"));
        }
        return SettingPlan.of(target, changes).effect(Said.of("effect.eventSubscriptions.add"));
    }

    private boolean exists(SettingScope scope, String eventName, String recipient, Map<String, Object> arguments) {
        JsonNode wanted = MAPPER.valueToTree(arguments);
        for (JsonNode s : service.subscriptions(scope.userId())) {
            if ("RECIPIENT".equals(s.path("mode").asText()) && scope.userId().equals(s.path("userId").asText())
                    && eventName.equals(s.path("eventName").asText()) && recipient.equals(s.path("recipient").asText())
                    && wanted.equals(s.path("arguments"))) {
                return true;
            }
        }
        return false;
    }

    private JsonNode subscriptionOf(SettingScope scope, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a subscription id from ReadQuFeed area eventSubscriptions.");
        }
        for (JsonNode s : service.subscriptions(scope.userId())) {
            if (id.equals(s.path("id").asText())) return s;
        }
        throw SettingRefusal.notFound("subscription", id);
    }

    private static JsonNode argumentsOf(SettingEdit edit) {
        Object v = edit.value("arguments");
        if (v != null && !(v instanceof Map<?, ?>)) {
            throw SettingRefusal.invalid("arguments is an object: subscription argument name → value.");
        }
        return v == null ? null : MAPPER.valueToTree(v);
    }

    private static boolean subscribable(JsonNode c) {
        return "ACTIVE".equals(c.path("state").asText()) && c.path("enabled").asBoolean();
    }

    private static Said describe(JsonNode s) {
        String mode = s.path("mode").asText();
        Map<String, Object> arguments = s.path("arguments").isObject()
                ? MAPPER.convertValue(s.path("arguments"), new TypeReference<LinkedHashMap<String, Object>>() { })
                : Map.of();
        return Said.of("target.eventSubscriptions", "event", s.path("eventName").asText(),
                "arguments", arguments.isEmpty() ? Said.of("value.arguments.none") : pairs(arguments),
                "user", s.path("userId").asText(),
                "to", "RECIPIENT".equals(mode)
                        ? Said.of("value.subscription.recipient", "name", s.path("recipient").asText())
                        : mode.isEmpty() ? Said.of("value.none") : CardValue.code("subscription.mode", mode).said());
    }

    private static Said pairs(Map<String, Object> arguments) {
        return Said.list(arguments.entrySet().stream()
                .map(e -> Said.of("value.pair", "name", e.getKey(), "value", String.valueOf(e.getValue()))).toList());
    }
}
