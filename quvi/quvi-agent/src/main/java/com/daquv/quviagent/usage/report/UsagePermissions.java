package com.daquv.quviagent.usage.report;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 사용량을 읽는 권한 — 계정 이름이 사람을 드러낼 수 있어, 앱을 공유받은 것만으로는 열리지 않는다. */
@Component
public class UsagePermissions implements PermissionSource {

    public static final String USAGE_READ = "quring.usage.read";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(USAGE_READ, "Read how much of their usage windows the Orchestrator's accounts have"
                + " used, now and over time, and the tokens each model used. The accounts are shown by name."));
    }
}
