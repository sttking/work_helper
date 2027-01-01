package com.daquv.quviagent.areas.people;

import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.group.PersonDirectory;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 사람을 찾고 태그할 때 별칭으로 쓰는 Request Attribute — 화면은 없고 대화에서만 정한다. */
@Component
class PersonAliasesArea extends PeopleArea {

    private static final String FIELD = "attributes";

    private final PersonDirectory directory;

    PersonAliasesArea(Accounts accounts, PersonDirectory directory) {
        super(accounts);
        this.directory = directory;
    }

    @Override
    public String name() {
        return "person-aliases";
    }

    @Override
    public String summary() {
        return "Which Request Attributes find and tag a person with @ beside their name and account, for example one that "
                + "holds a GitHub login; everyone signed in, and the model, then sees those values";
    }

    @Override
    public String screen() {
        return "none; it is set in conversation only";
    }

    @Override
    public boolean mayRead(String person) {
        return directory.mayChangeAliases(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return directory.mayChangeAliases(person);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of(ACCESS_ADMIN_GATE);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required(FIELD, "list", "Request Attribute names (replaces); an empty list stops it"));
    }

    @Override
    public Object read(String person) {
        return Map.of(FIELD, guarded(() -> directory.aliasAttributes(person)));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        changedNamed(changes, FIELD, Words.say("card.item.person-aliases.attributes"),
                guarded(() -> directory.aliasAttributes(person)), names(edit));
        return SettingPlan.of(null, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return Map.of(FIELD, guarded(() -> directory.changeAliasAttributes(person, names(edit))));
    }

    private static List<String> names(SettingEdit edit) {
        List<String> names = strings(edit, FIELD);
        if (names == null) {
            throw SettingRefusal.missing("'" + FIELD + "' is a list of Request Attribute names");
        }
        return names;
    }
}
