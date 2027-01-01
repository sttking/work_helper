package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changedNamed;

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
import com.daquv.quviagent.words.Words;

/** 보이스를 부르는 단축키의 배포 기본 — 화면은 없고 대화에서만 바꾼다. 사람마다 고르는 것은 my-preferences 다. */
@Component
class VoiceKeyArea extends SystemAdminArea {

    /** 두 영역이 같은 말로 알린다 — 이 키가 다른 프로그램에서 하던 일을 잃는다는 것까지. */
    static final String FORM = "Written like Ctrl+Shift+Space: Ctrl, Alt, Shift and Meta in this order, then Space, a letter, a "
            + "digit or F1 to F12; without Ctrl, Alt or Meta only F1 to F12, but not F6 alone. off: no key. In the desktop app it works in every "
            + "program, so what it does there is lost: Ctrl+Shift+Space selects the whole sheet in Excel, writes a non-breaking "
            + "space in Word and shows parameter hints in VS Code";

    /** 맥의 기본은 화면이 기기를 보고 정한다(quring-web voice/key.ts) — 여기 값으로는 보이지 않는다. */
    static final String ON_MAC = "On a Mac, Ctrl+Shift+Space that nobody chose is Ctrl+Shift+X instead, away from the keys macOS "
            + "switches the input source with";

    private final DeploymentSettingsOperations settings;

    VoiceKeyArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "voice-key";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "The key that calls the voice for everyone in this deployment who has not chosen one for themselves "
                + "(Ctrl+Shift+Space, unless changed here). One person's own choice is voiceKey in area my-preferences. " + ON_MAC;
    }

    @Override
    public String screen() {
        return "Deployment settings, The key that calls the voice";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("key", "string", FORM));
    }

    @Override
    public Object read(String person) {
        return Map.of("key", settings.voiceKey(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        changedNamed(changes, "key", Words.say("card.item.voice-key.key"),
                CardValue.code("voiceKey", settings.voiceKey(person)), CardValue.code("voiceKey", key(edit)));
        return new SettingPlan(null, changes, Words.say("card.effect.nextOpen"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return Map.of("key", settings.changeVoiceKey(person, key(edit)));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static String key(SettingEdit edit) {
        String key = text(edit.value("key"));
        if (key == null || key.isBlank()) {
            throw SettingRefusal.missing("'key' is required");
        }
        return key;
    }
}
