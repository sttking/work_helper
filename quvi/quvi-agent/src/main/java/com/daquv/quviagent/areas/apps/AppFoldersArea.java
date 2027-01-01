package com.daquv.quviagent.areas.apps;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changedNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.apps.AppAdmin;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.words.Words;

/** 내 앱 폴더 — 화면이 폴더를 한 번에 통째로 바꾸듯 목록 전체를 바꾼다. */
@Component
class AppFoldersArea extends AppsArea {

    AppFoldersArea(AppAdmin admin) {
        super(admin);
    }

    @Override
    public String name() {
        return "app-folders";
    }

    @Override
    public String summary() {
        return "How you sort your apps into folders: replace the whole list of folders (set). Read the current folders "
                + "first and send them all back with your change";
    }

    @Override
    public String screen() {
        return "Apps, folders";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("folders", "array", "The folders in full, each {id, name, appIds}; id is letters, digits, "
                        + "_ or - up to 40; a folder you leave out is removed"));
    }

    @Override
    public Object read(String person) {
        return guarded(() -> admin.mine(person).folders());
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<AppFolder> now = guarded(() -> admin.mine(person)).folders();
        List<AppFolder> wanted = folders(edit);
        List<ConfirmCard.Change> changes = list();
        ConfirmCard.Change all = change("folders", names(now), names(wanted));
        changes.add(all.from().equals(all.to()) ? all.unchanged() : all);
        Map<String, String> apps = appNames(person);
        for (AppFolder folder : wanted) {
            AppFolder before = now.stream().filter(f -> f.id().equals(folder.id())).findFirst().orElse(null);
            changedNamed(changes, "apps in folder " + folder.id(), Words.say("card.item.folderApps", "name", folder.name()),
                    before == null ? null : named(before.appIds(), apps), named(folder.appIds(), apps));
        }
        return SettingPlan.of(null, changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> admin.replaceFolders(person, folders(edit)));
    }

    private static List<String> names(List<AppFolder> folders) {
        return folders.stream().map(f -> f.name() + " (" + f.appIds().size() + ")").toList();
    }

    private static List<AppFolder> folders(SettingEdit edit) {
        if (!(edit.value("folders") instanceof List<?> items)) {
            throw SettingRefusal.missing("'folders' is required: the folders in full, each {id, name, appIds}");
        }
        List<AppFolder> out = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> m)) {
                throw SettingRefusal.invalid("each folder is {id, name, appIds}");
            }
            Object appIds = m.get("appIds");
            out.add(new AppFolder(m.get("id") == null ? null : String.valueOf(m.get("id")),
                    m.get("name") == null ? null : String.valueOf(m.get("name")),
                    appIds instanceof List<?> ids ? ids.stream().map(String::valueOf).toList() : List.of()));
        }
        return out;
    }
}
