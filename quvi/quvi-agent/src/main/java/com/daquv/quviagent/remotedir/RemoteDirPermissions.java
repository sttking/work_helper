package com.daquv.quviagent.remotedir;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 원격 서버가 선언하는 권한 — 고객사 도메인을 다루는 도메인 관리자와 사내 박스를 다루는 박스 관리자. */
@Component
public class RemoteDirPermissions implements PermissionSource {

    public static final String DOMAIN_MANAGE = "quring.domain.manage";
    public static final String BOX_MANAGE = "quring.box.manage";

    @Override
    public List<Permission> declared() {
        return List.of(
                new Permission(DOMAIN_MANAGE, "Manage customer domains: their kept accounts, who may use each, their host key"
                        + " pins and always-ask patterns. A holder may use every customer domain."),
                new Permission(BOX_MANAGE, "Manage internal boxes: switch a box off for the agent, and its always-ask patterns."));
    }
}
