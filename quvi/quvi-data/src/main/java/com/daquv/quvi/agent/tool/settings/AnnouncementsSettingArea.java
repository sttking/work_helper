package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.announcement.AnnouncementService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 배포의 Announcement 목록 — Settings 화면 Announcement 탭의 공지 표. 배포에 한 목록이고 Universe 로 나뉘지 않으며, 누구에게 보일지
 * 고르는 칸은 없다(모두에게 뜬다). 본문은 모두에게 그대로 서므로 카드의 바뀜에 글 전체를 싣는다.
 */
@Component
public class AnnouncementsSettingArea implements SettingArea {

    static final String MESSAGE = "message";
    static final String LEVEL = "level";
    static final String GROUP_ID = "groupId";
    static final String STARTS_AT = "startsAt";
    static final String ENDS_AT = "endsAt";

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String LIVE = "live";
    private static final String ENDED = "ended";
    private static final List<String> LEVELS = List.of("info", "warning");
    // service 의 상한과 같다 — 넘으면 저장이 거절한다.
    private static final int MAX_LENGTH = 1000;

    private final AnnouncementService announcements;

    public AnnouncementsSettingArea(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    @Override
    public String name() {
        return "announcements";
    }

    @Override
    public String summary() {
        return "Announcements: the banner shown to everyone on every screen of the deployment, one at a time, each "
                + "between its start and end. disable takes the live one down now.";
    }

    @Override
    public String screen() {
        return "Settings screen (Announcement tab)";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE, SettingEdit.DISABLE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(MESSAGE, "string").requiredOnAdd().note("Shown as written to everyone, up to "
                        + MAX_LENGTH + " characters. A group's template is a starting text for it"),
                SettingField.of(LEVEL, "string").oneOf(LEVELS).note("Empty = info"),
                SettingField.of(GROUP_ID, "integer").note("An id from ReadResources area announcementGroups; null = no "
                        + "group"),
                SettingField.of(STARTS_AT, "string").note("An ISO-8601 instant in UTC, e.g. 2026-12-01T00:00:00Z; "
                        + "empty or past = now. Fixed once the announcement is up"),
                SettingField.of(ENDS_AT, "string").note("An ISO-8601 instant in UTC after the start; empty or null = "
                        + "up until taken down"));
    }

    @Override
    public Object read(SettingScope scope) {
        return announcements.rows().stream().map(AnnouncementsSettingArea::row).toList();
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        List<AnnouncementRowDto> rows = announcements.rows();
        Instant now = Instant.now();
        if (SettingEdit.ADD.equals(edit.op())) {
            Draft d = draft(edit, null, now);
            requireNoOverlap(rows, null, d, now);
            List<Change> changes = new ArrayList<>();
            changes.add(Change.of(MESSAGE, null, d.message));
            changes.add(Change.of(LEVEL, null, CardValue.code(LEVEL, d.level)));
            if (d.groupId != null) {
                changes.add(groupChange(null, groupName(d.groupId)));
            }
            changes.add(Change.of(STARTS_AT, null, startValue(startText(d.start, now))));
            changes.add(Change.of(ENDS_AT, null, endValue(d.end)));
            return SettingPlan.of(Said.of("value.newAnnouncement"), changes)
                    .effect(Said.of("effect.announcements.add"));
        }
        AnnouncementRowDto row = find(rows, edit.id());
        AnnouncementItemDto item = row.item();
        String target = "announcement #" + item.id();
        Said named = Said.of("value.announcement", "id", item.id());
        switch (edit.op()) {
            case SettingEdit.DELETE -> {
                return SettingPlan.of(named, List.of(Change.of(MESSAGE, item.message(),
                                CardValue.word("value.deleted"))))
                        .effect(Said.of(LIVE.equals(row.status()) ? "effect.announcements.deleteLive"
                                : "effect.announcements.delete"));
            }
            case SettingEdit.DISABLE -> {
                if (!LIVE.equals(row.status())) {
                    throw SettingRefusal.invalid(target + " is " + row.status() + "; only the live announcement "
                            + "can be taken down. Nothing was changed.");
                }
                return SettingPlan.of(named, List.of(Change.of(ENDS_AT, endValue(item.endsAt()),
                        CardValue.word("value.whenApplied")))).effect(Said.of("effect.announcements.disable"));
            }
            default -> {
                if (ENDED.equals(row.status())) {
                    throw SettingRefusal.invalid(target + " has already ended and cannot be changed; add a new one. "
                            + "Nothing was changed.");
                }
                Draft d = draft(edit, row, now);
                requireNoOverlap(rows, item.id(), d, now);
                List<Change> changes = new ArrayList<>();
                change(changes, MESSAGE, item.message(), d.message, CardValue::of);
                change(changes, LEVEL, item.level(), d.level, v -> CardValue.code(LEVEL, v));
                if (!Objects.equals(item.groupId(), d.groupId)) {
                    changes.add(groupChange(row.groupName(), d.groupId == null ? null : groupName(d.groupId)));
                }
                if (!LIVE.equals(row.status())) {
                    change(changes, STARTS_AT, item.startsAt(), startText(d.start, now),
                            AnnouncementsSettingArea::startValue);
                }
                change(changes, ENDS_AT, item.endsAt(), d.end, AnnouncementsSettingArea::endValue);
                return SettingPlan.of(named, changes)
                        .effect(LIVE.equals(row.status()) ? Said.of("effect.announcements.updateLive") : null);
            }
        }
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Instant now = Instant.now();
        switch (edit.op()) {
            case SettingEdit.ADD -> {
                Draft d = draft(edit, null, now);
                return saved(announcements.create(d.groupId, d.level, d.message, startText(d.start, now), d.end,
                        scope.userId()).id());
            }
            case SettingEdit.DELETE -> {
                Long id = find(announcements.rows(), edit.id()).item().id();
                announcements.delete(id);
                return Map.of("deleted", id);
            }
            case SettingEdit.DISABLE -> {
                Long id = find(announcements.rows(), edit.id()).item().id();
                return saved(announcements.end(id, scope.userId()).id());
            }
            default -> {
                AnnouncementRowDto row = find(announcements.rows(), edit.id());
                Draft d = draft(edit, row, now);
                return saved(announcements.update(row.item().id(), d.groupId, d.level, d.message,
                        startText(d.start, now), d.end, scope.userId()).id());
            }
        }
    }

    // 고칠 때는 저장된 공지에서 시작한다 — service 의 update 는 모든 칸을 받으므로, 주지 않은 칸을 비워 보내면 그 값이 지워진다.
    private record Draft(String message, String level, Long groupId, Instant start, String end) {
    }

    private Draft draft(SettingEdit edit, AnnouncementRowDto row, Instant now) {
        AnnouncementItemDto item = row == null ? null : row.item();
        String message = edit.has(MESSAGE) ? edit.text(MESSAGE) : item == null ? null : item.message();
        message = message == null ? "" : message.strip();
        if (message.isEmpty()) {
            throw SettingRefusal.missing("message is required — the text the banner shows. Nothing was changed.");
        }
        if (message.length() > MAX_LENGTH) {
            throw SettingRefusal.invalid("message is " + message.length() + " characters; at most " + MAX_LENGTH
                    + ". Nothing was changed.");
        }
        String level = edit.has(LEVEL) ? edit.text(LEVEL) : item == null ? null : item.level();
        level = level == null || level.isBlank() ? "info" : level;
        if (!LEVELS.contains(level)) {
            throw SettingRefusal.invalid("level must be one of " + LEVELS + ", not " + level
                    + ". Nothing was changed.");
        }
        Long groupId = edit.has(GROUP_ID) ? groupIdOf(edit.value(GROUP_ID)) : item == null ? null : item.groupId();
        if (groupId != null) {
            groupName(groupId);
        }
        Instant start;
        if (row != null && LIVE.equals(row.status())) {
            if (edit.has(STARTS_AT) && !sameInstant(edit.text(STARTS_AT), item.startsAt())) {
                throw SettingRefusal.invalid("announcement #" + item.id() + " is already up since " + item.startsAt()
                        + "; its start cannot change. Nothing was changed.");
            }
            start = Instant.parse(item.startsAt());
        } else {
            String given = edit.has(STARTS_AT) ? edit.text(STARTS_AT) : item == null ? null : item.startsAt();
            Instant parsed = given == null || given.isBlank() ? now : instant(STARTS_AT, given);
            start = parsed.isBefore(now) ? now : parsed;
        }
        String endGiven = edit.has(ENDS_AT) ? edit.text(ENDS_AT) : item == null ? null : item.endsAt();
        String end = null;
        if (endGiven != null && !endGiven.isBlank()) {
            Instant parsed = instant(ENDS_AT, endGiven);
            if (!parsed.isAfter(now)) {
                throw SettingRefusal.invalid("endsAt " + parsed + " has already passed. Nothing was changed.");
            }
            if (!parsed.isAfter(start)) {
                throw SettingRefusal.invalid("endsAt must be after the start (" + start + "). Nothing was changed.");
            }
            end = parsed.toString();
        }
        return new Draft(message, level, groupId, start, end);
    }

    // 떠 있는 구간끼리 겹치면 저장이 거절한다 — 카드를 누르고서야 알지 않게 여기서 같은 규칙으로 짚는다.
    private static void requireNoOverlap(List<AnnouncementRowDto> rows, Long selfId, Draft d, Instant now) {
        Instant end = d.end == null ? Instant.MAX : Instant.parse(d.end);
        for (AnnouncementRowDto r : rows) {
            AnnouncementItemDto other = r.item();
            if (other.id().equals(selfId)) {
                continue;
            }
            Instant oStart = Instant.parse(other.startsAt());
            Instant oEnd = other.endsAt() == null ? Instant.MAX : Instant.parse(other.endsAt());
            if (d.start.isBefore(oEnd) && oStart.isBefore(end)) {
                throw SettingRefusal.invalid("Overlaps announcement #" + other.id() + " (" + other.startsAt() + " – "
                        + endText(other.endsAt()) + "): only one announcement is up at a time. Change its time or "
                        + "take it down first (op disable). Nothing was changed.");
            }
        }
    }

    private String groupName(Long groupId) {
        return announcements.groups().stream().filter(g -> g.id().equals(groupId)).map(AnnouncementGroupDto::name)
                .findFirst().orElseThrow(() -> SettingRefusal.notFound("announcement group", String.valueOf(groupId)));
    }

    private Map<String, Object> saved(Long id) {
        return announcements.rows().stream().filter(r -> r.item().id().equals(id)).findFirst()
                .map(AnnouncementsSettingArea::row).orElse(Map.of("id", id));
    }

    private static AnnouncementRowDto find(List<AnnouncementRowDto> rows, String id) {
        return rows.stream().filter(r -> String.valueOf(r.item().id()).equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("announcement", id));
    }

    private static Map<String, Object> row(AnnouncementRowDto r) {
        AnnouncementItemDto i = r.item();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", i.id());
        row.put("status", r.status());
        row.put(LEVEL, i.level());
        row.put(GROUP_ID, i.groupId());
        row.put("group", r.groupName());
        row.put(STARTS_AT, i.startsAt());
        row.put(ENDS_AT, i.endsAt());
        row.put(MESSAGE, i.message());
        return row;
    }

    private static void change(List<Change> out, String field, String from, String to,
                               Function<String, CardValue> shown) {
        if (!Objects.equals(from, to)) {
            out.add(Change.of(field, shown.apply(from), shown.apply(to)));
        }
    }

    private static Change groupChange(String from, String to) {
        return Change.named("group", Said.of("item.announcements.group"), from, to);
    }

    /** @param start 지금 올리는 공지면 null */
    private static CardValue startValue(String start) {
        return start == null ? CardValue.word("value.whenApplied") : at(start);
    }

    private static CardValue endValue(String end) {
        return end == null ? CardValue.word("value.untilTakenDown") : at(end);
    }

    // 저장은 UTC 이고 사람은 KST 로 읽는다 — 저장된 시각은 원래 값으로 함께 선다.
    private static CardValue at(String instant) {
        return CardValue.coded(instant, Said.of("value.kst", "at",
                LocalDateTime.ofInstant(Instant.parse(instant), KST).toString().replace('T', ' ')));
    }

    // 지금 올리는 공지는 시각을 비워 보낸다 — 카드를 세운 시각을 보내면 누를 때는 이미 지난 시각이다(service 가 지금으로 당기지만 뜻이 같다).
    private static String startText(Instant start, Instant now) {
        return start.isAfter(now) ? start.toString() : null;
    }

    private static String endText(String end) {
        return end == null ? "until taken down" : end;
    }

    private static boolean sameInstant(String given, String stored) {
        try {
            return given != null && Instant.parse(given.strip()).equals(Instant.parse(stored));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static Instant instant(String field, String text) {
        try {
            return Instant.parse(text.strip());
        } catch (DateTimeParseException e) {
            throw SettingRefusal.invalid(field + " must be an ISO-8601 instant in UTC such as 2026-12-01T00:00:00Z, "
                    + "not " + text + ". Nothing was changed.");
        }
    }

    private static Long groupIdOf(Object value) {
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.longValue();
        }
        try {
            return Long.valueOf(value.toString().strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("groupId must be an id from ReadResources area announcementGroups, not " + value
                    + ". Nothing was changed.");
        }
    }
}
