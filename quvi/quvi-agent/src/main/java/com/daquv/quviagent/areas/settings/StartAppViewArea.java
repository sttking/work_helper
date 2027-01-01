package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.words.Words;

/** 로그인하면 열리는 앱의 모양의 배포 기본 — 화면은 없고 대화에서만 바꾼다. 사람마다 고르는 것은 my-preferences 다. */
@Component
class StartAppViewArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    StartAppViewArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "start-app-view";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "How the first screen, the app that opens at sign-in, is shown to everyone in this deployment who has not chosen for "
                + "themselves: with the sidebar (normal, unless changed here), filling the browser window, or full screen. "
                + "One person's own choice is startAppView in area my-preferences";
    }

    @Override
    public String screen() {
        return "Deployment settings, The app that opens at sign-in";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("view", "string", "normal: with the sidebar and the app's head; fill: the app "
                + "alone fills the browser window; fullscreen: the whole monitor, from the person's first press, and fill "
                + "until then").oneOf(UserSettingService.choicesOf(UserSettingService.START_APP_VIEW)));
    }

    @Override
    public Object read(String person) {
        return Map.of("view", settings.startAppView(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        changed(changes, "view", CardValue.code("view", settings.startAppView(person)), CardValue.code("view", view(edit)));
        return new SettingPlan(null, changes, Words.say("card.effect.nextOpen"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return Map.of("view", settings.changeStartAppView(person, view(edit)));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static String view(SettingEdit edit) {
        String view = text(edit.value("view"));
        if (view == null || view.isBlank()) {
            throw SettingRefusal.missing("'view' is required");
        }
        return view;
    }
}
