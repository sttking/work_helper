package com.daquv.quviweb.apps;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The condition ({@code needs}) under which a product-shipped app is listed: absent or null is everyone,
 * {@code {"anyRole":[built-in role names]}} is a person who holds one of them now. The agent reads its own apps' the same
 * way, except that a shape it does not know hides the app there instead of refusing it.
 */
public final class AppNeeds {

    static final String ANY_ROLE = "anyRole";

    // quring's built-in roles, by the names the agent's people answer carries.
    static final Set<String> BUILT_IN_ROLES = Set.of("SYSTEM_ADMIN", "ACCESS_ADMIN", "UNIVERSE_ADMIN", "SL_EDITOR",
            "SL_APPROVER", "SL_MAINTAINER", "AUDITOR");

    private static final AppNeeds EVERYONE = new AppNeeds(null);

    // null: everyone.
    private final Set<String> anyRole;

    private AppNeeds(Set<String> anyRole) {
        this.anyRole = anyRole;
    }

    /**
     * @throws IllegalArgumentException for any other shape, an empty list, or a name that is not a built-in role as written
     *                                  — the product wrote it, so a typo stops the console rather than hiding the app
     */
    public static AppNeeds of(JsonNode needs) {
        if (needs == null || needs.isNull()) {
            return EVERYONE;
        }
        JsonNode names = needs.path(ANY_ROLE);
        if (!needs.isObject() || needs.size() != 1 || !names.isArray() || names.isEmpty()) {
            throw new IllegalArgumentException("needs must be null or {\"" + ANY_ROLE + "\": [built-in role names]}");
        }
        Set<String> roles = new LinkedHashSet<>();
        for (JsonNode name : names) {
            if (!name.isTextual() || !BUILT_IN_ROLES.contains(name.asText())) {
                throw new IllegalArgumentException("needs: '" + name + "' is not a built-in role");
            }
            roles.add(name.asText());
        }
        return new AppNeeds(Set.copyOf(roles));
    }

    public boolean everyone() {
        return anyRole == null;
    }

    /** @param held the built-in roles the person holds now; not read when {@link #everyone()}, so null is allowed */
    public boolean admits(Collection<String> held) {
        return anyRole == null || (held != null && held.stream().anyMatch(anyRole::contains));
    }
}
