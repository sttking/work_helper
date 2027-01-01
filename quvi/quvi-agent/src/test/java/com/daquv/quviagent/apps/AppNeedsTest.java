package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Role;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an app with no condition is seen by everyone; {"anyRole":[…]} is seen by a person holding at least one of
 * the listed built-in roles, written exactly as the role's name; any other condition, and a name that is not a built-in
 * role, is seen by nobody — not even by someone holding every role.
 *
 * Rule: QAP-C2
 */
class AppNeedsTest {

    private static final Set<Role> EVERY_ROLE = EnumSet.allOf(Role.class);

    private final ObjectMapper json = new ObjectMapper();

    private AppNeeds needs(String text) {
        return AppNeeds.parse(json, text);
    }

    @Test
    void noConditionIsEveryoneEvenAPersonWithNoRole() {
        assertThat(needs(null).admits(Set.of())).isTrue();
        assertThat(needs("null").admits(Set.of())).isTrue();
    }

    @Test
    void aListedRoleSeesItAndAPersonWithoutOneDoesNot() {
        AppNeeds needs = needs("{\"anyRole\":[\"AUDITOR\",\"SL_EDITOR\"]}");

        assertThat(needs.admits(Set.of(Role.AUDITOR))).isTrue();
        assertThat(needs.admits(Set.of(Role.SL_EDITOR, Role.ACCESS_ADMIN))).isTrue();
        assertThat(needs.admits(Set.of(Role.SYSTEM_ADMIN, Role.SL_MAINTAINER))).as("roles are not ranked").isFalse();
        assertThat(needs.admits(Set.of())).isFalse();
        assertThat(needs.admits(null)).isFalse();
    }

    @Test
    void aConditionOfAnotherShapeOrAnUnknownRoleIsSeenByNobody() {
        for (String other : new String[] {"{}", "{\"role\":\"AUDITOR\"}", "{\"anyRole\":[]}", "{\"anyRole\":\"AUDITOR\"}",
                "{\"anyRole\":[\"AUDITOR\"],\"allRoles\":[\"AUDITOR\"]}", "{\"anyRole\":[\"auditor\"]}",
                "{\"anyRole\":[\" AUDITOR\"]}", "{\"anyRole\":[\"AUDITOR\",\"OWNER\"]}", "{\"anyRole\":[1]}",
                "[\"AUDITOR\"]", "\"AUDITOR\"", "true", "not json"}) {
            assertThat(needs(other).admits(EVERY_ROLE)).as(other).isFalse();
        }
    }
}
