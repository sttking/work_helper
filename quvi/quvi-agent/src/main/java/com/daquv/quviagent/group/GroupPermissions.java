package com.daquv.quviagent.group;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 그룹 부품이 선언하는 권한. */
@Component
public class GroupPermissions implements PermissionSource {

    public static final String GROUP_RESTRICTION_WRITE = "quring.group-restriction.write";

    @Override
    public List<Permission> declared() {
        // 옛 이름은 이미 Custom Role 에 묶여 저장된 줄을 읽는다.
        return List.of(new Permission(GROUP_RESTRICTION_WRITE, "Change what a Group narrows for its members: the tools"
                + " turned off, the models they may choose and the tools that ask first.",
                Set.of("quring.org-preset.write")));
    }
}
