package com.daquv.quviagent.areas.settings;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.allowance.AllowanceSource;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/**
 * 한 사람이 해 둔 Allowance 의 한 목록과 거두기(BND-C3) — 경계마다의 것을 {@link AllowanceSource} 가 내놓는다. 누구나 자기 것을, 사람을 관리하는
 * Access Admin 은 남의 것도 읽고 거둔다. 만드는 길은 없다: 허용은 그 사람이 그 자리에서만 한다. 화면이 없다.
 */
@Component
class AllowancesArea implements SettingArea {

    private static final String ALL = "all";
    private static final String PERSON = "person";

    private final Accounts accounts;
    private final List<AllowanceSource> sources;
    private final AuditLog audit;

    AllowancesArea(Accounts accounts, List<AllowanceSource> sources, AuditLog audit) {
        this.accounts = accounts;
        this.sources = sources;
        this.audit = audit;
    }

    @Override
    public String name() {
        return "allowances";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "What the signed-in person allowed agents to do from then on without being asked, in one list: commands they "
                + "approved with 'do not ask again', the places they opened on their PC (which place, only the desktop app shows), and the "
                + "MCP Servers they connected as themselves. Each row says what "
                + "it is about, on which PC when it is one PC's, and since when. op delete withdraws one (id) or every one (id "
                + "'" + ALL + "'); from the next act the person is asked, or the server is not reached, until they allow it anew. "
                + "Their own is withdrawn at once, with no card: call it only when they asked for it. "
                + "Nothing here allows anything. An Access Admin reads another person's with their account id as id, without the "
                + "commands' text, and withdraws with field person";
    }

    @Override
    public String screen() {
        return "My allowances";
    }

    @Override
    public boolean mayRead(String person) {
        return accounts.usable(person).isPresent();
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(PERSON, "string", "delete, an Access Admin only: the account id of whose allowance it is; "
                + "left out, the signed-in person's own"));
    }

    @Override
    public Object read(String person) {
        return rows(person, true);
    }

    @Override
    public Object detail(String person, String id) {
        return rows(whose(person, id), person.equals(id));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String whose = whose(person, edit.text(PERSON));
        List<Map<String, Object>> chosen = chosen(edit, rows(whose, whose.equals(person)));
        List<ConfirmCard.Change> changes = chosen.stream().map(r -> {
            String about = " · " + r.get("where") + (r.containsKey("what") ? " · " + r.get("what") : "")
                    + (r.containsKey("pc") && !r.get("pc").equals(r.get("where")) ? " · " + r.get("pc") : "");
            return AreaSupport.changeNamed(r.get("kind") + about,
                    CardValue.code("allowanceKind", r.get("kind")).said() + about,
                    CardValue.word("allowed"), CardValue.word("withdrawn"));
        }).toList();
        String effect = Words.say("card.effect.allowances.delete");
        if (whose.equals(person)) {
            return new SettingPlan(null, changes, effect, null).leading(Words.say("card.lead.allowances.delete.own"));
        }
        return new SettingPlan(SystemAdminArea.named(whose, accounts.usable(whose).map(Account::name).orElse(null)), changes,
                effect, null);
    }

    @Override
    public boolean asks(String person, SettingEdit edit) {
        return !whose(person, edit.text(PERSON)).equals(person);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String whose = whose(person, edit.text(PERSON));
        long ended = chosen(edit, rows(whose, false)).stream().map(r -> String.valueOf(r.get("id"))).filter(id -> {
            int cut = id.indexOf(':');
            return sources.stream().filter(s -> s.kind().equals(id.substring(0, cut)))
                    .anyMatch(s -> s.withdraw(person, whose, id.substring(cut + 1)));
        }).count();
        return Map.of("withdrawn", ended);
    }

    private static List<Map<String, Object>> chosen(SettingEdit edit, List<Map<String, Object>> rows) {
        if (edit.id() == null) {
            throw SettingRefusal.missing("'id' is required: a row's id, or '" + ALL + "'");
        }
        List<Map<String, Object>> chosen = rows.stream().filter(r -> ALL.equals(edit.id()) || edit.id().equals(r.get("id"))).toList();
        if (chosen.isEmpty()) {
            throw SettingRefusal.precondition("no allowance '" + edit.id() + "' stands. Nothing was written.");
        }
        return chosen;
    }

    private List<Map<String, Object>> rows(String whose, boolean own) {
        return sources.stream().sorted((a, b) -> a.kind().compareTo(b.kind()))
                .flatMap(s -> s.of(whose, own).stream().map(a -> row(s.kind(), a))).toList();
    }

    private static Map<String, Object> row(String kind, AllowanceSource.Allowance a) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", kind + ":" + a.id());
        row.put("kind", kind);
        row.put("where", a.where());
        if (a.pc() != null) {
            row.put("pc", a.pc());
        }
        if (a.what() != null) {
            row.put("what", a.what());
        }
        if (a.since() != null) {
            row.put("since", a.since().toString());
        }
        return row;
    }

    // 없는 계정인지는 사람을 관리하지 않는 사람에게 말하지 않는다.
    private String whose(String person, String asked) {
        if (asked == null || asked.isBlank() || asked.strip().equals(person)) {
            return person;
        }
        if (accounts.usable(person).filter(a -> a.roles().contains(Role.ACCESS_ADMIN)).isEmpty()) {
            audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.PERMISSION_REFUSED,
                    "role:ACCESS_ADMIN", null, "NOT_HELD", null, null));
            throw SettingRefusal.forbidden("only an Access Admin reads or withdraws another person's allowances");
        }
        if (!accounts.isLive(asked.strip())) {
            throw SettingRefusal.invalid("no account '" + asked.strip() + "'");
        }
        return asked.strip();
    }
}
