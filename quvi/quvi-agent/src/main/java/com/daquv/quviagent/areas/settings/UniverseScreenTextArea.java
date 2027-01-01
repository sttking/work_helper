package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.screentext.ScreenSpot;
import com.daquv.quviagent.screentext.ScreenTextRejected;
import com.daquv.quviagent.screentext.ScreenTexts;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 채팅 문구 탭 — Universe 가 빈 화면 제목·입력 안내·꼬리말에 정한 문구. */
@Component
class UniverseScreenTextArea implements SettingArea {

    private static final List<String> LANGS = ScreenTexts.LANGS;

    private final ScreenTexts texts;

    UniverseScreenTextArea(ScreenTexts texts) {
        this.texts = texts;
    }

    @Override
    public String name() {
        return "screen-text";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "A Universe's own words for the chat screen's empty-screen heading, input hint and footnote, per screen language";
    }

    @Override
    public String screen() {
        return "Deployment settings, Chat words";
    }

    @Override
    public boolean mayRead(String person) {
        return texts.mayEdit(person);
    }

    @Override
    public Optional<String> closedBecause(String person) {
        return texts.adminWithoutUniverse(person) ? Optional.of("This person's role sets the chat words of a Universe, but "
                + "there is no Universe for them to set. An Access Admin links a Group to one.") : Optional.empty();
    }

    @Override
    public boolean mayEdit(String person) {
        return texts.mayEdit(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        List<SettingField> fields = new ArrayList<>();
        fields.add(SettingField.required("universeId", "number", "The Universe whose words these are"));
        for (String spot : ScreenSpot.wires()) {
            for (String lang : LANGS) {
                fields.add(SettingField.of(spot + "." + lang, "string",
                        "The words for '" + spot + "' in '" + lang + "'; blank returns the spot to the product wording"));
            }
        }
        return fields;
    }

    @Override
    public Object read(String person) {
        return guarded(() -> texts.editable(person).universeIds().stream().map(id -> texts.read(person, id)).toList());
    }

    @Override
    public Object detail(String person, String id) {
        return guarded(() -> texts.read(person, universe(id)));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Long universe = universe(edit.text("universeId"));
        Map<String, Map<String, String>> now = guarded(() -> texts.read(person, universe).texts());
        List<ConfirmCard.Change> changes = new ArrayList<>();
        for (String spot : ScreenSpot.wires()) {
            for (String lang : LANGS) {
                String key = spot + "." + lang;
                if (edit.values().containsKey(key)) {
                    String before = now.getOrDefault(spot, Map.of()).get(lang);
                    String after = edit.text(key) == null ? "" : edit.text(key).strip();
                    if (!Objects.equals(before == null ? "" : before, after)) {
                        changes.add(change(key, said(before), said(after)));
                    }
                }
            }
        }
        return SettingPlan.of(String.valueOf(universe), changes);
    }

    private static CardValue said(String text) {
        return text == null || text.isEmpty() ? CardValue.word("productWording") : CardValue.of(text);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Long universe = universe(edit.text("universeId"));
        Map<String, Map<String, String>> asked = new LinkedHashMap<>();
        for (String spot : ScreenSpot.wires()) {
            for (String lang : LANGS) {
                String key = spot + "." + lang;
                if (edit.values().containsKey(key)) {
                    asked.computeIfAbsent(spot, k -> new LinkedHashMap<>()).put(lang, edit.text(key));
                }
            }
        }
        return guarded(() -> texts.write(person, universe, asked));
    }

    private static Long universe(String id) {
        try {
            return Long.valueOf(id == null ? "" : id.strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'universeId' must be a Universe id");
        }
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (ScreenTextRejected e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
