package com.daquv.quviagent.permission;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 부품이 선언한 권한 하나 — 고객은 만들지 못하고 역할에 묶기만 한다. 누가 갖는지는 선언에 없다: Access Admin 이 Custom Role 로 준
 * 만큼만 갖는다.
 *
 * @param name        {@code <부품>.<대상>.<행위>} 꼴의 이름. Custom Role 에 묶인 줄이 이 값을 저장한다 — 바꾸면 그 줄은
 *                    {@code formerNames} 로만 읽힌다
 * @param formerNames 옛 이름 — 이미 Custom Role 에 묶여 저장된 줄을 이 권한으로 읽는다. 지우면 그 묶음이 풀린다
 */
public record Permission(String name, String description, Set<String> formerNames) {

    public Permission(String name, String description) {
        this(name, description, Set.of());
    }

    static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*){2,}");
    static final int NAME_MAX = 100;

    public Permission {
        if (name == null || name.length() > NAME_MAX || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a permission is named <component>.<subject>.<action>: " + name);
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("a permission says what it opens: " + name);
        }
        formerNames = formerNames == null ? Set.of() : Set.copyOf(formerNames);
        for (String former : formerNames) {
            if (former.length() > NAME_MAX || !NAME.matcher(former).matches()) {
                throw new IllegalArgumentException("a former permission name is named like a permission: " + former);
            }
        }
    }

    /** 이름의 첫 마디 — 이 권한을 선언한 부품. */
    public String component() {
        return name.substring(0, name.indexOf('.'));
    }
}
