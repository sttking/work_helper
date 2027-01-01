package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.ChatSurface;
import com.daquv.quviagent.settings.ChatUiFloor;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 대화 화면 자리 탭 — 한 Universe 에서 SQL 편집기·SQL 단계·결과 내보내기·그림 첨부를 누구부터 여는가. */
@Component
class ChatSurfacesArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    ChatSurfacesArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "chat-surfaces";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.CHAT_SURFACE_CONFIGURE);
    }

    @Override
    public String summary() {
        return "Who each chat-screen spot (SQL editor, SQL steps, result export, image attachment) is open to in one "
                + "Universe, from nobody up to everyone";
    }

    @Override
    public String screen() {
        return "Deployment settings, Chat screen";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.required("universeId", "number", "The Universe the floor is of"),
                SettingField.required("surface", "string", "The spot").oneOf(ChatSurface.keys()),
                SettingField.required("floor", "string", "The narrowest group let in; a wider floor admits everyone a "
                        + "narrower one does").oneOf(ChatUiFloor.names()));
    }

    /** 읽을 때는 Universe 를 {@code id} 로 받는다 — 비우면 고를 수 있는 것 가운데 가장 작은 것. */
    @Override
    public Object read(String person) {
        return settings.chatSurfaces(person, null);
    }

    @Override
    public Object detail(String person, String id) {
        return settings.chatSurfaces(person, longValue("id", id));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Long universe = longValue("universeId", edit.value("universeId"));
        ChatSurface surface = ChatSurface.byKey(text(edit.value("surface")));
        if (universe == null || surface == null || edit.text("floor") == null) {
            throw SettingRefusal.missing("'universeId', 'surface' and 'floor' are required");
        }
        List<ConfirmCard.Change> changes = list();
        changed(changes, "floor",
                CardValue.code("floor", settings.chatSurfaces(person, universe).floors().get(surface.key())),
                CardValue.code("floor", edit.text("floor")));
        return SettingPlan.of(Words.say("card.value.surfaceOfUniverse", "universe", universe,
                "surface", CardValue.code("surface", surface.key()).said()), changes);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return settings.changeChatSurface(person, new DeploymentSettingsApi.ChatSurfaceChange(
                    longValue("universeId", edit.value("universeId")), text(edit.value("surface")),
                    edit.text("floor")));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
