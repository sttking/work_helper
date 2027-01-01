package com.daquv.quviagent.areas.context;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.longOf;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextAdmin;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Memory·Skill 화면의 배포 탭 — 대화에 올린 quvi version export 파일을 읽어 조직·Universe 항목의 Approval Request 로 올린다. 화면과 같은
 * System Admin 문이고, 사람의 개인 항목은 가져오지 않는다.
 */
@Component
class DeploymentImportArea implements SettingArea {

    static final long MAX_BYTES = 20L * 1024 * 1024;

    private final CustomContextAdmin admin;

    DeploymentImportArea(CustomContextAdmin admin) {
        this.admin = admin;
    }

    @Override
    public String name() {
        return "deployment-import";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "Imports the Memory and Skills of a data agent deployment's version export attached to this conversation (run): "
                + "each organization or Universe item becomes an Approval Request that someone who may decide still "
                + "approves; no person's own item is imported";
    }

    @Override
    public String screen() {
        return "Memory and Skills, Deployment tab";
    }

    @Override
    public boolean mayRead(String person) {
        return admin.importsFiles(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.importsFiles(person);
    }

    @Override
    public Optional<String> editGate() {
        return Optional.of("role:SYSTEM_ADMIN");
    }

    @Override
    public Set<String> ops() {
        return Set.of("run");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("file", "string", "The file's name as ls shows it — an export the person attached to "
                        + "this conversation"),
                SettingField.of("universeId", "number", "The Universe the export came from, when the file does not say"));
    }

    @Override
    public Object read(String person) {
        return Map.of("hint", "Attach a version export to the conversation and run this area with its file name");
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String file = require(edit, "file");
        JsonNode content = parse(edit, file);
        List<ConfirmCard.Change> changes = list();
        changes.add(change("file", null, CardValue.word("jsonFile", "file", file, "count",
                content.isObject() ? content.size() : 0)));
        changes.add(change("universeId", null, edit.values().containsKey("universeId") ? text(edit, "universeId")
                : CardValue.word("readFromFile")));
        return new SettingPlan(file, changes, Words.say("card.effect.deployment-import.run"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        JsonNode content = parse(edit, require(edit, "file"));
        return PersonalContextArea.guard(() -> {
            CustomContextApi.ImportResult result = admin.runImport(person, content, longOf(edit, "universeId"));
            return Map.of("requested", result.requested(), "skipped", result.skipped(), "warnings", result.warnings());
        });
    }

    private static JsonNode parse(SettingEdit edit, String file) {
        AreaFiles files = edit.files();
        if (files == null) {
            throw SettingRefusal.precondition("This turn has no conversation files; attach the export in a conversation "
                    + "that has a workspace.");
        }
        try {
            return JsonMappers.DEFAULT.readTree(files.read(file, MAX_BYTES));
        } catch (IOException e) {
            throw SettingRefusal.invalid("'" + file + "' is not valid JSON");
        }
    }
}
