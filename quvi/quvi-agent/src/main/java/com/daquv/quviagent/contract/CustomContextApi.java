package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Bodies of {@code /api/custom-context/**}, {@code /api/admin/custom-context/**}: the Orchestrator's memories and skills,
 * organization-owned (quring's own), group-owned (a Group's, shared with its members) and person-owned (the
 * person's user-owned rows of the custom context table, which quring alone writes). Ids are decimal strings (they do not fit
 * a JavaScript number), times are epoch milliseconds.
 */
public final class CustomContextApi {

    private CustomContextApi() {
    }

    /**
     * One memory or skill. {@code owner} is ORGANIZATION, GROUP or PERSON, {@code kind} MEMORY or SKILL; {@code description}
     * is a skill's application condition and absent for a memory. {@code updatedBy} is absent for a person-owned item;
     * {@code groupId} is the owning Group's, only for GROUP.
     */
    @WireRecord
    public record Item(String id, String owner, String kind, String name, String description, String body, Boolean on,
                       Long updatedAt, String updatedBy, String groupId) {
    }

    /** A Group's items, shown read-only to its members and to whoever writes or approves shared items. */
    @WireRecord
    public record GroupItems(String groupId, String name, List<Item> items) {
    }

    /** An item's values as an Approval Request holds them: as it stood when asked ({@code before}) or as asked ({@code after}). */
    @WireRecord
    public record ItemValues(String kind, String name, String description, String body, Boolean on) {
    }

    /**
     * An Approval Request for one organization-owned or group-owned item. {@code action} is CREATE, EDIT, ON, OFF or
     * DELETE; {@code state} PENDING, APPROVED, DECLINED or CANCELED. {@code itemId} is absent for a CREATE until it is
     * approved; {@code before} is absent for a CREATE and {@code after} for a DELETE. {@code groupId} is the Group whose
     * item it changes, absent for an organization item.
     */
    @WireRecord
    public record Change(String id, String action, String itemId, String kind, String name, ItemValues before,
                         ItemValues after, String requestedBy, Long requestedAt, String state, String decidedBy,
                         Long decidedAt, String groupId) {
    }

    /**
     * An item that is on but does not load; {@code missing} is PRODUCT_SKILL_NAME (a Product skill has its name) or
     * PLACEMENT (it is placed at agents other than the Orchestrator; {@code load-here} moves it).
     */
    @WireRecord
    public record NotLoading(String id, String name, String missing) {
    }

    /**
     * What the caller sees. {@code personalEnabled} is the deployment's personal context setting, which
     * registration follows; {@code personalLoads} whether the caller's items load into a conversation in the Universe the
     * request names — the setting is on and the caller reaches that Universe, if it names one — and {@code notLoading} is
     * judged by it.
     * {@code organization} is every organization-owned item, read-only unless {@code canWriteOrganization};
     * {@code groups} the items of the Groups the caller is a member of, or of every Group for whoever writes or approves
     * shared items; {@code personal} the caller's own; {@code changes} the PENDING Approval Requests the caller may see.
     */
    @WireRecord
    public record Overview(Boolean personalEnabled, Boolean personalLoads, Boolean canWriteOrganization,
                           Boolean canApprove, List<Item> organization, List<Item> personal, List<Change> changes,
                           List<NotLoading> notLoading, List<GroupItems> groups) {
    }

    /**
     * Another person's items, opened by a Universe Admin of that person's Universe; {@code personalEnabled} is the
     * deployment's personal context setting.
     */
    @WireRecord
    public record PersonItems(String userId, Boolean personalEnabled, List<Item> personal, List<NotLoading> notLoading) {
    }

    /** Registering a person-owned item. */
    @WireRecord
    public record ItemInput(String kind, String name, String description, String body) {
    }

    /** A registered item and the memories registering it turned off (one memory is on per node). */
    @WireRecord
    public record Registered(Item item, List<String> turnedOff) {
    }

    /** Editing a person-owned item. {@code name} renames, and only on another person's items (the owner's screen does not rename). */
    @WireRecord
    public record ContentInput(String name, String description, String body) {
    }

    @WireRecord
    public record ActiveInput(Boolean on) {
    }

    /** The memories that turning this one on, or moving it to load here, turned off. */
    @WireRecord
    public record ActiveResult(List<String> turnedOff) {
    }

    /**
     * Asking for a change to an organization-owned item, or with {@code groupId} to that Group's item. CREATE takes
     * {@code kind}, {@code name}, {@code body}, {@code description} for a skill, and {@code on} (absent is off); EDIT
     * takes {@code itemId}, {@code body}, {@code description} and optionally a new {@code name}; ON, OFF and DELETE take
     * {@code itemId}.
     */
    @WireRecord
    public record ChangeInput(String action, String itemId, String kind, String name, String description, String body,
                              Boolean on, String groupId) {

        public ChangeInput(String action, String itemId, String kind, String name, String description, String body,
                           Boolean on) {
            this(action, itemId, kind, name, description, body, on, null);
        }
    }

    @WireRecord
    public record ChangeList(List<Change> changes) {
    }

    /**
     * One commit of a person's own items. {@code trigger} is MANUAL,
     * BEFORE_AGENT_EDIT, BEFORE_RESTORE or RESTORE; {@code restoredFrom} is the commit a RESTORE went back to; {@code names}
     * the items it holds, those that do not load included.
     */
    @WireRecord
    public record Commit(Long id, Long at, String trigger, Long restoredFrom, List<String> names) {
    }

    /** Newest first. */
    @WireRecord
    public record CommitList(List<Commit> commits) {
    }

    /** {@code commit} is absent when nothing changed since the last commit, so none was taken. */
    @WireRecord
    public record CommitResult(Commit commit) {
    }

    /** {@code registered} is always 0: the import registers no person-owned item. */
    @WireRecord
    public record ImportResult(Integer requested, Integer registered, Integer skipped, List<String> warnings) {
    }
}
