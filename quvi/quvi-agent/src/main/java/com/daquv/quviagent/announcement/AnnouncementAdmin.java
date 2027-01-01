package com.daquv.quviagent.announcement;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.contract.AnnouncementsApi;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 공지를 쓰는 사람의 일 — 화면의 컨트롤러와 대화의 공유 자원 도구가 같은 이 서비스를 부른다. 권한({@code quring.announcement.write})과
 * 감사(무엇을 어떻게 바꿨는지만, 문구는 싣지 않는다)가 여기 한 곳에 있다.
 *
 * <p>계약: 모든 메서드는 권한이 없으면 {@link Refused}, 값이 틀리면 {@link Announcements.Rejected} 를 던진다.
 */
@Service
public class AnnouncementAdmin {

    /** 공지를 쓸 권한이 없다 — 거절 감사가 남았다. */
    public static final class Refused extends RuntimeException {
        Refused() {
            super("writing an Announcement needs its permission", null, false, false);
        }
    }

    private final Permissions permissions;
    private final Announcements announcements;
    private final AuditLog audit;

    AnnouncementAdmin(Permissions permissions, Announcements announcements, AuditLog audit) {
        this.permissions = permissions;
        this.announcements = announcements;
        this.audit = audit;
    }

    public boolean mayWrite(String actor) {
        return permissions.holds(actor, AnnouncementPermissions.ANNOUNCEMENT_WRITE);
    }

    public List<AnnouncementsApi.AnnouncementRow> rows(String actor) {
        require(actor);
        return announcements.rows();
    }

    public List<AnnouncementsApi.AnnouncementGroup> groups(String actor) {
        require(actor);
        return announcements.groups();
    }

    public AnnouncementsApi.AnnouncementItem create(String actor, AnnouncementsApi.AnnouncementInput in) {
        require(actor);
        AnnouncementsApi.AnnouncementItem item = announcements.create(in.groupId(), in.level(), in.message(),
                in.startsAt(), in.endsAt(), actor);
        record(actor, "announcement:" + item.id(), "create");
        return item;
    }

    public AnnouncementsApi.AnnouncementItem update(String actor, long id, AnnouncementsApi.AnnouncementInput in) {
        require(actor);
        AnnouncementsApi.AnnouncementItem item = announcements.update(id, in.groupId(), in.level(), in.message(),
                in.startsAt(), in.endsAt(), actor);
        record(actor, "announcement:" + item.id(), "update");
        return item;
    }

    public AnnouncementsApi.AnnouncementItem end(String actor, long id) {
        require(actor);
        AnnouncementsApi.AnnouncementItem item = announcements.end(id, actor);
        record(actor, "announcement:" + item.id(), "end");
        return item;
    }

    public void delete(String actor, long id) {
        require(actor);
        announcements.delete(id);
        record(actor, "announcement:" + id, "delete");
    }

    public AnnouncementsApi.AnnouncementGroup createGroup(String actor, AnnouncementsApi.AnnouncementGroupInput in) {
        require(actor);
        AnnouncementsApi.AnnouncementGroup group = announcements.createGroup(in.name(), in.template(),
                Boolean.TRUE.equals(in.collectInUpdates()), actor);
        record(actor, "announcement-group:" + group.id(), "create");
        return group;
    }

    public AnnouncementsApi.AnnouncementGroup updateGroup(String actor, long id,
                                                          AnnouncementsApi.AnnouncementGroupInput in) {
        require(actor);
        AnnouncementsApi.AnnouncementGroup group = announcements.updateGroup(id, in.name(), in.template(),
                Boolean.TRUE.equals(in.collectInUpdates()), actor);
        record(actor, "announcement-group:" + group.id(), "update");
        return group;
    }

    public void deleteGroup(String actor, long id) {
        require(actor);
        announcements.deleteGroup(id);
        record(actor, "announcement-group:" + id, "delete");
    }

    private void require(String actor) {
        if (!permissions.admit(actor, AnnouncementPermissions.ANNOUNCEMENT_WRITE)) {
            throw new Refused();
        }
    }

    private void record(String actor, String target, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.ANNOUNCEMENT_CHANGED, target,
                null, kind, null, null));
    }
}
