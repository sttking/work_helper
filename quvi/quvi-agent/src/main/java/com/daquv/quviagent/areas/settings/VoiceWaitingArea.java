package com.daquv.quviagent.areas.settings;

import java.util.LinkedHashMap;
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
import com.daquv.quviagent.settings.VoiceWaitingSetting;
import com.daquv.quviagent.words.Words;

/** 맡긴 일을 기다리게 하며 보이스가 하는 말의 배포 기본 — 화면은 없고 대화에서만 바꾼다. 사람마다 고르는 것은 my-preferences 다. */
@Component
class VoiceWaitingArea extends SystemAdminArea {

    static final String TAKING_ON = "Whether the voice says that it looks into something as it hands it to the agent. said: in a "
            + "few words; silent: it hands it on without a word";
    static final String STILL_AFTER = "After how many seconds the voice says that such work still takes a while: a whole number "
            + "from 5 to 3600, or off: never, and voiceStillEvery is then of no use";
    static final String STILL_EVERY = "Every how many seconds after that it says so again while the work goes on: a whole number "
            + "from 5 to 3600, or off: it says so once";
    /** 부탁 한마디가 칸 하나가 아니다 — 에이전트가 하나만 바꾸고 다 했다고 하지 않게 한다. */
    static final String TOGETHER = "No words of waiting at all is voiceTakingOn silent with voiceStillAfter off; only once a minute "
            + "is voiceStillAfter 60 with voiceStillEvery 60. Results, failures and what waits for the person are told whatever is "
            + "chosen. It holds at once, also for a voice that is on";

    private final DeploymentSettingsOperations settings;

    VoiceWaitingArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "voice-waiting";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "What the voice says to have people wait while the agent works on what they asked it, for everyone in this deployment "
                + "who has not chosen for themselves: that it looks into it (said, unless changed here), and once after 20 seconds "
                + "that it takes longer. One person's own choice has the same fields in area my-preferences";
    }

    @Override
    public String screen() {
        return "Deployment settings, What the voice says while work is under way";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(UserSettingService.VOICE_TAKING_ON, "string", TAKING_ON + ". " + TOGETHER)
                        .oneOf(UserSettingService.choicesOf(UserSettingService.VOICE_TAKING_ON)),
                SettingField.of(UserSettingService.VOICE_STILL_AFTER, "string", STILL_AFTER),
                SettingField.of(UserSettingService.VOICE_STILL_EVERY, "string", STILL_EVERY));
    }

    @Override
    public Object read(String person) {
        return fieldsOf(settings.voiceWaiting(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        VoiceWaitingSetting.Words now = settings.voiceWaiting(person);
        Map<String, String> before = fieldsOf(now);
        List<ConfirmCard.Change> changes = list();
        fieldsOf(asked(edit, now)).forEach((field, value) -> changed(changes, field, said(field, before.get(field)),
                said(field, value)));
        return new SettingPlan(null, changes, Words.say("card.effect.nextOpen"), null);
    }

    /** 이 칸들의 값 하나를 카드의 말로 — my-preferences 의 같은 칸도 이것으로 적는다. */
    static CardValue said(String field, String value) {
        String seconds = "card.value." + field + ".seconds";
        return value != null && value.matches("\\d+") ? new CardValue(value, Words.say(seconds, "count", value), false)
                : CardValue.code(field, value);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return fieldsOf(settings.changeVoiceWaiting(person, asked(edit, settings.voiceWaiting(person))));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static Map<String, String> fieldsOf(VoiceWaitingSetting.Words words) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(UserSettingService.VOICE_TAKING_ON, words.takingOn());
        fields.put(UserSettingService.VOICE_STILL_AFTER, words.stillAfter());
        fields.put(UserSettingService.VOICE_STILL_EVERY, words.stillEvery());
        return fields;
    }

    private static VoiceWaitingSetting.Words asked(SettingEdit edit, VoiceWaitingSetting.Words now) {
        return new VoiceWaitingSetting.Words(or(edit, UserSettingService.VOICE_TAKING_ON, now.takingOn()),
                or(edit, UserSettingService.VOICE_STILL_AFTER, now.stillAfter()),
                or(edit, UserSettingService.VOICE_STILL_EVERY, now.stillEvery()));
    }

    private static String or(SettingEdit edit, String field, String now) {
        String asked = text(edit.value(field));
        return asked == null || asked.isBlank() ? now : asked;
    }
}
