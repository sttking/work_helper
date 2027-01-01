package com.daquv.quviagent.apps;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 앱 부품이 선언하는 권한. */
@Component
public class AppPermissions implements PermissionSource {

    public static final String APP_PUBLISH = "quring.app.publish";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(APP_PUBLISH, "Publish, change and remove the apps everyone sees."));
    }
}
