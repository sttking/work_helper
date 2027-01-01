package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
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
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.remotedir.ServerManagers;
import com.daquv.quviagent.words.Words;

/**
 * 서버 화면의 항상 승인받기 패턴 — 고객사 도메인의 것은 도메인 관리자가, 사내 박스의 것은 박스 관리자가 더하고 뺀다. 패턴은 묻는 것을 더할 뿐이다.
 */
@Component
class AlwaysAskArea implements SettingArea {

    private final ServerManagers managers;

    AlwaysAskArea(ServerManagers managers) {
        this.managers = managers;
    }

    @Override
    public String name() {
        return "always-ask";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "A server's always-ask patterns: plain text, not a regular expression, of at most " + AlwaysAskPatterns.MAX
                + " characters; a command, a path or a start directory on that server containing one is asked of the "
                + "person whatever else the command rules say. A domain manager adds and removes a customer domain's, a box "
                + "manager an internal box's. A pattern only adds asks";
    }

    @Override
    public String screen() {
        return "Servers, always-ask patterns";
    }

    @Override
    public boolean mayRead(String person) {
        return managers.managesDomains(person) || managers.managesBoxes(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("domain", "string", "The customer domain's name — give this or 'box'"),
                SettingField.of("box", "string", "The internal box's host name — give this or 'domain'"),
                SettingField.required("pattern", "string", "The plain text to always ask, at most " + AlwaysAskPatterns.MAX
                        + " characters"));
    }

    @Override
    public Object read(String person) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (managers.managesDomains(person)) {
            Map<String, List<String>> domains = new LinkedHashMap<>();
            managers.view(person).rows().stream().filter(r -> r.customer() != null)
                    .forEach(r -> domains.put(r.customer().name(), r.customer().alwaysAsk()));
            out.put("domains", domains);
        }
        if (managers.managesBoxes(person)) {
            Map<String, List<String>> boxes = new LinkedHashMap<>();
            managers.boxes(person).boxes().forEach(b -> boxes.put(b.host(), b.alwaysAsk()));
            out.put("boxes", boxes);
        }
        return out;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Target target = target(edit);
        String pattern = require(edit, "pattern");
        if (pattern.length() > AlwaysAskPatterns.MAX) {
            throw SettingRefusal.invalid("a pattern is at most " + AlwaysAskPatterns.MAX + " characters");
        }
        if (target.box() ? !managers.managesBoxes(person) : !managers.managesDomains(person)) {
            throw SettingRefusal.forbidden(target.box() ? "only a box manager sets an internal box's patterns"
                    : "only a domain manager sets a customer domain's patterns");
        }
        List<String> now = target.box()
                ? managers.boxes(person).boxes().stream().filter(b -> b.host().equals(target.name()))
                        .map(ServerManagers.BoxRow::alwaysAsk).findFirst().orElse(null)
                : managers.view(person).rows().stream().map(ServerManagers.ServerRow::customer)
                        .filter(c -> c != null && c.name().equals(target.name())).map(ServerManagers.CustomerServer::alwaysAsk)
                        .findFirst().orElse(null);
        if (now == null) {
            throw SettingRefusal.invalid("no " + (target.box() ? "internal box" : "customer domain") + " named '" + target.name() + "'");
        }
        List<ConfirmCard.Change> changes = list();
        if ("delete".equals(edit.op())) {
            if (!now.contains(pattern)) {
                throw SettingRefusal.invalid("'" + pattern + "' is not a pattern of " + target.name());
            }
            changes.add(changeNamed("always-ask of " + target.name() + " · " + pattern, Words.say("card.item.pattern"),
                    pattern, CardValue.word("deleted")));
            return SettingPlan.of(target.name(), changes);
        }
        if (now.contains(pattern)) {
            throw SettingRefusal.invalid("'" + pattern + "' is already a pattern of " + target.name());
        }
        changes.add(change("pattern", null, pattern));
        return new SettingPlan(target.name(), changes,
                Words.say("card.effect.always-ask.add", "target", target.name()), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Target target = target(edit);
        String pattern = require(edit, "pattern");
        boolean add = !"delete".equals(edit.op());
        if (target.box()) {
            return ServerAreas.answer(add ? managers.addBoxPattern(person, target.name(), pattern)
                    : managers.removeBoxPattern(person, target.name(), pattern));
        }
        return ServerAreas.answer(add ? managers.addDomainPattern(person, target.name(), pattern)
                : managers.removeDomainPattern(person, target.name(), pattern));
    }

    private record Target(boolean box, String name) {}

    private static Target target(SettingEdit edit) {
        String domain = text(edit, "domain");
        String box = text(edit, "box");
        boolean hasDomain = domain != null && !domain.isEmpty();
        boolean hasBox = box != null && !box.isEmpty();
        if (hasDomain == hasBox) {
            throw SettingRefusal.missing("give exactly one of 'domain' and 'box'");
        }
        return hasBox ? new Target(true, box) : new Target(false, domain);
    }
}
