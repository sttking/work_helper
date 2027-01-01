package com.daquv.quviweb.apps;

import java.util.List;

/**
 * What the agent keeps of one person, as it answered: who the person is, the app of their first screen, the pins and
 * last-opened times, the market picks, the folders and how many recent apps they want on the rail
 * ({@code recentApps}, null when not chosen). Ids in it may name apps the person can no longer open — readers
 * ignore those (they are kept for when the app comes back).
 */
public record AppPerson(String userId, String starred, List<Mark> marks, List<String> picked, List<Folder> folders,
                        Integer recentApps) {

    /** Nobody known: the agent could not be asked, or does not know the token. */
    public static final AppPerson NONE = new AppPerson(null, null, List.of(), List.of(), List.of());

    /**
     * {@code openedAt}: ISO-8601 instant text, null when the person never opened the app. {@code hidden}: the person hid it
     * from their own list. {@code pinOrder}: the place they gave the pin, smallest first, null when they gave none.
     */
    public record Mark(String appId, boolean pinned, String openedAt, boolean hidden, Integer pinOrder) {

        public Mark(String appId, boolean pinned, String openedAt, boolean hidden) {
            this(appId, pinned, openedAt, hidden, null);
        }

        public Mark(String appId, boolean pinned, String openedAt) {
            this(appId, pinned, openedAt, false);
        }
    }

    public record Folder(String id, String name, List<String> appIds) {
    }

    public AppPerson(String userId, String starred, List<Mark> marks, List<String> picked, List<Folder> folders) {
        this(userId, starred, marks, picked, folders, null);
    }

    public AppPerson {
        marks = marks == null ? List.of() : List.copyOf(marks);
        picked = picked == null ? List.of() : List.copyOf(picked);
        folders = folders == null ? List.of() : List.copyOf(folders);
    }
}
