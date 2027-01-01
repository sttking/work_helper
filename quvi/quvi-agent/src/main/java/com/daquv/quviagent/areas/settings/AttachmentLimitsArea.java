package com.daquv.quviagent.areas.settings;

import java.util.EnumMap;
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
import com.daquv.quviagent.settings.AttachmentSettings;
import com.daquv.quviagent.settings.AttachmentSettings.Limit;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 첨부의 상한(CW-I21) — 화면은 없고 대화에서만 바꾼다. 크기는 MB 로 주고받는다. */
@Component
class AttachmentLimitsArea extends SystemAdminArea {

    private static final long MB = 1024L * 1024;

    // 필드 이름 → 상한. 이름이 Mb 로 끝나면 MB 다.
    private static final Map<String, Limit> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("maxFiles", Limit.MAX_FILES);
        FIELDS.put("maxFileMb", Limit.MAX_FILE_BYTES);
        FIELDS.put("maxTotalMb", Limit.MAX_TOTAL_BYTES);
        FIELDS.put("maxMediaMb", Limit.MAX_MEDIA_BYTES);
        FIELDS.put("minFreeMb", Limit.MIN_FREE_BYTES);
        FIELDS.put("maxRoomFiles", Limit.MAX_ROOM_FILES);
        FIELDS.put("maxZipFiles", Limit.MAX_ZIP_ENTRIES);
        FIELDS.put("maxZipMb", Limit.MAX_ZIP_BYTES);
        FIELDS.put("maxPreviewMb", Limit.MAX_PREVIEW_BYTES);
    }

    private static final String BLOCKED = "blockedExtensions";

    private final DeploymentSettingsOperations settings;

    AttachmentLimitsArea(SystemAdmins admins, DeploymentSettingsOperations settings) {
        super(admins);
        this.settings = settings;
    }

    @Override
    public String name() {
        return "attachment-limits";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "How many files and how large people may attach to a conversation or send in a room, the disk space kept free, how much of a zip is unpacked, how large a file is shown without downloading, and the extensions refused";
    }

    @Override
    public String screen() {
        return "Attachment limits (no screen; only in a conversation)";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("maxFiles", "number", "Attachments one conversation holds; 0 is no limit"),
                SettingField.of("maxFileMb", "number", "MB of one document, text or image file, in a conversation or a room; 0 is no limit"),
                SettingField.of("maxTotalMb", "number", "MB of a conversation's document and text files together; 0 is no limit"),
                SettingField.of("maxMediaMb", "number", "MB of one video or sound file, in a conversation or a room; 0 is no limit"),
                SettingField.of("minFreeMb", "number", "MB that must stay free on the server's disk after an attachment is "
                        + "taken; below it new ones are refused. 0 turns the check off"),
                SettingField.of("maxRoomFiles", "number", "Files one message between people carries; 0 is no limit"),
                SettingField.of("maxZipFiles", "number", "Files unpacked from one attached zip; the rest stay only in the zip. 0 is no limit"),
                SettingField.of("maxZipMb", "number", "MB unpacked from one attached zip, all its files together; 0 is no limit"),
                SettingField.of("maxPreviewMb", "number", "MB of one document, workbook or image shown without downloading it; 0 is no limit"),
                SettingField.of(BLOCKED, "string", "Extensions refused, separated by commas (exe,bat); an empty text refuses none"));
    }

    @Override
    public Object read(String person) {
        return view(settings.attachments(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Map<Limit, Long> next = limits(edit);
        String blocked = blocked(edit);
        requireSomething(next, blocked);
        Map<String, Object> now = view(settings.attachments(person));
        List<ConfirmCard.Change> changes = list();
        FIELDS.forEach((field, limit) -> {
            if (next.containsKey(limit)) {
                changed(changes, field, limited(field, now.get(field)), limited(field, inField(field, next.get(limit))));
            }
        });
        if (blocked != null) {
            changed(changes, BLOCKED, now.get(BLOCKED), blocked);
        }
        return new SettingPlan(null, changes, Words.say("card.effect.attachment-limits.set"),
                Long.valueOf(0).equals(next.get(Limit.MIN_FREE_BYTES))
                        ? Words.say("card.warn.attachment-limits.noFreeSpace") : null);
    }

    private static CardValue limited(String field, Object value) {
        String raw = String.valueOf(value);
        if ("0".equals(raw)) {
            return CardValue.coded(raw,
                    Words.say("minFreeMb".equals(field) ? "card.value.notChecked" : "card.value.noLimit"));
        }
        return said(raw, field.endsWith("Mb") ? raw + " MB" : Words.say("card.value.files", "count", raw));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Map<Limit, Long> next = limits(edit);
        String blocked = blocked(edit);
        requireSomething(next, blocked);
        try {
            return view(settings.changeAttachments(person, next, blocked == null ? null : List.of(blocked.split(","))));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static Map<Limit, Long> limits(SettingEdit edit) {
        Map<Limit, Long> out = new EnumMap<>(Limit.class);
        FIELDS.forEach((field, limit) -> {
            Integer value = integer(field, edit.value(field));
            if (value == null) {
                return;
            }
            if (value < 0) {
                throw SettingRefusal.invalid("'" + field + "' is 0 (none) or more");
            }
            out.put(limit, field.endsWith("Mb") ? value * MB : value.longValue());
        });
        return out;
    }

    private static String blocked(SettingEdit edit) {
        Object given = edit.value(BLOCKED);
        return given == null ? null : String.valueOf(given);
    }

    private static void requireSomething(Map<Limit, Long> next, String blocked) {
        if (next.isEmpty() && blocked == null) {
            throw SettingRefusal.missing("name at least one field to change");
        }
    }

    private static Map<String, Object> view(AttachmentSettings.Current now) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("maxFiles", now.maxFiles());
        out.put("maxFileMb", inField("maxFileMb", now.maxFileBytes()));
        out.put("maxTotalMb", inField("maxTotalMb", now.maxTotalBytes()));
        out.put("maxMediaMb", inField("maxMediaMb", now.maxMediaBytes()));
        out.put("minFreeMb", inField("minFreeMb", now.minFreeBytes()));
        out.put("maxRoomFiles", now.maxRoomFiles());
        out.put("maxZipFiles", now.maxZipEntries());
        out.put("maxZipMb", inField("maxZipMb", now.maxZipBytes()));
        out.put("maxPreviewMb", inField("maxPreviewMb", now.maxPreviewBytes()));
        out.put(BLOCKED, String.join(",", now.blockedExtensions()));
        return out;
    }

    // 배포가 MB 로 떨어지지 않는 값을 줄 수 있다 — 0 으로 줄면 상한이 없다고 읽힌다.
    private static Number inField(String field, long value) {
        if (!field.endsWith("Mb")) {
            return value;
        }
        return value % MB == 0 ? (Number) (value / MB) : (Number) (Math.round(value * 100.0 / MB) / 100.0);
    }
}
