package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.remotedir.ServerManagers;
import com.daquv.quviagent.words.Words;

/** 서버 화면의 사내 박스 스위치 — 박스 관리자가 박스 하나 또는 사람 하나의 스위치를 켜고 끈다. */
@Component
class BoxSwitchesArea implements SettingArea {

    private final ServerManagers managers;

    BoxSwitchesArea(ServerManagers managers) {
        this.managers = managers;
    }

    @Override
    public String name() {
        return "box-switches";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "The agent's stop switches on internal boxes: one per box (off refuses every call on that box) and one per "
                + "person (off refuses every call of that person on any internal box). A switch never set is on; nobody sets "
                + "their own";
    }

    @Override
    public String screen() {
        return "Servers, internal boxes";
    }

    @Override
    public boolean mayRead(String person) {
        return managers.managesBoxes(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("box", "string", "The internal box's host name — give this or 'person'"),
                SettingField.of("person", "string", "The account id whose switch is set — give this or 'box'"),
                SettingField.required("enabled", "boolean", "true turns the switch on, false off"));
    }

    @Override
    public Object read(String person) {
        ServerManagers.BoxesView v = managers.boxes(person);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reachFileReadable", v.available());
        out.put("boxes", v.boxes().stream().map(b -> Map.of("box", b.host(), "enabled", b.enabled())).toList());
        out.put("people", v.people().stream().map(p -> Map.of("person", p.userId(), "enabled", p.enabled())).toList());
        return out;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Target target = target(edit);
        boolean enabled = enabled(edit);
        if (!target.box() && target.name().equals(person)) {
            throw SettingRefusal.forbidden("nobody sets their own switch; stop your own calls in the desktop app");
        }
        ServerManagers.BoxesView v = managers.boxes(person);
        Boolean now = target.box()
                ? v.boxes().stream().filter(b -> b.host().equals(target.name())).map(ServerManagers.BoxRow::enabled)
                        .findFirst().orElse(null)
                : v.people().stream().filter(p -> p.userId().equals(target.name()))
                        .map(ServerManagers.PersonSwitch::enabled).findFirst().orElse(true);
        if (now == null) {
            throw SettingRefusal.invalid("no internal box named '" + target.name() + "'");
        }
        List<ConfirmCard.Change> changes = list();
        if (now != enabled) {
            changes.add(changeNamed((target.box() ? "box switch · " : "person switch · ") + target.name(),
                    Words.say(target.box() ? "card.item.box-switches.box" : "card.item.box-switches.person"), now, enabled));
        }
        String who = target.box() ? target.name()
                : v.people().stream().filter(p -> p.userId().equals(target.name())).findFirst()
                .map(p -> SystemAdminArea.named(p.userId(), p.name())).orElse(target.name());
        String effect = enabled ? null : Words.say(target.box() ? "card.effect.box-switches.boxOff"
                : "card.effect.box-switches.personOff", "target", who);
        return new SettingPlan(who, changes, effect, null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Target target = target(edit);
        boolean enabled = enabled(edit);
        return ServerAreas.answer(target.box()
                ? managers.setBoxSwitch(person, target.name(), enabled)
                : managers.setPersonSwitch(person, target.name(), enabled));
    }

    private record Target(boolean box, String name) {}

    private static Target target(SettingEdit edit) {
        String box = text(edit, "box");
        String who = text(edit, "person");
        boolean hasBox = box != null && !box.isEmpty();
        boolean hasPerson = who != null && !who.isEmpty();
        if (hasBox == hasPerson) {
            throw SettingRefusal.missing("give exactly one of 'box' and 'person'");
        }
        return hasBox ? new Target(true, box) : new Target(false, who);
    }

    private static boolean enabled(SettingEdit edit) {
        String v = text(edit, "enabled");
        if (!"true".equalsIgnoreCase(v) && !"false".equalsIgnoreCase(v)) {
            throw SettingRefusal.invalid("'enabled' must be true or false");
        }
        return Boolean.parseBoolean(v);
    }
}
