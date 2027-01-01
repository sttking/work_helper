package com.daquv.quviagent.contract;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Bodies of the people screens at {@code /api/admin/users}, {@code /api/admin/roles},
 * {@code /api/admin/role-idp-mappings} and {@code /api/admin/signup-codes}, and of {@code /api/me}. A time is epoch
 * milliseconds; an id quring made is a decimal string, since it does not fit a JavaScript number. A password or a
 * Signup Code appears only in the one answer that made it.
 *
 * <p>Trap: a body that carries a password or code prints {@code [hidden]} in its {@code toString}.
 */
public final class PeopleApi {

    private PeopleApi() {
    }

    /**
     * The person the token names, as the account is now — what the shell needs to choose the screens it shows.
     * {@code universeIds} are the person's Universes (those linked to the Groups they are a member of), smallest id
     * first — a conversation may stand in one of them; {@code defaultUniverseId} is the one it stands in when it names
     * none, absent when they have none. {@code featuresOff} are the features a Group of theirs turned off, as
     * {@link GroupsApi.Restrictions} names them; absent when none is.
     */
    @WireRecord
    public record Me(String id, String name, List<String> roles, List<Long> universeIds, Long defaultUniverseId,
                     List<String> featuresOff) {
    }

    /**
     * One account. {@code roles} are those an Access Admin gave, {@code idpRoles} those the last IdP sign-in gave;
     * {@code customRoles} are Custom Role ids. {@code state} is {@code active}, {@code revoked} or {@code expired}, as
     * the server judges it now. {@code secondStep}: a second factor is on. {@code uiProbe}: how far the screen check
     * door enters this account — {@code OFF}, {@code READ_ONLY} or {@code FULL}. {@code universeIds} are the
     * account's Universes and {@code universeId} its default one; {@code groupIds} the Groups it is a member of now.
     */
    @WireRecord
    public record Account(String id, String name, List<String> roles, List<String> idpRoles, List<String> customRoles,
                          Long universeId, String state, Long expiresAt, Long revokedAt, Boolean hasPassword,
                          Boolean mustChangePassword, Boolean secondStep, String issueReason, String uiProbe,
                          List<Long> universeIds, List<String> groupIds) {
    }

    /** {@code canChange}: the caller may change accounts; {@code passwordLogin}: an issued password can be used. */
    @WireRecord
    public record AccountList(List<Account> items, Boolean canChange, Boolean passwordLogin) {
    }

    /**
     * Body of create ({@code id}, {@code name} required) and change (only {@code name} and {@code issueReason}; an absent one is kept).
     * {@code withPassword} is read by create: absent, a password is made only while no IdP is connected.
     */
    @WireRecord
    public record AccountInput(String id, String name, List<String> roles, Long expiresAt, String issueReason,
                               Boolean withPassword) {
    }

    /** {@code password} is the issued password, shown this once; absent when the account was made without one. */
    @WireRecord
    public record AccountIssued(Account account, String password) {
        @Override
        public String toString() {
            return "AccountIssued[hidden]";
        }
    }

    /** Replaces the built-in roles an Access Admin gave; an empty list withdraws them all. */
    @WireRecord
    public record RolesRequest(List<String> roles) {
    }

    /** {@code mode}: {@code OFF}, {@code READ_ONLY} or {@code FULL}. */
    @WireRecord
    public record UiProbeRequest(String mode) {
    }

    /** An absent {@code expiresAt} clears the expiry. */
    @WireRecord
    public record ExpiryRequest(Long expiresAt) {
    }

    @WireRecord
    public record PasswordIssued(String password) {
        @Override
        public String toString() {
            return "PasswordIssued[hidden]";
        }
    }

    /** A built-in role: {@code idpGrantable} is false for the deployment-wide roles, which no mapping or Signup Code gives. */
    @WireRecord
    public record BuiltInRole(String code, Boolean deploymentWide, Boolean idpGrantable, Long holders) {
    }

    @WireRecord
    public record BuiltInRoleList(List<BuiltInRole> items) {
    }

    /** "an IdP attribute {@code attribute} carries {@code value}" gives {@code role}. */
    @WireRecord
    public record RoleIdpMapping(String role, String attribute, String value) {
    }

    /** {@code idpSignIn}: this deployment signs people in through an IdP, the one door that reads these lines. */
    @WireRecord
    public record RoleIdpMappingList(List<RoleIdpMapping> items, Boolean idpSignIn) {
    }

    @WireRecord
    public record RoleIdpMappingsRequest(List<RoleIdpMapping> mappings) {
    }

    /** {@code attributes} are the ID token claims to try; they are judged and forgotten. */
    @WireRecord
    public record RoleIdpPreviewRequest(List<RoleIdpMapping> mappings, JsonNode attributes) {
    }

    /** {@code result}: {@code takes}, {@code noMatch}, or {@code deploymentWide} (a mapping never gives that role). */
    @WireRecord
    public record RoleIdpPreviewLine(RoleIdpMapping mapping, String result) {
    }

    /** {@code roles}: the built-in roles an IdP sign-in with these attributes would give. */
    @WireRecord
    public record RoleIdpPreview(List<RoleIdpPreviewLine> lines, List<String> roles) {
    }

    /**
     * {@code state} is {@code usable}, {@code revoked}, {@code expired} (its own expiry or {@code accountExpiresAt}
     * has passed) or {@code spent}. {@code groupIds} are quring groups an admitted account becomes a direct member of;
     * {@code universeId} is the Universe quvi's own signup reads from the same code.
     */
    @WireRecord
    public record SignupCode(String id, List<String> roles, Long universeId, Integer maxUses, Integer usedCount,
                             Long expiresAt, Long revokedAt, String state, String createdBy, Long createdAt,
                             Long accountExpiresAt, String issueReason, List<String> groupIds) {
    }

    @WireRecord
    public record SignupCodeList(List<SignupCode> items) {
    }

    /**
     * {@code expiresAt} absent: the default validity. {@code groupIds}: quring groups the admitted account joins.
     * {@code universeId} is read only when those Groups reach no Universe (absent: the issuer's default Universe) — it
     * fills the Universe quvi's own signup reads from the code.
     */
    @WireRecord
    public record SignupCodeInput(List<String> roles, Long universeId, Integer maxUses, Long expiresAt,
                                  Long accountExpiresAt, String issueReason, List<String> groupIds) {
    }

    /** {@code code} is shown this once; only its hash is kept. */
    @WireRecord
    public record SignupCodeIssued(String code, SignupCode signupCode) {
        @Override
        public String toString() {
            return "SignupCodeIssued[hidden]";
        }
    }
}
