package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.Branding;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.support.Pictures;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 제품 이름과 모습 탭 — 그림은 대화에 붙인 파일의 이름으로 받는다. */
@Component
class BrandingArea extends SystemAdminArea {

    private final DeploymentSettingsOperations settings;

    BrandingArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "branding";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "The product's name, logo, favicon and main colour as everyone in this deployment sees them";
    }

    @Override
    public String screen() {
        return "Deployment settings, Name and look";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        String image = " The name of a PNG, JPEG, WebP, SVG or ICO file attached to this conversation, up to 1 MB, or "
                + "{\"upload\": true} to have the person pick it on the card; empty goes back to the first picture.";
        return List.of(
                SettingField.of("productName", "string", "The name every screen says, up to 40 characters; empty goes back "
                        + "to the first name"),
                SettingField.of("primaryColor", "string", "The main colour as #rrggbb; empty goes back to the first colour. "
                        + "The Solarized, Dracula and Nord themes keep their own"),
                SettingField.picture("logoLight", "The logo on a light background." + image),
                SettingField.picture("logoDark", "The logo on a dark background." + image),
                SettingField.picture("mark", "The small square mark shown where the logo does not fit." + image),
                SettingField.picture("favicon", "The browser tab's icon." + image));
    }

    @Override
    public Object read(String person) {
        return settings.branding(person);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        DeploymentSettingsApi.Branding now = settings.branding(person);
        List<ConfirmCard.Change> changes = list();
        try {
            if (edit.values().containsKey("productName")) {
                changed(changes, "productName", orWord(now.productName(), "productDefault"),
                        orWord(Branding.checkedName(given(edit, "productName")), "productDefault"));
            }
            if (edit.values().containsKey("primaryColor")) {
                changed(changes, "primaryColor", orWord(now.primaryColor(), "productDefault"),
                        orWord(Branding.checkedColor(given(edit, "primaryColor")), "productDefault"));
            }
            for (Branding.Slot slot : Branding.Slot.values()) {
                if (edit.values().containsKey(slot.key())) {
                    picture(changes, now, edit, slot);
                }
            }
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
        if (edit.values().isEmpty()) {
            throw SettingRefusal.missing("name at least one field to change");
        }
        return new SettingPlan(null, changes, Words.say("card.effect.branding.set"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            for (Branding.Slot slot : Branding.Slot.values()) {
                if (edit.values().containsKey(slot.key())) {
                    String file = given(edit, slot.key());
                    settings.changeBrandingImage(person, slot.key(), file.isEmpty() ? null : bytes(edit, file));
                }
            }
            return settings.changeBranding(person, new DeploymentSettingsApi.Branding(
                    edit.values().containsKey("productName") ? given(edit, "productName") : null,
                    edit.values().containsKey("primaryColor") ? given(edit, "primaryColor") : null,
                    null, null, null, null, null));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static void picture(List<ConfirmCard.Change> changes, DeploymentSettingsApi.Branding now, SettingEdit edit,
                                Branding.Slot slot) {
        String stored = current(now, slot);
        if (SettingEdit.isUploadMarker(edit.value(slot.key()))) {
            changes.add(change(slot.key(), stored(stored), CardValue.word("pictureYouPick")).withPicture(
                    new Entry.Confirmation.Picture(slot.key(), drawn(now, slot), null, Entry.Confirmation.Picture.WANTED)));
            return;
        }
        String file = given(edit, slot.key());
        if (!file.isEmpty()) {
            Branding.checkedImage(bytes(edit, file));
        }
        if (!CardValue.of(stored).raw().equals(CardValue.of(file).raw())) {
            changes.add(change(slot.key(), stored(stored), file).withPicture(new Entry.Confirmation.Picture(slot.key(),
                    drawn(now, slot), file.isEmpty() ? keptPair(now, edit, slot) : null,
                    file.isEmpty() ? null : Entry.Confirmation.Picture.GIVEN)));
        }
    }

    private static CardValue stored(String image) {
        return image == null ? CardValue.none() : CardValue.coded(image, Words.say("card.value.storedPicture"));
    }

    // 로고 하나만 저장한 배포는 두 바탕에 그것을 쓴다(quring-web 의 Logo) — 카드도 화면에 지금 보이는 것을 보인다.
    private static String drawn(DeploymentSettingsApi.Branding now, Branding.Slot slot) {
        String own = current(now, slot);
        return own != null ? own : pairOf(now, slot);
    }

    // 비운 로고의 자리에는 짝이 남아야 짝이 보인다 — 짝도 이번에 바뀌면 지금 짝은 저장 뒤에 없다. 새 짝은 화면이 카드에서 찾아 그린다.
    private static String keptPair(DeploymentSettingsApi.Branding now, SettingEdit edit, Branding.Slot slot) {
        return switch (slot) {
            case LOGO_LIGHT -> edit.values().containsKey(Branding.Slot.LOGO_DARK.key()) ? null : now.logoDark();
            case LOGO_DARK -> edit.values().containsKey(Branding.Slot.LOGO_LIGHT.key()) ? null : now.logoLight();
            case MARK, FAVICON -> null;
        };
    }

    private static String pairOf(DeploymentSettingsApi.Branding now, Branding.Slot slot) {
        return switch (slot) {
            case LOGO_LIGHT -> now.logoDark();
            case LOGO_DARK -> now.logoLight();
            case MARK, FAVICON -> null;
        };
    }

    private static String current(DeploymentSettingsApi.Branding now, Branding.Slot slot) {
        return switch (slot) {
            case LOGO_LIGHT -> now.logoLight();
            case LOGO_DARK -> now.logoDark();
            case MARK -> now.mark();
            case FAVICON -> now.favicon();
        };
    }

    private static String given(SettingEdit edit, String field) {
        String v = text(edit.value(field));
        return v == null ? "" : v;
    }

    private static byte[] bytes(SettingEdit edit, String file) {
        if (edit.files() == null) {
            throw SettingRefusal.precondition("This turn has no conversation files; attach the image in a conversation "
                    + "that has a workspace.");
        }
        return edit.files().read(file, Pictures.MAX_BYTES);
    }
}
