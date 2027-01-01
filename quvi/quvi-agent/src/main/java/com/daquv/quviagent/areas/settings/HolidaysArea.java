package com.daquv.quviagent.areas.settings;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.askorder.AskOrderPermissions;
import com.daquv.quviagent.askorder.Holidays;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 회사가 쉬는 날 — 화면은 없고 대화에서만 바꾼다. */
@Component
class HolidaysArea extends SystemAdminArea {

    private static final int MAX_NAME = 100;
    private static final int MAX_DAYS = 200;

    private final Holidays holidays;

    HolidaysArea(SystemAdmins admins, Holidays holidays) {
        super(admins);
        this.holidays = holidays;
    }

    @Override
    public String name() {
        return "holidays";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(AskOrderPermissions.ASK_ORDER_MANAGE);
    }

    @Override
    public String summary() {
        return "Holidays: the days the whole company is off. A step of an Ask Order that counts working hours only does not "
                + "count them. Empty until a person says which days; never fill them in from what you know";
    }

    @Override
    public String screen() {
        return "Holidays";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required("days", "array", "For add, each {date: \"2027-01-01\", name}; name may be left out, "
                + "and a day that stands already takes the new name. For delete, each {date}. Up to " + MAX_DAYS + " at once"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> holidays.list(person)).entrySet().stream()
                .map(d -> Map.of("date", d.getKey().toString(), "name", d.getValue())).toList();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Map<LocalDate, String> now = guard(() -> holidays.list(person));
        boolean delete = "delete".equals(edit.op());
        List<ConfirmCard.Change> changes = list();
        days(edit).forEach((day, name) -> {
            if (delete && !now.containsKey(day)) {
                throw SettingRefusal.invalid(day + " is not a holiday");
            }
            AreaSupport.changedNamed(changes, day.toString(), day.toString(), shownDay(now, day),
                    delete ? CardValue.word("deleted") : dayOff(name));
        });
        return new SettingPlan(null, changes, Words.say("card.effect.holidays.save"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Map<LocalDate, String> days = days(edit);
        return guard(() -> {
            if ("delete".equals(edit.op())) {
                holidays.delete(person, days.keySet());
            } else {
                holidays.add(person, days);
            }
            return read(person);
        });
    }

    private static CardValue shownDay(Map<LocalDate, String> now, LocalDate day) {
        String name = now.get(day);
        return name == null ? null : dayOff(name);
    }

    private static CardValue dayOff(String name) {
        return name.isEmpty() ? CardValue.word("dayOff") : CardValue.of(name);
    }

    private static Map<LocalDate, String> days(SettingEdit edit) {
        if (!(edit.value("days") instanceof List<?> raw) || raw.isEmpty()) {
            throw SettingRefusal.missing("'days' is required");
        }
        if (raw.size() > MAX_DAYS) {
            throw SettingRefusal.invalid("'days' takes up to " + MAX_DAYS + " at once");
        }
        Map<LocalDate, String> out = new TreeMap<>();
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> day) || !(day.get("date") instanceof String date)) {
                throw SettingRefusal.invalid("each of 'days' is {date, name}");
            }
            String name = day.get("name") == null ? "" : String.valueOf(day.get("name")).strip();
            if (name.length() > MAX_NAME) {
                throw SettingRefusal.invalid("name takes up to " + MAX_NAME + " characters");
            }
            try {
                out.put(LocalDate.parse(date.strip()), name);
            } catch (DateTimeException e) {
                throw SettingRefusal.invalid("'" + date + "' is not a date such as 2027-01-01");
            }
        }
        return new LinkedHashMap<>(out);
    }

    private static <T> T guard(Supplier<T> work) {
        try {
            return work.get();
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
