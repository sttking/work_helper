package com.daquv.quviagent.areas.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * 설정 화면의 System Admin 칸 — 읽는 문과 쓰는 문이 화면과 같은 {@link SystemAdmins} 다. 권한을 받는 칸은 System Admin 이거나 그
 * 권한을 가진 사람에게 열린다.
 */
abstract class SystemAdminArea implements SettingArea {

    private final SystemAdmins admins;

    SystemAdminArea(SystemAdmins admins) {
        this.admins = admins;
    }

    @Override
    public final SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    /**
     * System Admin 밖에 이 칸을 여는 권한 — 비면 System Admin 만. 기본값이 없어 새 칸은 반드시 고른다. 화면의 문이 쓰는 권한과 같아야
     * 한다: 다르면 도구에는 열리고 화면에서는 거절된다.
     */
    abstract Optional<String> delegatedTo();

    @Override
    public final boolean mayRead(String person) {
        return delegatedTo().map(p -> admins.holds(person, p)).orElseGet(() -> admins.holds(person));
    }

    @Override
    public final boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public final Optional<String> editGate() {
        return Optional.of(delegatedTo().orElse("role:SYSTEM_ADMIN"));
    }

    static ConfirmCard.Change change(String field, Object from, Object to) {
        return AreaSupport.change(field, from, to);
    }

    /** 값이 다를 때만 변경 목록에 올린다. */
    static void changed(List<ConfirmCard.Change> out, String field, Object from, Object to) {
        AreaSupport.changed(out, field, from, to);
    }

    /** 저장된 값을 가리지 않고 단위만 붙이는 말. */
    static CardValue said(Object raw, String said) {
        return new CardValue(String.valueOf(raw), said, false);
    }

    /** 빈 값에 뜻이 있는 칸 — 견줄 때는 {@link CardValue#none} 과 같다. */
    static CardValue orWord(Object value, String word) {
        CardValue there = CardValue.of(value);
        return there.raw().equals(CardValue.none().raw()) ? said(there.raw(), CardValue.word(word).said()) : there;
    }

    static String named(String id, String name) {
        return name == null || name.isBlank() || name.equals(id) ? id : name + " (" + id + ")";
    }

    static String text(Object v) {
        return v == null ? null : String.valueOf(v).strip();
    }

    /** 숫자 칸 — 글로 와도 받는다. 읽지 못하면 거절. */
    static Integer integer(String field, Object v) {
        if (v == null) {
            return null;
        }
        try {
            return v instanceof Number n ? n.intValue() : Integer.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }

    static Double decimal(String field, Object v) {
        if (v == null || String.valueOf(v).isBlank()) {
            return null;
        }
        try {
            return v instanceof Number n ? n.doubleValue() : Double.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a number");
        }
    }

    static Boolean flag(String field, Object v) {
        if (v == null || String.valueOf(v).isBlank()) {
            return null;
        }
        String t = String.valueOf(v).strip();
        if (v instanceof Boolean b) {
            return b;
        }
        if ("true".equalsIgnoreCase(t) || "false".equalsIgnoreCase(t)) {
            return Boolean.valueOf(t);
        }
        throw SettingRefusal.invalid("'" + field + "' must be true or false");
    }

    static Long longValue(String field, Object v) {
        if (v == null) {
            return null;
        }
        try {
            return v instanceof Number n ? n.longValue() : Long.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }

    static List<ConfirmCard.Change> list() {
        return new ArrayList<>();
    }
}
