package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Bodies of what an Access Admin sets for the customer's IdP: the SCIM token at {@code /api/admin/scim/token} and which IdP
 * values quring keeps at {@code /api/admin/idp/mappings}. A time is epoch milliseconds.
 */
public final class IdpApi {

    private IdpApi() {
    }

    /**
     * Whether a SCIM token is issued, and since when. {@code scimUrl} is the SCIM base address to give the IdP's SCIM
     * client; the SCIM door answers only while a token is issued.
     */
    @WireRecord
    public record ScimToken(Boolean issued, Long issuedAt, String scimUrl) {
    }

    /** A token just issued — {@code token} is in this answer only, and replaces the one issued before. */
    @WireRecord
    public record ScimTokenIssued(String token, Long issuedAt, String scimUrl) {
        @Override
        public String toString() {
            return "ScimTokenIssued[hidden]";
        }
    }

    /**
     * One IdP value kept as a Request Attribute named {@code name}. {@code from} is a SCIM User attribute path
     * ({@code title}, {@code name.familyName},
     * {@code urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department}) or an ID token claim's name.
     */
    @WireRecord
    public record AttributeMapping(String from, String name) {
    }

    /**
     * Which IdP values become kept Request Attributes, and the claim an IdP sign-in reads its groups from. Nothing is kept
     * that no line names; with no {@code groupClaim} a sign-in gives no Group. Sending it replaces all three; an absent
     * or empty {@code groupClaim} removes it.
     */
    @WireRecord
    public record Mappings(String groupClaim, List<AttributeMapping> scim, List<AttributeMapping> claims) {
    }

    /**
     * The customer IdP quring signs people in through, as saved. {@code clientSecretStored} says whether a secret is
     * kept — it is never returned. {@code redirectUri} is the address to register at the IdP. {@code source} is
     * {@code screen} once an operator saved it and {@code environment} while the value is the deployment's first one.
     */
    @WireRecord
    public record Connection(Boolean configured, String issuerUri, String clientId, Boolean clientSecretStored,
                             String scopes, String name, Boolean requireVerifiedEmail,
                             List<String> allowedDomains, List<String> allowedEmails, String redirectUri) {
    }

    /**
     * Saves the connection. {@code clientSecret} absent keeps the stored secret, a blank string removes it, a value
     * replaces it; the secret never comes back in an answer. {@code requireVerifiedEmail} absent keeps its current
     * value (true for a new connection). {@code allowedDomains} absent keeps the current ones, empty removes them: with
     * none, everyone the IdP admits signs in. {@code allowedEmails} are single people let in beside those domains: absent
     * keeps them, and one left out of the list has the sign-ins of its account ended.
     */
    @WireRecord
    public record ConnectionSave(String issuerUri, String clientId, String clientSecret, String scopes, String name,
                                 Boolean requireVerifiedEmail, List<String> allowedDomains,
                                 List<String> allowedEmails) {
        @Override
        public String toString() {
            return "ConnectionSave[hidden]";
        }
    }

    /** What reaching the IdP's discovery document said. */
    @WireRecord
    public record ConnectionTest(Boolean ok, String message) {
    }
}
