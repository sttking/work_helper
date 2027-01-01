package com.daquv.quviweb.apps;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quviweb.apps.AppRegistryController.AppSummary;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The person's apps as the list screen and the rail read them: grouped, searched, ordered and paged here, never in the
 * browser. Pure — everything it needs is passed in, so what the person may open is decided before it is called.
 */
public final class AppListing {

    /** The rail holds this many of the most recently opened apps unless the person chose another number. */
    public static final int RECENT_ON_RAIL = 5;

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    /** Folder filter value for the apps that stand in no folder. */
    public static final String NO_FOLDER = "none";

    /** Group filter value for the shared apps the person hid from their own list. */
    public static final String HIDDEN = "hidden";

    /** {@code MANAGED}: someone else's app that was never shared with the person, who opens it only as an operator. */
    public enum Group {
        MINE, SHARED, PRODUCT, ORGANIZATION, MANAGED;

        static Group of(String text) {
            try {
                return valueOf(text.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("group must be one of mine, shared, product, organization, managed, hidden");
            }
        }

        @JsonValue
        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Order {
        NAME, OPENED, CHANGED;

        static Order of(String text) {
            try {
                return valueOf(text.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("order must be one of name, opened, changed");
            }
        }
    }

    /**
     * What a list request asks; blank text is "not given". With no group it asks for the person's own list, which holds
     * neither a managed app nor a hidden one; {@code hidden} asks for the hidden ones, and then {@code group} is null.
     */
    public record Query(String text, Group group, boolean hidden, String folder, Order order, int page, int size) {

        /** @throws IllegalArgumentException when {@code group} or {@code order} is given and is not one of its values */
        public static Query of(String q, String group, String folder, String order, Integer page, Integer size) {
            boolean hidden = group != null && HIDDEN.equalsIgnoreCase(group.strip());
            return new Query(q == null || q.isBlank() ? null : q.strip(),
                    hidden || group == null || group.isBlank() ? null : Group.of(group), hidden,
                    folder == null || folder.isBlank() ? null : folder.strip(),
                    order == null || order.isBlank() ? Order.NAME : Order.of(order),
                    page == null ? 1 : Math.max(1, page),
                    size == null ? DEFAULT_SIZE : Math.min(MAX_SIZE, Math.max(1, size)));
        }
    }

    /** One app as the browser reads it; the person's own marks ride on it. */
    public record Listed(String id, String name, String icon, String rail, String bundleHash,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, List<String>> tools,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> dataEndpoints,
                         @JsonInclude(JsonInclude.Include.NON_NULL) AppVoice voice,
                         @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean shipped,
                         Group group,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String madeBy,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String visibility,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Boolean editable,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String changedAt,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String openedAt,
                         boolean starred, boolean pinned,
                         @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean hidden, String folderId) {

        /** Stands in the person's own list, the one drawn when no group is asked. */
        boolean inOwnList() {
            return group != Group.MANAGED && !hidden;
        }
    }

    /** What each group would hold if picked: under the request's search and folder, whatever group it asked for. A hidden app counts only in {@code hidden}. */
    public record Counts(int all, int mine, int shared, int product, int organization, int managed, int hidden) {
    }

    /**
     * The same split before any filter: how many stand in the person's own list, how many are managed and how many hidden.
     * {@code filedAside} is the ids of managed and hidden apps the person put in a folder, which a count of the own list leaves out.
     */
    public record Whole(int own, int managed, int hidden, List<String> filedAside) {
    }

    /** {@code openable} is every app the person can open, before any filter. */
    public record Page(List<Listed> items, int total, int page, int size, List<AppPerson.Folder> folders, Counts counts,
                       int openable, Whole whole) {
    }

    /** Why an app stands on the rail, top to bottom: the first screen, the pinned (and picked) ones, the recent ones. */
    public enum Place {
        FIRST, PINNED, RECENT;

        @JsonValue
        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Standing(@JsonUnwrapped Listed app, Place place) {
    }

    /** {@code recentApps}: how many recent apps the rail holds at most for this person. */
    public record Rail(List<Standing> items, int recentApps) {
    }

    private AppListing() {
    }

    /** {@code openable} is every app the person can open. A page past the end holds no items and still says the real total. */
    public static Page list(List<AppSummary> openable, AppPerson person, Query query) {
        List<Listed> all = listed(openable, person);
        String needle = query.text() == null ? null : query.text().toLowerCase(Locale.ROOT);
        List<Listed> matched = new ArrayList<>();
        for (Listed app : all) {
            if (needle != null && !app.name().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            if (query.folder() != null
                    && !(NO_FOLDER.equals(query.folder()) ? app.folderId() == null : query.folder().equals(app.folderId()))) {
                continue;
            }
            matched.add(app);
        }
        Counts counts = new Counts(own(matched), count(matched, Group.MINE), count(matched, Group.SHARED),
                count(matched, Group.PRODUCT), count(matched, Group.ORGANIZATION), count(matched, Group.MANAGED), hidden(matched));
        List<Listed> found = new ArrayList<>(matched);
        found.removeIf(app -> query.hidden() ? !app.hidden()
                : query.group() == null ? !app.inOwnList() : app.hidden() || app.group() != query.group());
        found.sort(comparator(query.order()));
        long from = (long) (query.page() - 1) * query.size();
        List<Listed> items = from >= found.size() ? List.of()
                : List.copyOf(found.subList((int) from, (int) Math.min(found.size(), from + query.size())));
        return new Page(items, found.size(), query.page(), query.size(), person.folders(), counts, all.size(),
                new Whole(own(all), count(all, Group.MANAGED), hidden(all),
                        all.stream().filter(app -> !app.inOwnList() && app.folderId() != null).map(Listed::id).toList()));
    }

    /**
     * What stands on the rail: the app of the first screen, the pinned ones in the person's order (those without one after, by
     * name) followed by the market picks, then the most recently opened of the rest — each app once, in the first place that
     * fits it, and only an app the person can open. A hidden app does not stand as a recent one; the first screen or a pin the person
     * set still holds it.
     */
    public static Rail rail(List<AppSummary> openable, AppPerson person) {
        List<Listed> all = listed(openable, person);
        Map<String, Listed> byId = new HashMap<>();
        all.forEach(app -> byId.put(app.id(), app));
        Map<String, Integer> order = new HashMap<>();
        person.marks().stream().filter(mark -> mark.pinOrder() != null).forEach(mark -> order.putIfAbsent(mark.appId(), mark.pinOrder()));
        Map<String, Standing> standing = new LinkedHashMap<>();
        Listed first = byId.get(person.starred());
        if (first != null) {
            standing.put(first.id(), new Standing(first, Place.FIRST));
        }
        all.stream().filter(Listed::pinned)
                .sorted(Comparator.comparing((Listed app) -> order.get(app.id()), Comparator.nullsLast(Comparator.<Integer>naturalOrder()))
                        .thenComparing(comparator(Order.NAME)))
                .forEach(app -> standing.putIfAbsent(app.id(), new Standing(app, Place.PINNED)));
        for (String id : person.picked()) {
            Listed pick = byId.get(id);
            if (pick != null) {
                standing.putIfAbsent(id, new Standing(pick, Place.PINNED));
            }
        }
        int recent = person.recentApps() == null ? RECENT_ON_RAIL : person.recentApps();
        // Counted after the others are taken out, so the group holds as many rows as the person chose.
        List<Listed> opened = all.stream().filter(app -> app.openedAt() != null && !app.hidden() && !standing.containsKey(app.id()))
                .sorted(comparator(Order.OPENED)).limit(recent).toList();
        opened.forEach(app -> standing.put(app.id(), new Standing(app, Place.RECENT)));
        return new Rail(List.copyOf(standing.values()), recent);
    }

    public static Optional<Listed> one(List<AppSummary> openable, AppPerson person, String id) {
        return listed(openable, person).stream().filter(app -> app.id().equals(id)).findFirst();
    }

    private static List<Listed> listed(List<AppSummary> openable, AppPerson person) {
        Map<String, AppPerson.Mark> marks = new HashMap<>();
        person.marks().forEach(mark -> marks.putIfAbsent(mark.appId(), mark));
        Set<String> openableIds = new HashSet<>();
        openable.forEach(app -> openableIds.add(app.id()));
        // An id in a folder that names no openable app is skipped here, so it never claims a place; the first folder wins.
        Map<String, String> folderOf = new HashMap<>();
        for (AppPerson.Folder folder : person.folders()) {
            for (String appId : folder.appIds()) {
                if (openableIds.contains(appId)) {
                    folderOf.putIfAbsent(appId, folder.id());
                }
            }
        }
        List<Listed> all = new ArrayList<>();
        for (AppSummary app : openable) {
            AppPerson.Mark mark = marks.get(app.id());
            Group group = groupOf(app, person.userId());
            all.add(new Listed(app.id(), app.name(), app.icon(), app.rail(), app.bundleHash(), app.tools(),
                    app.dataEndpoints(), app.voice(), app.shipped(), group, app.madeBy(), app.visibility(), app.editable(), app.changedAt(),
                    mark == null ? null : mark.openedAt(), app.id().equals(person.starred()),
                    mark != null && mark.pinned(),
                    group == Group.SHARED && mark != null && mark.hidden(), folderOf.get(app.id())));
        }
        return all;
    }

    private static Group groupOf(AppSummary app, String userId) {
        if (app.shipped()) {
            return Group.PRODUCT;
        }
        if (app.madeBy() == null) {
            return Group.ORGANIZATION;
        }
        if (app.madeBy().equals(userId)) {
            return Group.MINE;
        }
        return app.byRole() ? Group.MANAGED : Group.SHARED;
    }

    private static int count(List<Listed> apps, Group group) {
        return (int) apps.stream().filter(app -> app.group() == group && !app.hidden()).count();
    }

    private static int own(List<Listed> apps) {
        return (int) apps.stream().filter(Listed::inOwnList).count();
    }

    private static int hidden(List<Listed> apps) {
        return (int) apps.stream().filter(Listed::hidden).count();
    }

    private static Comparator<Listed> comparator(Order order) {
        Comparator<Listed> byName = Comparator.comparing((Listed app) -> app.name().toLowerCase(Locale.ROOT))
                .thenComparing(Listed::id);
        return switch (order) {
            case NAME -> byName;
            case OPENED -> Comparator.comparing((Listed app) -> instant(app.openedAt()),
                    Comparator.nullsLast(Comparator.<Instant>reverseOrder())).thenComparing(byName);
            case CHANGED -> Comparator.comparing((Listed app) -> instant(app.changedAt()),
                    Comparator.nullsLast(Comparator.<Instant>reverseOrder())).thenComparing(byName);
        };
    }

    // A time this server cannot read counts as unknown rather than failing the list.
    private static Instant instant(String text) {
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
