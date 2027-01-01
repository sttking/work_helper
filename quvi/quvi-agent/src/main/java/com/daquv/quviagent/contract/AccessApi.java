package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Bodies of the access settings at {@code /api/admin/permissions} and {@code /api/admin/custom-roles}, all for an Access
 * Admin. A permission is declared by a component of the product and only named here; a Custom Role holds some of them.
 * A Custom Role id is a decimal string: it does not fit a JavaScript number.
 */
public final class AccessApi {

    private AccessApi() {
    }

    /** One declared permission. Only a Custom Role holds it. */
    @WireRecord
    public record PermissionView(String name, String component, String description) {
    }

    @WireRecord
    public record PermissionList(List<PermissionView> items) {
    }

    /** "an IdP attribute {@code attribute} carries {@code value}"; a list attribute matches when one element equals it. */
    @WireRecord
    public record IdpMapping(String attribute, String value) {
    }

    /**
     * A Custom Role as it is now. {@code holders} are the account ids an Access Admin gave it to; those who hold it through
     * {@code idpMappings} are not listed, since an IdP sign-in decides them.
     */
    @WireRecord
    public record CustomRole(String id, String name, String description, List<String> permissions,
                             List<String> holders, List<IdpMapping> idpMappings) {
    }

    @WireRecord
    public record CustomRoleList(List<CustomRole> items) {
    }

    /** Body of create ({@code name} required) and change (an absent field is kept; {@code permissions} replaces). */
    @WireRecord
    public record CustomRoleInput(String name, String description, List<String> permissions) {
    }

    /** Replaces the holders an Access Admin gave. */
    @WireRecord
    public record HoldersRequest(List<String> holders) {
    }

    /** Replaces the Custom Role's IdP mappings; the holders they give change at each person's next IdP sign-in. */
    @WireRecord
    public record IdpMappingsRequest(List<IdpMapping> mappings) {
    }
}
