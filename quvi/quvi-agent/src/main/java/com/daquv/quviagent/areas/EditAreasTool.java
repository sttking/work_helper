package com.daquv.quviagent.areas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.IssuedWords;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/**
 * 묶음 하나의 쓰기 도구 — 편집을 읽어 카드로 올리고, 그 턴을 연 사람이 누를 때에만 화면이 쓰는 서비스로 쓴다. 카드를 누르지 않으면
 * 아무것도 바뀌지 않는다. 영역이 묻지 않는다고 한 편집({@link SettingArea#asks})만 곧바로 쓴다.
 *
 * <p>불변식: 비밀 칸의 값은 이 도구의 인자·결과·로그 어디에도 없다 — 인자는 표지만 받고 값은 카드의 입력칸에서 결정과 함께 오거나,
 * 원격 서버의 명령이 암호화해 낸 것을 승인 뒤에 연다(카드에 길이를 적을 때 한 번 열고 버린다). 값이
 * 비밀처럼 생긴 칸은 비밀이 아니라고 선언된 칸이라도 받지 않는다.
 */
@Slf4j
public final class EditAreasTool implements ToolHandler {

    private final SettingBundle bundle;
    private final SettingAreas areas;
    private final String person;
    private final ToolGate gate;
    private final AreaFiles files;

    public EditAreasTool(SettingBundle bundle, SettingAreas areas, String person, ToolGate gate) {
        this(bundle, areas, person, gate, null);
    }

    /**
     * @param person 그 턴을 연 계정 — null 이면 아무것도 쓰지 않는다
     * @param files  이 턴의 대화에 올라온 파일 — 작업 공간이 없는 턴이면 null
     */
    public EditAreasTool(SettingBundle bundle, SettingAreas areas, String person, ToolGate gate, AreaFiles files) {
        this.bundle = bundle;
        this.areas = areas;
        this.person = person;
        this.gate = gate;
        this.files = files;
    }

    public static ToolDefinition definition(SettingBundle bundle, SettingAreas areas) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("area", "op"));
        schema.put("properties", AreaDefinitions.editProperties(bundle, areas));
        return ToolDefinition.builder()
                .name(bundle.editTool())
                .description("Changes " + AreaDefinitions.what(bundle) + " by putting up a confirmation card the signed-in "
                        + "person must press — nothing is written until they do, and it is written as them with the "
                        + "roles and rules of the screen (NOT_AUTHORIZED: their roles do not open it; "
                        + "CONFIRMATION_REJECTED: they declined, nothing was written — do not call again unless they "
                        + "ask). Read the area with " + bundle.readTool() + " first for the `id` and the fields it takes, "
                        + "and change only what the person asked for. A request to set something is a call of this tool, "
                        + "also when this conversation set the same value before: only the call tells whether it still "
                        + "stands (NO_OP_EDIT: it does; nothing is asked or written). A secret field takes exactly {\"secret\": true}: "
                        + "the person types the value into the card, or, when the value stands on a server attached to this "
                        + "conversation, {\"sealed\": \"<id>\"}: a command there prints it encrypted and the person only "
                        + "approves (secretFromAServer in the area's read says how; prefer it to asking the person to copy). A secret "
                        + "in any other argument is refused and is to "
                        + "be treated as exposed, and a value the write makes (a password, a code) is shown to the "
                        + "person on the card, never to you. A picture field takes the name of a file in this conversation, "
                        + "or exactly {\"upload\": true} when there is none: the person picks the picture on the card. The "
                        + "person may also change a value you proposed there; the result then says what they put in. op test tries values without saving, with no card. "
                        + "An edit an area says needs no card is written at once")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return bundle.editTool().equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn, so nothing is "
                    + "written.");
        }
        try {
            return run(control, toolCallId, arguments == null ? Map.of() : arguments);
        } catch (SettingRefusal e) {
            return ToolResponse.error(e.code(), e.getMessage());
        }
    }

    private String run(WorkflowControl control, String toolCallId, Map<String, Object> arguments) {
        String name = text(arguments.get("area"));
        String op = text(arguments.get("op"));
        if (name == null || op == null) {
            throw SettingRefusal.missing("'area' and 'op' are required");
        }
        SettingArea area = areas.find(bundle, name).orElseThrow(() -> SettingRefusal.invalid("No area '" + name
                + "'. Areas: " + String.join(", ", areas.in(bundle).stream().map(SettingArea::name).toList())));
        if (!area.mayEdit(person)) {
            throw areas.editClosed(area, person, "The " + area.screen() + " screen does not let this person's roles "
                    + "change this. Nothing was written.");
        }
        if (!area.ops().contains(op)) {
            throw SettingRefusal.invalid("This area takes the ops " + String.join(", ", area.ops().stream().sorted()
                    .toList()) + ", not '" + op + "'");
        }
        Map<String, Object> values = valuesOf(arguments.get("values"));
        List<String> secretFields = checkFields(area, values);
        Map<String, String> sealed = sealedIds(values);
        if ("test".equals(op)) {
            if (!secretFields.isEmpty() || !sealed.isEmpty()) {
                throw SettingRefusal.invalid("op \"test\" runs without a card, so it takes no secret field; it tries "
                        + "what is stored");
            }
            return ToolResponse.success(area.test(person, new SettingEdit(op, text(arguments.get("id")), values,
                    readOnce(files), gate.sessionId(), gate)));
        }
        List<String> origins = new ArrayList<>();
        Map<String, String> readOn = new LinkedHashMap<>();
        sealed.forEach((field, sealedId) -> {
            SealedAccounts.OpenedValue read = open(area, field, sealedId);
            readOn.put(field, read.host());
            origins.add(Words.say("card.sealedFrom", "name", Words.say("card.item." + field), "count", read.value().length(),
                    "host", read.host(), "command", AreaSupport.command(read.command())));
        });
        SettingEdit edit = new SettingEdit(op, text(arguments.get("id")), marked(values, sealed.keySet()), readOnce(files),
                gate.sessionId(), gate, readOn);
        SettingPlan plan = area.plan(person, edit);
        if (plan.changes().isEmpty() && secretFields.isEmpty() && sealed.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Nothing would change. Nothing was written.");
        }
        // 대화 밖의 문에서는 첫 호출로 쓰지 않는다(AGH-I41) — 거기서는 이런 편집도 묻는다.
        if (gate.sessionId() != null && secretFields.isEmpty() && sealed.isEmpty() && !area.asks(person, edit)) {
            return write(name, area, edit, null, CardSecrets.NONE, Map.of(), Map.of());
        }
        List<String> summary = new ArrayList<>();
        summary.add(plan.lead() != null ? plan.lead()
                : Words.say("card.lead." + area.name() + "." + op, "target", plan.target()));
        if (plan.effect() != null) {
            summary.add(plan.effect());
        }
        summary.addAll(origins);
        plan.issues().forEach(issued -> summary.add(IssuedWords.before(issued)));
        SettingEdits edits = new SettingEdits(area, person, edit);
        ConfirmCard card = new ConfirmCard(summary, edits.editable(plan), plan.warning(), secretFields, plan.issues())
                .withSecretNames(namesOf(secretFields));
        if (!edits.isEmpty()) {
            card = card.withEdits(edits);
        }
        if (plan.preview() == null) {
            return confirm(control, toolCallId, name, area, edit, card, edits, sealed);
        }
        CardPreview.Place place = new CardPreview.Place(gate.sessionId(), control.workflowId(),
                "preview-" + UUID.randomUUID(), person);
        if (!plan.preview().put(place)) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The preview could not be put on the card, so "
                    + "nothing was asked and nothing was written.");
        }
        try {
            return confirm(control, toolCallId, name, area, edit, card.withPreview(
                    new Entry.Confirmation.Preview(place.sessionId(), place.workflowId(), place.callId())), edits, sealed);
        } finally {
            plan.preview().drop(place);
        }
    }

    private static Map<String, String> namesOf(List<String> secretFields) {
        Map<String, String> names = new LinkedHashMap<>();
        secretFields.forEach(field -> names.put(field, Words.say("card.item." + field)));
        return names;
    }

    // 카드가 보인 것이 저장되는 것이다 — 기다리는 사이에 파일이 바뀌어도 처음 읽은 것을 쓴다.
    private static AreaFiles readOnce(AreaFiles files) {
        if (files == null) {
            return null;
        }
        Map<String, byte[]> held = new ConcurrentHashMap<>();
        return (name, maxBytes) -> held.computeIfAbsent(name, n -> files.read(n, maxBytes));
    }

    private String confirm(WorkflowControl control, String toolCallId, String name, SettingArea area, SettingEdit edit,
                           ConfirmCard card, SettingEdits edits, Map<String, String> sealed) {
        return gate.confirmEditedThenWrite(control, toolCallId, bundle.editTool(), card,
                (secrets, edited) -> write(name, area, edit, edits, secrets, edited, sealed));
    }

    /**
     * @param edits  카드에서 고칠 수 있는 값 — 카드 없이 쓰면 null 이고, 그때 {@code edited} 는 비어 있다
     * @param sealed 암호화된 것을 가리킨 비밀 칸과 그 id
     */
    private String write(String name, SettingArea area, SettingEdit edit, SettingEdits edits, CardSecrets secrets,
                         Map<String, Object> edited, Map<String, String> sealed) {
        try {
            // 카드를 누른 사람의 권한을 누른 때에 다시 본다 — 읽은 뒤 역할이 바뀌었을 수 있다.
            if (!area.mayEdit(person)) {
                SettingRefusal closed = areas.editClosed(area, person, "This person's roles no longer open this. "
                        + "Nothing was written.");
                return ToolResponse.error(closed.code(), closed.getMessage());
            }
            // 카드가 기다리는 동안 값을 들고 있지 않는다 — 같은 id 는 같은 글이라 여기서 다시 연다.
            sealed.forEach((field, id) -> {
                SealedAccounts.OpenedValue read = open(area, field, id);
                secrets.put(field, read.value());
                log.info("[setting] {}/{} is written from what call={} on {} printed encrypted", name, field, read.callId(),
                        read.host());
            });
            Object result = area.apply(person, edited.isEmpty() ? edit : edits.merged(edited), secrets);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", edited.isEmpty() ? "Saved." : "Saved with what the person put in on the card instead of "
                    + "what you proposed: see changedByPerson.");
            if (!edited.isEmpty()) {
                data.put("changedByPerson", edited);
            }
            data.put("result", result);
            // 이 결과는 대화에 남아, 그 뒤 화면이나 다른 대화가 바꾼 값을 지금 값으로 답하게 한다 — 설명보다 가까운 여기서 말한다.
            data.put("standsAsOf", AreaDefinitions.standsAsOf(bundle));
            return ToolResponse.success(data);
        } catch (SettingRefusal e) {
            return ToolResponse.error(e.code(), e.getMessage());
        } catch (RuntimeException e) {
            // 예외 글에는 값이 들어 있을 수 있다 — 종류만 남긴다.
            log.warn("setting {} could not be written: {}", name, e.getClass().getSimpleName());
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The setting could not be written. Nothing "
                    + "was changed that this card promised.");
        }
    }

    private SealedAccounts.OpenedValue open(SettingArea area, String field, String id) {
        SealedAccounts.OpenedValue read = areas.sealed() == null ? null
                : areas.sealed().openValue(gate.sessionId(), person, id, area.name(), field).orElse(null);
        if (read == null) {
            // 첫 줄에 자리 대신 값이 왔을 수 있다 — 무엇이 적혀 있었는지 말하지 않는다.
            throw SettingRefusal.invalid("No command this person ran on an attached server in this conversation within the last "
                    + "hour printed a text with that id which this server can open and whose first line is '" + area.name() + "/"
                    + field + "' (an output over 16 KB is cut and does not open). Nothing was written. " + bundle.readTool()
                    + " of this area says how to make one, in secretFromAServer");
        }
        if (read.value().isBlank()) {
            throw SettingRefusal.invalid("The encrypted text for '" + field + "' holds no value: the command that should have "
                    + "printed it printed nothing. Nothing was written");
        }
        if (read.value().length() > CardSecrets.MAX_LENGTH) {
            throw SettingRefusal.invalid("The value for '" + field + "' is longer than the " + CardSecrets.MAX_LENGTH
                    + " characters a secret field takes. Nothing was written");
        }
        return read;
    }

    private static Map<String, String> sealedIds(Map<String, Object> values) {
        Map<String, String> ids = new LinkedHashMap<>();
        values.forEach((field, value) -> {
            String id = SettingEdit.sealedId(value);
            if (id != null) {
                ids.put(field, id);
            }
        });
        return ids;
    }

    // 영역은 비밀 칸을 표지로만 안다 — 값이 어디서 오는지는 SettingEdit.secretFrom 이 말한다.
    private static Map<String, Object> marked(Map<String, Object> values, Set<String> sealed) {
        Map<String, Object> out = new LinkedHashMap<>(values);
        sealed.forEach(field -> out.put(field, SettingEdit.SECRET_MARKER));
        return out;
    }

    /** 칸을 선언과 맞춰 본다 — 비밀 칸은 표지나 암호화된 것의 id 만, 그 밖의 칸은 비밀처럼 생기지 않은 값만. 카드에서 사람이 칠 비밀 칸의 이름을 돌려준다. */
    private static List<String> checkFields(SettingArea area, Map<String, Object> values) {
        Map<String, SettingField> declared = new LinkedHashMap<>();
        area.fields().forEach(f -> declared.put(f.name(), f));
        List<String> secretFields = new ArrayList<>();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            SettingField field = declared.get(e.getKey());
            if (field == null) {
                throw SettingRefusal.invalid("No field '" + e.getKey() + "' in this area. Fields: "
                        + String.join(", ", declared.keySet()));
            }
            if (SettingEdit.isUploadMarker(e.getValue()) && !field.picture()) {
                throw SettingRefusal.invalid("'" + field.name() + "' is not a picture field");
            }
            if (field.secret()) {
                if (SettingEdit.sealedId(e.getValue()) != null) {
                    continue;
                }
                if (!SettingEdit.isSecretMarker(e.getValue())) {
                    throw SettingRefusal.invalid("'" + field.name() + "' is a secret field: pass exactly {\"secret\": "
                            + "true} and let the person type the value into the card, or {\"sealed\": \"<id>\"} with the 20 "
                            + "hexadecimal digits a command on an attached server printed. Any other value sent here is "
                            + "exposed — tell the person to treat it as exposed and replace it.");
                }
                secretFields.add(field.name());
            } else {
                if (SettingEdit.isSecretMarker(e.getValue()) || SettingEdit.sealedId(e.getValue()) != null) {
                    throw SettingRefusal.invalid("'" + field.name() + "' is not a secret field");
                }
                String found = SecretValues.firstSecretLooking(field.name(), e.getValue());
                if (found != null) {
                    throw SettingRefusal.invalid("The value of '" + found + "' looks like a secret, and '" + field.name()
                            + "' is not declared secret. It was not taken. Tell the person to treat it as exposed; "
                            + "a secret goes only into a secret field, typed into the card.");
                }
            }
        }
        return secretFields;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> valuesOf(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (raw instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw SettingRefusal.invalid("'values' must be an object");
    }

    private static String text(Object v) {
        return v instanceof String s && !s.isBlank() ? s.strip() : null;
    }
}
