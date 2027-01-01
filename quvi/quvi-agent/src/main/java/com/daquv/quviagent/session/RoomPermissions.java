package com.daquv.quviagent.session;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 방 부품이 선언하는 권한. */
@Component
public class RoomPermissions implements PermissionSource {

    public static final String NOTICE_ROOM_MANAGE = "quring.notice-room.manage";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(NOTICE_ROOM_MANAGE, "Make Notice Rooms, and set the Group each follows, who"
                + " writes in it and whether agents read it. It does not open their messages."));
    }
}
