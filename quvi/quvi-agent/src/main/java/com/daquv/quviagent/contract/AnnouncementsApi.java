package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Bodies of {@code /api/announcement} (everyone signed in) and {@code /api/admin/announcements},
 * {@code /api/admin/announcement-groups} (the holders of {@code quring.announcement.write}). Times are ISO-8601 instants,
 * as quvi-data's Announcement has them.
 *
 * <p>Trap: {@link AnnouncementItem} and {@link AnnouncementGroup} are also the stored text, and an existing deployment's
 * stored text is quvi-data's — a field renamed here no longer reads what quvi wrote.
 */
public final class AnnouncementsApi {

    private AnnouncementsApi() {
    }

    /**
     * The Announcement up now — every field absent when none is. {@code updatedAt} is what a screen remembers a dismissal
     * by: changing the words changes it, so whoever dismissed it sees it again. {@code expiresAt} absent: up until taken
     * down.
     */
    @WireRecord
    public record Announcement(String message, String level, String expiresAt, String updatedAt) {
    }

    /** One line of the update history: an Announcement already up, in a group collected in the update history. */
    @WireRecord
    public record UpdateNote(Long id, String groupName, String message, String startsAt) {
    }

    /** Latest up first. */
    @WireRecord
    public record UpdateNoteList(List<UpdateNote> items) {
    }

    /**
     * One Announcement. It is up over {@code [startsAt, endsAt)}; {@code endsAt} absent: until taken down. No two
     * Announcements' spans overlap. {@code groupId} pointing at a removed group reads as no group.
     */
    @WireRecord
    public record AnnouncementItem(Long id, Long groupId, String level, String message, String startsAt, String endsAt,
                                   String createdAt, String createdBy, String updatedAt, String updatedBy,
                                   String endedBy) {
    }

    /** {@code status} is scheduled | live | ended, by the server's clock. {@code groupName} absent: no group. */
    @WireRecord
    public record AnnouncementRow(AnnouncementItem item, String status, String groupName) {
    }

    /** Latest start first: scheduled ones on top, ended ones below. */
    @WireRecord
    public record AnnouncementRowList(List<AnnouncementRow> items) {
    }

    /**
     * {@code level} is info (the default) or warning. {@code startsAt} absent or past: up now. {@code endsAt} absent:
     * until taken down. A live Announcement keeps its {@code startsAt}.
     */
    @WireRecord
    public record AnnouncementInput(Long groupId, String level, String message, String startsAt, String endsAt) {
    }

    /**
     * {@code template} fills the message when an Announcement is written in this group. Announcements of a group with
     * {@code collectInUpdates} make the update history and are kept past the retention cap.
     */
    @WireRecord
    public record AnnouncementGroup(Long id, String name, String template, Boolean collectInUpdates, String updatedAt,
                                    String updatedBy) {
    }

    @WireRecord
    public record AnnouncementGroupList(List<AnnouncementGroup> items) {
    }

    @WireRecord
    public record AnnouncementGroupInput(String name, String template, Boolean collectInUpdates) {
    }
}
