package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changedNamed;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.pccall.PcGrantCopies;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SettingRejectedException;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 사람들의 PC 파일을 쓰는 기능의 배포 설정(PCF-C5). 화면이 없다 — 대화에서만 읽고 바꾼다. */
@Component
class PcFilesArea extends SystemAdminArea {

    private static final long MB = 1024L * 1024;
    // Audit Log 의 칸이 받는 길이.
    private static final int MAX_CODE = 64;
    private static final List<String> SCOPES = List.of("conversation", "standing");
    private static final List<String> UNREADABLE = List.of("ask", "run");
    private static final Map<String, PcFileSettings.Added> LISTS = new LinkedHashMap<>();

    static {
        LISTS.put("place", PcFileSettings.Added.BLOCKED);
        LISTS.put("word", PcFileSettings.Added.WORD);
        LISTS.put("label", PcFileSettings.Added.LABEL);
        LISTS.put("form", PcFileSettings.Added.FORM);
        LISTS.put("allowedWindow", PcFileSettings.Added.ALLOWED_WINDOW);
        LISTS.put("blockedWindow", PcFileSettings.Added.BLOCKED_WINDOW);
    }

    private final SystemAdmins admins;
    private final PcFileSettings settings;
    private final PcGrantCopies grants;
    private final AuditLog audit;

    PcFilesArea(SystemAdmins admins, PcFileSettings settings, PcGrantCopies grants, AuditLog audit) {
        super(admins);
        this.admins = admins;
        this.settings = settings;
        this.grants = grants;
        this.audit = audit;
    }

    @Override
    public String name() {
        return "pc-files";
    }

    @Override
    Optional<String> delegatedTo() {
        return Optional.of(SettingPermissions.PC_FILES_CONFIGURE);
    }

    @Override
    public String summary() {
        return "Whether conversations may find, read and change files on their own person's PC through the desktop app (off until set), "
                + "and what the deployment decides there; and which other things of the PC they may use, such as its camera, screen, mouse and keyboard (each on until set), and in which windows. Nothing on a PC is open until its person grants it in the app. 'set' "
                + "changes the switch, what a grant starts from, how standing grants go, and the held-only and size limits; 'add' and "
                + "'delete' take one of place, word, label, form, allowedWindow or blockedWindow, at most " + PcFileSettings.MAX_PLACES + " of each. The product's own "
                + "words and forms always count. What a person granted or blocked is not here: it is kept on their PC alone";
    }

    @Override
    public String screen() {
        return "PC files";
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "add", "delete");
    }

    @Override
    public List<SettingField> fields() {
        List<SettingField> fields = new ArrayList<>(List.of(
                SettingField.of("enabled", "boolean", "set: true turns the feature on, false off"),
                SettingField.of("heldOnly", "boolean", "set: true allows only PCs whose operating system itself can keep the "
                        + "app's file program out of what is blocked"),
                SettingField.of("maxFileMb", "integer", "set: the largest file read, in MB; 0 is no limit beyond the "
                        + "workspace's own"),
                SettingField.of("grantScope", "string", "set: how long a grant starts as: conversation, or standing until it is "
                        + "withdrawn. The person can change it in the window").oneOf(SCOPES),
                SettingField.of("grantSubfolders", "boolean", "set: true starts a folder's grant with everything under it"),
                SettingField.of("standingAllowed", "boolean", "set: whether a person may make a grant standing"),
                SettingField.of("standingDays", "integer", "set: how many days a standing grant lasts; 0 is until it is withdrawn"),
                SettingField.of("unreadable", "string", "set: a file whose text the app cannot read, such as a scan: ask the person "
                        + "first, or run without asking").oneOf(UNREADABLE),
                SettingField.of("readingOnly", "boolean", "set: true lets files only be found and read, never saved or created"),
                SettingField.of("hideWindowNames", "boolean", "set: true keeps the names and paths of files and folders that stand on "
                        + "the desktop app's windows from the agent that looks at the person's screen, with how many there are and how "
                        + "big, and out of what is kept of a talk with the voice from then on and what the voice hands to the agent; false, the "
                        + "first value, lets it read them as the person sees them"),
                SettingField.of("word", "string", "add, delete: a word in a file's name that makes the app ask before it is read"),
                SettingField.of("label", "string", "add, delete: the name of a sensitivity label that makes the app ask"),
                SettingField.of("form", "string", "add, delete: the form of a number in a file's text that makes the app ask; # is one "
                        + "digit, anything else stands for itself, as in ###-##-#####"),
                SettingField.of("place", "string", "add, delete: a path on the PC, which may use its variables such as "
                        + "%USERPROFILE%, or a name pattern such as *.pst. The file tools are kept out of it, and commands are not: they are "
                        + "kept out of what the person blocked"),
                SettingField.of("allowedWindow", "string", "add, delete: a window agents may see and use, by its program's file name such as "
                        + "excel.exe or by words of its title; with one on the list every other window is closed to them"),
                SettingField.of("blockedWindow", "string", "add, delete: a window agents neither see nor use, named the same way; it is "
                        + "closed even where it is allowed"),
                SettingField.of("mouseClicks", "boolean", "set: whether agents that may use the mouse also click and drag; false leaves them "
                        + "moving the pointer and scrolling. True until set"),
                SettingField.of("keepBlockedOffScreen", "boolean", "set: whether a window seen to show a folder its person blocked is neither pressed, typed "
                        + "into nor in a picture: the file explorer, the windows that open or save a file, and those that tell the path of what "
                        + "they show. What another program shows without telling its path is not known. True until set")));
        PcThing.offered().forEach(t -> fields.add(SettingField.of(t.getId(), "boolean", "set: whether conversations may use " + t.getCalled()
                + " of their own person's PC (" + t.getDoes() + ") once that person grants it in the app; true until set, apart from 'enabled'")));
        fields.add(SettingField.of("shellAsk", "string", "set: which commands on the PC the app asks about before they run, as the window that "
                + "grants the command line starts out: risky (those that delete, install, change settings, or run code the app cannot read; the "
                + "first value), never, or always").oneOf(PcFileSettings.ShellAsks.WAYS));
        fields.add(SettingField.of("shellAskHeld", "boolean", "set: true keeps people from choosing to be asked less than shellAsk; false until set"));
        fields.add(SettingField.of("shellKeepsBlocked", "boolean", "set: whether commands on the PC are kept out of the folders their person "
                + "blocked, as the file tools are. For that the app changes the permissions of those folders, and puts them back once one is "
                + "unblocked; a command that Windows cannot keep out is asked about first. True until set; false lets commands reach them"));
        return List.copyOf(fields);
    }

    @Override
    public Object read(String person) {
        return view(settings.get());
    }

    private static Map<String, Object> view(PcFileSettings.Policy p) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", p.on());
        out.put("heldOnly", p.heldOnly());
        out.put("maxFileMb", p.maxBytes() == null ? 0 : p.maxBytes() / MB);
        out.put("grantScope", scope(p.grant().standing()));
        out.put("grantSubfolders", p.grant().subfolders());
        out.put("standingAllowed", p.grant().standingAllowed());
        out.put("standingDays", days(p.grant()));
        out.put("unreadable", unreadable(p.look().runUnreadable()));
        out.put("readingOnly", p.readingOnly());
        out.put("hideWindowNames", p.hideWindowNames());
        PcThing.offered().forEach(t -> out.put(t.getId(), p.open(t)));
        out.put("shellAsk", p.shell().way());
        out.put("shellAskHeld", p.shell().held());
        out.put("shellKeepsBlocked", p.shell().keepsBlocked());
        out.put("mouseClicks", p.hands().clicking());
        out.put("keepBlockedOffScreen", p.hands().keepBlocked());
        out.put("allowedWindows", p.hands().allowed());
        out.put("blockedWindows", p.hands().blocked());
        out.put("words", p.look().words());
        out.put("labels", p.look().labels());
        out.put("forms", p.look().forms());
        out.put("blockedPlaces", p.blocked());
        return out;
    }

    private static String scope(boolean standing) {
        return SCOPES.get(standing ? 1 : 0);
    }

    private static String unreadable(boolean run) {
        return UNREADABLE.get(run ? 1 : 0);
    }

    private static int days(PcFileSettings.Grant grant) {
        return grant.standingDays() == null ? 0 : grant.standingDays();
    }

    private static CardValue megabytes(long mb) {
        return new CardValue(String.valueOf(mb), mb == 0 ? Words.say("card.value.noOwnLimit") : mb + " MB", false);
    }

    private static CardValue lasts(int days) {
        return days == 0 ? new CardValue("0", Words.say("card.value.untilWithdrawn"), false) : RoomsArea.kept(days);
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        PcFileSettings.Policy now = settings.get();
        List<ConfirmCard.Change> changes = list();
        if (!"set".equals(edit.op())) {
            boolean add = "add".equals(edit.op());
            Entry entry = entry(edit);
            if (now.added(entry.list()).contains(entry.value()) != add) {
                changes.add(change(entry.field(), add ? null : entry.value(),
                        add ? entry.value() : CardValue.word("deleted")));
            }
            return new SettingPlan(null, changes, effect(entry, add, now), null);
        }
        PcFileSettings.Patch patch = patch(edit);
        if (patch.on() != null) {
            changedNamed(changes, "enabled", Words.say("card.item.pc-files.enabled"), now.on(), patch.on());
        }
        if (patch.heldOnly() != null) {
            changed(changes, "heldOnly", now.heldOnly(), patch.heldOnly());
        }
        if (patch.maxBytes() != null) {
            changedNamed(changes, "maxFileMb", Words.say("card.item.pc-files.maxFileMb"), megabytes(now.maxBytes() == null ? 0 : now.maxBytes() / MB),
                    megabytes(patch.maxBytes() / MB));
        }
        if (patch.standing() != null) {
            changed(changes, "grantScope", CardValue.code("grantScope", scope(now.grant().standing())),
                    CardValue.code("grantScope", scope(patch.standing())));
        }
        if (patch.subfolders() != null) {
            changed(changes, "grantSubfolders", now.grant().subfolders(), patch.subfolders());
        }
        if (patch.standingAllowed() != null) {
            changed(changes, "standingAllowed", now.grant().standingAllowed(), patch.standingAllowed());
        }
        if (patch.standingDays() != null) {
            changed(changes, "standingDays", lasts(days(now.grant())), lasts(patch.standingDays()));
        }
        if (patch.runUnreadable() != null) {
            changed(changes, "unreadable", CardValue.code("unreadable", unreadable(now.look().runUnreadable())),
                    CardValue.code("unreadable", unreadable(patch.runUnreadable())));
        }
        if (patch.readingOnly() != null) {
            changed(changes, "readingOnly", now.readingOnly(), patch.readingOnly());
        }
        if (patch.hideWindowNames() != null) {
            changed(changes, "hideWindowNames", now.hideWindowNames(), patch.hideWindowNames());
        }
        patch.things().forEach((thing, open) -> changed(changes, thing.getId(), now.open(thing), open));
        if (patch.shellAsk() != null) {
            changed(changes, "shellAsk", CardValue.code("shellAsk", now.shell().way()),
                    CardValue.code("shellAsk", patch.shellAsk()));
        }
        if (patch.shellAskHeld() != null) {
            changed(changes, "shellAskHeld", now.shell().held(), patch.shellAskHeld());
        }
        if (patch.shellKeepsBlocked() != null) {
            changed(changes, "shellKeepsBlocked", now.shell().keepsBlocked(), patch.shellKeepsBlocked());
        }
        if (patch.clicking() != null) {
            changed(changes, "mouseClicks", now.hands().clicking(), patch.clicking());
        }
        if (patch.keepBlocked() != null) {
            changed(changes, "keepBlockedOffScreen", now.hands().keepBlocked(), patch.keepBlocked());
        }
        boolean turnsOn = Boolean.TRUE.equals(patch.on()) && !now.on();
        List<String> effects = new ArrayList<>();
        if (turnsOn) {
            effects.add(Words.say("card.effect.pc-files.on"));
            if (!(Boolean.TRUE.equals(patch.readingOnly()) || patch.readingOnly() == null && now.readingOnly())) {
                effects.add(Words.say("card.effect.pc-files.changing"));
            }
        }
        if (Boolean.FALSE.equals(patch.on()) && now.on()) {
            effects.add(Words.say("card.effect.pc-files.filesEnd"));
        } else if (Boolean.TRUE.equals(patch.readingOnly()) && !now.readingOnly()) {
            effects.add(Words.say("card.effect.pc-files.changingEnds"));
        }
        if (Boolean.FALSE.equals(patch.standingAllowed()) && now.grant().standingAllowed()) {
            effects.add(Words.say("card.effect.pc-files.standingEnds"));
        }
        if (patch.standingDays() != null && patch.standingDays() > 0 && (days(now.grant()) == 0 || patch.standingDays() < days(now.grant()))) {
            effects.add(Words.say("card.effect.pc-files.olderEnds", "days", patch.standingDays()));
        }
        if (Boolean.TRUE.equals(patch.runUnreadable()) && !now.look().runUnreadable()) {
            effects.add(Words.say("card.effect.pc-files.scans"));
        }
        patch.things().forEach((thing, open) -> {
            if (open && !now.open(thing)) {
                String called = "card.value.pcThing." + thing.getId();
                effects.add(Words.say("card.effect.pc-files.thing", "thing", Words.say(called),
                        "does", Words.say(called + ".does")));
            } else if (!open && now.open(thing)) {
                effects.add(Words.say("card.effect.pc-files.thingEnds", "thing", Words.say("card.value.pcThing." + thing.getId())));
            }
        });
        if ("never".equals(patch.shellAsk()) && !"never".equals(now.shell().way())) {
            effects.add(Words.say("card.effect.pc-files.neverAsk"));
        }
        if (Boolean.FALSE.equals(patch.shellKeepsBlocked()) && now.shell().keepsBlocked()) {
            effects.add(Words.say("card.effect.pc-files.shellReachesBlocked"));
        }
        if (Boolean.FALSE.equals(patch.keepBlocked()) && now.hands().keepBlocked()) {
            effects.add(Words.say("card.effect.pc-files.blockedOnScreen"));
        }
        if (Boolean.FALSE.equals(patch.hideWindowNames()) && now.hideWindowNames()) {
            effects.add(Words.say("card.effect.pc-files.windowNames"));
        }
        return new SettingPlan(null, changes, effects.isEmpty() ? null : String.join(" ", effects),
                turnsOn ? Words.say("card.warning.pc-files.on") : null);
    }

    private static String effect(Entry entry, boolean add, PcFileSettings.Policy now) {
        return switch (entry.list()) {
            case ALLOWED_WINDOW -> add && now.hands().allowed().isEmpty() ? Words.say("card.effect.pc-files.onlyWindow")
                    : !add && now.hands().allowed().size() == 1 ? Words.say("card.effect.pc-files.everyWindow") : null;
            case BLOCKED_WINDOW -> add ? null : Words.say("card.effect.pc-files.windowAgain");
            case BLOCKED -> add ? null : Words.say("card.effect.pc-files.unblocked");
            default -> add ? null : Words.say("card.effect.pc-files.unmarked");
        };
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            admins.require(person, SettingPermissions.PC_FILES_CONFIGURE, "this person may not change what agents do with files on PCs");
            PcFileSettings.Policy now = switch (edit.op()) {
                case "add" -> settings.add(person, entry(edit).list(), entry(edit).value());
                case "delete" -> settings.remove(person, entry(edit).list(), entry(edit).value());
                default -> grants.limit(person, patch(edit));
            };
            audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.SETTING_CHANGED,
                    "setting:pc-files", null, what(edit), null, null));
            return view(now);
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }

    // 더한 자리나 말은 싣지 않는다 — 어느 목록에 더했는지 뺐는지만 남는다(PCF-C6).
    private static String what(SettingEdit edit) {
        if (!"set".equals(edit.op())) {
            return edit.op() + ":" + entry(edit).field();
        }
        PcFileSettings.Patch p = patch(edit);
        List<String> set = new ArrayList<>();
        said(set, "enabled", p.on());
        said(set, "heldOnly", p.heldOnly());
        said(set, "maxFileMb", p.maxBytes() == null ? null : p.maxBytes() / MB);
        said(set, "grantScope", p.standing() == null ? null : scope(p.standing()));
        said(set, "grantSubfolders", p.subfolders());
        said(set, "standingAllowed", p.standingAllowed());
        said(set, "standingDays", p.standingDays());
        said(set, "unreadable", p.runUnreadable() == null ? null : unreadable(p.runUnreadable()));
        said(set, "readingOnly", p.readingOnly());
        said(set, "hideWindowNames", p.hideWindowNames());
        p.things().forEach((thing, open) -> said(set, thing.getId(), open));
        said(set, "shellAsk", p.shellAsk());
        said(set, "shellAskHeld", p.shellAskHeld());
        said(set, "shellKeepsBlocked", p.shellKeepsBlocked());
        said(set, "mouseClicks", p.clicking());
        said(set, "keepBlockedOffScreen", p.keepBlocked());
        String all = String.join(".", set);
        return all.length() <= MAX_CODE ? all : "set:" + set.size();
    }

    private static void said(List<String> set, String field, Object value) {
        if (value != null) {
            set.add(field + ":" + value);
        }
    }

    private record Entry(String field, PcFileSettings.Added list, String value) {
    }

    private static Entry entry(SettingEdit edit) {
        List<String> given = LISTS.keySet().stream().filter(field -> AreaSupport.has(edit, field)).toList();
        if (given.size() != 1) {
            throw SettingRefusal.invalid("give one of " + String.join(", ", LISTS.keySet()));
        }
        String field = given.get(0);
        try {
            return new Entry(field, LISTS.get(field), PcFileSettings.entry(LISTS.get(field), AreaSupport.require(edit, field)));
        } catch (SettingRejectedException e) {
            throw SettingRefusal.invalid("'" + field + "': " + e.getMessage());
        }
    }

    // 둘 가운데 하나인 칸 — 뒤의 것이면 참, 없으면 null.
    private static Boolean second(SettingEdit edit, String field, List<String> values) {
        String said = text(edit.value(field));
        if (said == null || said.isEmpty()) {
            return null;
        }
        if (!values.contains(said)) {
            throw SettingRefusal.invalid("'" + field + "' must be " + String.join(" or ", values));
        }
        return values.indexOf(said) == 1;
    }

    private static PcFileSettings.Patch patch(SettingEdit edit) {
        Long mb = longValue("maxFileMb", edit.value("maxFileMb"));
        if (mb != null && (mb < 0 || mb > Long.MAX_VALUE / MB)) {
            throw SettingRefusal.invalid("'maxFileMb' must be 0 or more");
        }
        String ask = text(edit.value("shellAsk"));
        if (ask != null && !ask.isEmpty() && !PcFileSettings.ShellAsks.WAYS.contains(ask)) {
            throw SettingRefusal.invalid("'shellAsk' must be one of " + String.join(", ", PcFileSettings.ShellAsks.WAYS));
        }
        return new PcFileSettings.Patch(flag("enabled", edit.value("enabled")), flag("heldOnly", edit.value("heldOnly")),
                mb == null ? null : mb * MB, second(edit, "grantScope", SCOPES), flag("grantSubfolders", edit.value("grantSubfolders")),
                flag("standingAllowed", edit.value("standingAllowed")), integer("standingDays", edit.value("standingDays")),
                second(edit, "unreadable", UNREADABLE), flag("readingOnly", edit.value("readingOnly")),
                flag("hideWindowNames", edit.value("hideWindowNames")), things(edit),
                ask == null || ask.isEmpty() ? null : ask, flag("shellAskHeld", edit.value("shellAskHeld")),
                flag("shellKeepsBlocked", edit.value("shellKeepsBlocked")),
                flag("mouseClicks", edit.value("mouseClicks")), flag("keepBlockedOffScreen", edit.value("keepBlockedOffScreen")));
    }

    private static Map<PcThing, Boolean> things(SettingEdit edit) {
        Map<PcThing, Boolean> things = new EnumMap<>(PcThing.class);
        for (PcThing thing : PcThing.offered()) {
            Boolean open = flag(thing.getId(), edit.value(thing.getId()));
            if (open != null) {
                things.put(thing, open);
            }
        }
        return things;
    }
}
