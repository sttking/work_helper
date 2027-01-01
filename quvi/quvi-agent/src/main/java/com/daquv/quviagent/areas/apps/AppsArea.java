package com.daquv.quviagent.areas.apps;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.daquv.quviagent.apps.AppAdmin;
import com.daquv.quviagent.apps.AppIcons;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.words.Words;

/**
 * 앱 화면의 영역 — 첫 문은 쓸 수 있는 계정이고, 누가 무엇을 하는지(주인·운영자·게시 권한)는 화면이 부르는 {@link AppAdmin} 이 부를
 * 때마다 잰다.
 */
abstract class AppsArea implements SettingArea {

    static final long MAX_APP_BYTES = 20L * 1024 * 1024;

    final AppAdmin admin;

    AppsArea(AppAdmin admin) {
        this.admin = admin;
    }

    @Override
    public final SettingBundle bundle() {
        return SettingBundle.APPS;
    }

    @Override
    public boolean mayRead(String person) {
        return admin.usable(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return admin.usable(person);
    }

    /** 이 사람에게 스스로 고른 것이 없을 때 이 앱에서 쓰는 보이스. */
    static List<SettingField> voiceFields(String when) {
        return List.of(
                SettingField.of("voiceName", "string", when + ": the voice that speaks to a person who calls the voice on this app and has "
                        + "chosen none themselves. " + UserSettingService.voicesInWords() + ". null: the app names none")
                        .oneOf(UserSettingService.choicesOf(UserSettingService.VOICE_NAME)),
                SettingField.of("voiceTone", "string", when + ": the tone it speaks in there to a person who has chosen none themselves. "
                        + "null: the app names none").oneOf(UserSettingService.choicesOf(UserSettingService.VOICE_TONE)));
    }

    /** manifest 가 말하는 것 가운데 이 요청이 바꾸는 것. */
    static Map<String, String> manifestChanges(SettingEdit edit) {
        Map<String, String> changes = new LinkedHashMap<>();
        if (AreaSupport.has(edit, "icon")) {
            changes.put("icon", icon(edit));
        }
        for (String key : List.of(UserSettingService.VOICE_NAME, UserSettingService.VOICE_TONE)) {
            if (!AreaSupport.has(edit, key)) {
                continue;
            }
            String value = AreaSupport.text(edit, key);
            if (value != null && !UserSettingService.choicesOf(key).contains(value)) {
                throw SettingRefusal.invalid("there is no " + key + " '" + value + "' — pick one of: "
                        + String.join(", ", UserSettingService.choicesOf(key)));
            }
            changes.put(key, value);
        }
        return changes;
    }

    List<ConfirmCard.Change> shownChanges(String person, AppAdmin.Row now, Map<String, String> wanted) {
        List<ConfirmCard.Change> shown = new ArrayList<>();
        if (wanted.containsKey("icon")) {
            shown.add(AreaSupport.change("icon", CardValue.code("icon", now.icon()),
                    CardValue.code("icon", wanted.get("icon"))));
        }
        if (wanted.containsKey(UserSettingService.VOICE_NAME) || wanted.containsKey(UserSettingService.VOICE_TONE)) {
            AppVoice voice = guarded(() -> admin.voiceOf(person, now.id()));
            if (wanted.containsKey(UserSettingService.VOICE_NAME)) {
                shown.add(AreaSupport.changeNamed("voice", Words.say("card.item.voiceName"), voice == null ? null
                        : voice.name(),
                        wanted.get(UserSettingService.VOICE_NAME)));
            }
            if (wanted.containsKey(UserSettingService.VOICE_TONE)) {
                shown.add(AreaSupport.changeNamed("tone of the voice", Words.say("card.item.voiceTone"),
                        CardValue.code("voiceTone", voice == null ? null : voice.tone()),
                        CardValue.code("voiceTone", wanted.get(UserSettingService.VOICE_TONE))));
            }
        }
        return shown;
    }

    /** 카드에 설 앱 이름, id 마다 — 같은 이름이 또 있으면 id 를 함께 적는다. 여기 없는 id 는 이 사람에게 보이지 않는 앱이다. */
    final Map<String, String> appNames(String person) {
        List<AppAdmin.Row> rows = admin.shown(person);
        Map<String, Long> same = rows.stream().collect(Collectors.groupingBy(AppAdmin.Row::name, Collectors.counting()));
        Map<String, String> names = new HashMap<>();
        rows.forEach(r -> names.put(r.id(), same.get(r.name()) > 1 ? r.name() + " (" + r.id() + ")" : r.name()));
        return names;
    }

    static List<String> named(List<String> ids, Map<String, String> names) {
        return ids.stream().map(id -> names.getOrDefault(id, id)).toList();
    }

    static String icon(SettingEdit edit) {
        String icon = AreaSupport.require(edit, "icon");
        if (!AppIcons.has(icon)) {
            throw SettingRefusal.invalid("there is no app icon '" + icon + "' — pick one of: "
                    + String.join(", ", AppIcons.NAMES));
        }
        return icon;
    }

    /** 앱 서비스의 거절을 도구의 거절로 — 권한이면 forbidden, 나머지는 값이 틀렸거나 지금은 안 되는 일이다. */
    static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (AppAdmin.Refused e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage())
                    : SettingRefusal.invalid(e.code() + ": " + e.getMessage());
        }
    }

    static void guarded(Runnable call) {
        guarded(() -> {
            call.run();
            return null;
        });
    }
}
