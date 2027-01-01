package com.daquv.quviagent.contract;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Bodies of the Groups screens at {@code /api/admin/groups} and of an account's kept Request Attributes at
 * {@code /api/admin/users/{id}/attributes}. A Group id is a decimal string (it does not fit a JavaScript number); a
 * Universe id is a number, as in a token's {@code quvi_universe_id}; a time is epoch milliseconds.
 */
public final class GroupsApi {

    private GroupsApi() {
    }

    /**
     * One Group. {@code source} is {@code QURING} (made on quring) or {@code IDP} (given by the IdP, whose
     * {@code idpKey} names it there). {@code members} are the accounts listed in it — added directly to a quring group,
     * or pushed by the IdP into an IdP group; accounts its {@code joinCondition} admits are not listed, since they are
     * judged at each read. {@code madeForUniverseId} is the Universe the first start made it for. A caller who reads only
     * the names of their own Groups gets {@code id} and {@code name} alone.
     */
    @WireRecord
    public record Group(String id, String name, String source, String idpKey, List<Long> universeIds,
                        String joinCondition, List<String> members, Restrictions restrictions, Long madeForUniverseId,
                        Long updatedAt, String updatedBy) {
    }

    /**
     * What a Group narrows. {@code toolsOff}: tools turned off. {@code models}: the registered model ids its members may
     * choose; absent or empty means the Group names no list. {@code toolsAsk}: tools that ask the person before each call.
     * {@code serversOnly}: registered MCP Servers only members of a Group naming them meet; absent on a write keeps them.
     * {@code featuresOff}: features its members do not have — {@code MESSAGES}, {@code MARKET}, {@code ANNOUNCEMENTS},
     * {@code ORGANIZATION_CONTEXT}, {@code PERSONAL_MCP_SERVERS},
     * {@code CLOSED_SERVERS_IN_APPS}; absent on a write keeps them.
     */
    @WireRecord
    public record Restrictions(List<String> toolsOff, List<String> models, List<String> toolsAsk,
                               List<String> serversOnly, List<String> featuresOff) {
    }

    /**
     * {@code canMake}: the caller makes, renames and deletes quring groups and changes their members.
     * {@code canLink}: the caller links and unlinks Universes. {@code canRestrict}: the caller sets restrictions.
     */
    @WireRecord
    public record GroupList(List<Group> items, Boolean canMake, Boolean canLink, Boolean canRestrict) {
    }

    /**
     * Making a quring group ({@code name} required) or changing one (an absent field is kept). An empty
     * {@code joinCondition} removes it.
     */
    @WireRecord
    public record GroupInput(String name, String joinCondition) {
    }

    /** Adds and removes direct members of a quring group by account id. */
    @WireRecord
    public record MembersRequest(List<String> add, List<String> remove) {
    }

    /** Replaces the Universes a Group is linked to; an empty list unlinks them all. */
    @WireRecord
    public record UniversesRequest(List<Long> universeIds) {
    }

    /** One kept Request Attribute. {@code list}: given as a list (a token carries it as one). {@code source}: IDP or ADMIN. */
    @WireRecord
    public record Attribute(String name, List<String> values, Boolean list, String source) {
    }

    @WireRecord
    public record AttributeList(List<Attribute> items) {
    }

    /** Keeps {@code name} with {@code value}: a string, or a list of strings. */
    @WireRecord
    public record AttributeInput(String name, JsonNode value) {
    }

    @WireRecord
    public record AttributeName(String name) {
    }
}
