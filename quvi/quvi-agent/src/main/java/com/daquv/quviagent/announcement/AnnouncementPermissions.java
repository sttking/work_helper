package com.daquv.quviagent.announcement;

import java.util.List;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/** 공지 부품이 선언하는 권한. */
@Component
public class AnnouncementPermissions implements PermissionSource {

    public static final String ANNOUNCEMENT_WRITE = "quring.announcement.write";

    @Override
    public List<Permission> declared() {
        return List.of(new Permission(ANNOUNCEMENT_WRITE, "Write, schedule and take down the Announcements every screen"
                + " shows, and their groups."));
    }
}
