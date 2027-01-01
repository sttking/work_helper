package com.daquv.quviagent.areas.people;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.group.GroupRejected;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.scim.ScimTokenAdmin;

/**
 * 사람 화면의 영역 — 읽는 문과 쓰는 문의 첫 판정은 화면과 같은 역할이고, 그 뒤의 좁은 규칙(자기 Universe 만, 마지막 Access Admin 등)은
 * 화면이 부르는 서비스가 부를 때마다 다시 잰다.
 */
abstract class PeopleArea implements SettingArea {

    static final String ACCESS_ADMIN_GATE = "role:ACCESS_ADMIN";

    private final Accounts accounts;

    PeopleArea(Accounts accounts) {
        this.accounts = accounts;
    }

    @Override
    public final SettingBundle bundle() {
        return SettingBundle.PEOPLE;
    }

    final boolean holdsAny(String person, Role... roles) {
        return accounts.usable(person).map(a -> Arrays.stream(roles).anyMatch(a.roles()::contains)).orElse(false);
    }

    /** 서비스의 거절을 도구의 거절로 옮긴다 — 403 은 권한, 나머지는 값이 틀렸거나 지금은 안 되는 일이다. */
    static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (CustomRoles.Rejected e) {
            throw refusal(e.status(), e.getMessage());
        } catch (GroupRejected e) {
            throw refusal(e.status(), e.getMessage());
        } catch (AuthRejected e) {
            throw refusal(e.status(), e.getMessage());
        } catch (ScimTokenAdmin.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    private static SettingRefusal refusal(int status, String message) {
        return status == 403 ? SettingRefusal.forbidden(message) : SettingRefusal.invalid(message);
    }

    /** 코드 값의 목록을 뜻과 함께 — 없으면 null. */
    static List<CardValue> codes(String field, List<String> values) {
        return values == null ? null : values.stream().map(v -> CardValue.code(field, v)).toList();
    }

    static String text(SettingEdit edit, String field) {
        Object v = edit.value(field);
        return v == null ? null : String.valueOf(v).strip();
    }

    /** 글의 목록 칸 — 글 하나도 받는다. 목록이 아니면 거절. */
    static List<String> strings(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        if (v instanceof String s) {
            return s.isBlank() ? List.of() : List.of(s.strip());
        }
        if (v instanceof List<?> items) {
            List<String> out = new ArrayList<>();
            for (Object o : items) {
                out.add(String.valueOf(o).strip());
            }
            return out;
        }
        throw SettingRefusal.invalid("'" + field + "' must be a list of strings");
    }

    static Long epoch(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null || (v instanceof String s && s.isBlank())) {
            return null;
        }
        try {
            return v instanceof Number n ? n.longValue() : Long.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' is a time in epoch milliseconds");
        }
    }

    static Integer integer(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v == null) {
            return null;
        }
        try {
            return v instanceof Number n ? n.intValue() : Integer.valueOf(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid("'" + field + "' must be a whole number");
        }
    }

    /** 이 쓰기에 뜻이 없는 칸에 값이 왔으면 거절한다 — 말없이 버리면 저장된 줄 안다. */
    static void refuseUnused(SettingEdit edit, String... fields) {
        for (String field : fields) {
            Object v = edit.value(field);
            if (v != null && !"".equals(v) && !(v instanceof Collection<?> c && c.isEmpty())) {
                throw SettingRefusal.invalid("op \"" + edit.op() + "\" does not take '" + field
                        + "'. Nothing was written; leave it out.");
            }
        }
    }

    static String require(SettingEdit edit, String field) {
        String v = text(edit, field);
        if (v == null || v.isEmpty()) {
            throw SettingRefusal.missing("'" + field + "' is required");
        }
        return v;
    }

    static String requireId(SettingEdit edit) {
        if (edit.id() == null) {
            throw SettingRefusal.missing("'id' is required");
        }
        return edit.id();
    }
}
