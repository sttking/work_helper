package com.daquv.quviagent.contract;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The claims of an access token quring minted. A person's key is {@code sub}, the account's id; {@code name} is
 * for display. {@code quvi_roles} (role codes), {@code quvi_custom_roles} (Custom Role ids) and {@code quvi_universe_id}
 * (the assigned Universe id, null for none, always present) are the account as it was when the token was minted — the
 * data surface reads them; quring itself reads the account, not these. {@code aud} is a string or an
 * array; {@code exp} and {@code iat} are seconds.
 */
@WireRecord
public record Claims(String iss, String sub, JsonNode aud, Long iat, Long exp, String jti,
                     @JsonProperty("client_id") String clientId, String name,
                     @JsonProperty("quvi_roles") List<String> roles,
                     @JsonProperty("quvi_custom_roles") List<Long> customRoleIds,
                     @JsonProperty("quvi_universe_id") Long universeId) {
}
