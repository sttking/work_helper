package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.LlmSettingsApi;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llmsetting.LlmSettingsOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.words.Words;

/**
 * 설정 화면의 「내 것」 탭 — 그 사람의 화면 언어·밝기·시간 표시·대화 화면 선호·기본 effort·기본 orchestrator 와 계정의 기본 모델. 누구나 자기 것만 읽고 쓴다: 사람은 이
 * 턴을 연 계정이고 다른 사람을 가리키는 인자가 없다. 값 하나를 {@code null} 로 두면 고르지 않은 것으로 되돌린다.
 */
@Component
class MyPreferencesArea implements SettingArea {

    private static final List<String> KEYS = List.of(UserSettingService.LANGUAGE, UserSettingService.THEME,
            UserSettingService.TIME_DISPLAY, UserSettingService.CLOCK, UserSettingService.TIME_ZONE,
            UserSettingService.CHAT_SIDE, UserSettingService.RESULT_PLACE, UserSettingService.FOLLOW_UPS,
            UserSettingService.EFFORT, UserSettingService.ORCHESTRATOR, UserSettingService.DEFAULT_CHAT,
            UserSettingService.START_APP_VIEW,
            UserSettingService.QUIET_HOURS, UserSettingService.AWAY, UserSettingService.RECENT_APPS,
            UserSettingService.VOICE_NAME, UserSettingService.VOICE_TONE, UserSettingService.VOICE_KEY,
            UserSettingService.VOICE_LOGO, UserSettingService.VOICE_WHILE_PRESENTING,
            UserSettingService.VOICE_TAKING_ON, UserSettingService.VOICE_STILL_AFTER, UserSettingService.VOICE_STILL_EVERY);
    private static final String MODEL = UserSettingService.LLM_MODEL;

    private final Accounts accounts;
    private final UserSettingService settings;
    private final LlmSettingsOperations llm;

    MyPreferencesArea(Accounts accounts, UserSettingService settings, LlmSettingsOperations llm) {
        this.accounts = accounts;
        this.settings = settings;
        this.llm = llm;
    }

    @Override
    public String name() {
        return "my-preferences";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "The signed-in person's own preferences: screen language, theme, how times show, time "
                + "zone, where the chat and results sit, follow-up questions, the default effort, the default chat "
                + "(defaultChat: one conversation that opens and tends sub-sessions, on unless turned off; to people it is "
                + "called 에이전트, Agent in English), how their first screen, the app that opens when they sign in, is shown (startAppView), the daily hours in which nothing rings for them (quietHours: calls, "
                + "waiting cards, answers and failures still stand where they stand; no limit unless set), the days they are away (away: an "
                + "Ask Order passes them over at once on those days), how many recently opened apps stand in the sidebar "
                + "(recentApps: 5 unless chosen, 0 for none), which voice the voice speaks to them with (voiceName) and "
                + "in what tone (voiceTone), the key that calls it (voiceKey), whether its logo stands on the screen while it is off (voiceLogo) and whether it "
                + "hears them while it goes through an app from start to end (voiceWhilePresenting), whether and how often it asks them to wait while "
                + "work is under way (voiceTakingOn, voiceStillAfter, voiceStillEvery), and the default model "
                + "(one of the models open to them). A value set to null goes back to not chosen. Always their own";
    }

    @Override
    public String screen() {
        return "Your preferences";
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
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        List<SettingField> fields = new ArrayList<>();
        for (String key : KEYS) {
            List<String> choices = UserSettingService.choicesOf(key);
            SettingField field = SettingField.of(key, "string", switch (key) {
                case UserSettingService.TIME_ZONE -> "A region name such as Asia/Seoul; null leaves it to the browser";
                case UserSettingService.QUIET_HOURS -> "From-to on a 24-hour clock and the region the hours are in, such as "
                        + "'22:00-08:00 Asia/Seoul'; an end before the start is the next morning. Give the time zone this "
                        + "turn runs with, unless they name another; without one their timeZone holds. null: no limit";
                case UserSettingService.AWAY -> "Every stretch of days, first and last day included, and the region the days "
                        + "are counted in: '2027-01-04~2027-01-08, 2027-02-01~2027-02-01 Asia/Seoul'. It replaces what stands, "
                        + "so keep the stretches they still want. null: not away";
                case UserSettingService.START_APP_VIEW -> "How the first screen, the app that opens at sign-in, is shown. normal: with the "
                        + "sidebar and the app's head; fill: the app alone fills the browser window; fullscreen: the whole "
                        + "monitor, which a browser allows only on a press, so it opens as fill and their first press "
                        + "makes it full screen. null: the deployment's own. Any app is shown so once by its address: "
                        + "/app/<appId>?view=fill or ?view=fullscreen";
                case UserSettingService.FOLLOW_UPS -> "The suggested next questions that stand as chips above the message box after "
                        + "an answer; to people they are 추천 질문 or 이어서 물어보기. off: none are shown in any conversation, those "
                        + "already there included, until turned on again; on: they come from the next answer on. null: on";
                case UserSettingService.VOICE_NAME -> "How the voice sounds to them. When they say "
                        + "what it should be like, pick the nearest and tell them what others come near; what they say of its manner, calm, "
                        + "bright or fast, goes into voiceTone as well, in the same request. "
                        + UserSettingService.voicesInWords() + ". null: the app's own while it was called on one that has one, else the deployment's";
                case UserSettingService.VOICE_TONE -> "How the voice speaks to them, whichever voice it is: calm (slower, low and even), bright "
                        + "(higher and lively), fast, or plain. null: the app's own while it was called on one that has one, else plain";
                case UserSettingService.VOICE_KEY -> "The key that calls the voice. " + VoiceKeyArea.FORM + ". null: the deployment's own. "
                        + VoiceKeyArea.ON_MAC;
                case UserSettingService.VOICE_LOGO -> "Whether the voice's logo stands on the screen while the voice is off. hidden: "
                        + "the key still calls it, and the logo is there while the microphone is open. null: shown";
                case UserSettingService.VOICE_WHILE_PRESENTING -> "The microphone while the voice goes through an app from start to "
                        + "end. closed: it hears them only when they press; open: whenever somebody speaks. null: closed";
                case UserSettingService.VOICE_TAKING_ON -> VoiceWaitingArea.TAKING_ON + ". " + VoiceWaitingArea.TOGETHER
                        + ". null: the deployment's own";
                case UserSettingService.VOICE_STILL_AFTER -> VoiceWaitingArea.STILL_AFTER + ". null: the deployment's own";
                case UserSettingService.VOICE_STILL_EVERY -> VoiceWaitingArea.STILL_EVERY + ". null: the deployment's own";
                default -> "null goes back to not chosen";
            });
            fields.add(choices.isEmpty() ? field : field.oneOf(choices));
        }
        fields.add(SettingField.of(MODEL, "string", "The `id` of a model in this area's `models`, open to this person; "
                + "null goes back to not chosen"));
        return fields;
    }

    @Override
    public Object read(String person) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("chosen", settings.chosen(new PersonKey(person)));
        value.put("models", llm.offered(person));
        return value;
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Map<String, String> now = settings.chosen(new PersonKey(person));
        List<ConfirmCard.Change> changes = list();
        for (String key : changed(edit)) {
            String after = text(edit, key);
            String before = now.get(key);
            if (!Objects.equals(before, after)) {
                // 같은 칸 이름을 모델 설정은 다른 뜻으로 쓴다.
                String name = Words.say(UserSettingService.EFFORT.equals(key) ? "card.item.my-preferences.effort" : "card.item." + key);
                changes.add(AreaSupport.changeNamed(key, name, said(person, key, before), said(person, key, after)));
            }
        }
        return SettingPlan.of(null, changes);
    }

    private CardValue said(String person, String key, String value) {
        if (value == null) {
            return CardValue.word("notChosen");
        }
        return switch (key) {
            case MODEL -> llm.offered(person).models().stream().filter(m -> m.id().equals(value)).findFirst()
                    .map(m -> CardValue.coded(value, m.name())).orElseGet(() -> CardValue.of(value));
            case UserSettingService.VOICE_STILL_AFTER, UserSettingService.VOICE_STILL_EVERY ->
                    VoiceWaitingArea.said(key, value);
            default -> CardValue.code(key, value);
        };
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            Map<String, String> display = new LinkedHashMap<>();
            for (String key : changed(edit)) {
                if (!MODEL.equals(key)) {
                    display.put(key, text(edit, key));
                }
            }
            if (!display.isEmpty()) {
                settings.save(new PersonKey(person), display);
            }
            if (has(edit, MODEL)) {
                llm.chooseMine(person, text(edit, MODEL));
            }
            return read(person);
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    private static List<String> changed(SettingEdit edit) {
        List<String> keys = new ArrayList<>();
        for (String key : edit.values().keySet()) {
            if (!KEYS.contains(key) && !MODEL.equals(key)) {
                throw SettingRefusal.invalid("No preference '" + key + "' in this area");
            }
            keys.add(key);
        }
        return keys;
    }
}
