package com.daquv.quviagent.askorder;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** Ask Order 부품이 선언하는 권한. */
@Component
public class AskOrderPermissions implements PermissionSource {

    public static final String ASK_ORDER_MANAGE = "quring.ask-order.manage";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(ASK_ORDER_MANAGE, "Make, change and delete Ask Orders: whom agents ask about a"
                + " kind of work, in which order, and how long each is waited for."));
    }
}
