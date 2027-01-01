package com.daquv.quviagent.customcontext;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 배포 전체가 함께 쓰는 skill·memory 부품이 선언하는 권한. */
@Component
public class CustomContextPermissions implements PermissionSource {

    public static final String SHARED_CONTEXT_WRITE = "quring.shared-context.write";
    public static final String SHARED_CONTEXT_APPROVE = "quring.shared-context.approve";
    public static final String SHARED_CONTEXT_MAINTAIN = "quring.shared-context.maintain";

    @Override
    public List<Permission> declared() {
        return List.of(
                new Permission(SHARED_CONTEXT_WRITE, "Write the skills and memories shared with everyone in the"
                        + " deployment."),
                new Permission(SHARED_CONTEXT_APPROVE, "Approve and decline another person's Approval Request for the"
                        + " skills and memories shared with everyone in the deployment."),
                new Permission(SHARED_CONTEXT_MAINTAIN, "Apply one's own change to the skills and memories shared with"
                        + " the whole deployment without another person's approval."));
    }
}
