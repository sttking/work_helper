package com.daquv.quviagent.group;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.IdpSignIns;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * IdP 로그인의 ID token 이 말한 것으로 계정의 클레임 구성원과 클레임이 준 Request Attribute 를 간다 — 로그인마다 통째로. 그룹 클레임이
 * 정해지지 않았으면 클레임 구성원은 없고, 매핑하지 않은 클레임은 지니지 않는다.
 */
@Component
class IdpClaims implements IdpSignIns {

    private final IdpMappings mappings;
    private final IdpGroups groups;
    private final KeptAttributes attributes;

    IdpClaims(IdpMappings mappings, IdpGroups groups, KeptAttributes attributes) {
        this.mappings = mappings;
        this.groups = groups;
        this.attributes = attributes;
    }

    @Override
    public void signedIn(String userId, JsonNode claims) {
        Optional<String> claim = mappings.groupClaim();
        groups.replaceClaimMemberships(userId, claim.map(c -> texts(claims.get(c))).orElse(List.of()));
        Map<String, Object> given = new LinkedHashMap<>();
        for (IdpMappings.Line line : mappings.lines(IdpMappings.Source.CLAIM)) {
            Object value = value(claims.get(line.from()));
            if (value != null) {
                given.put(line.name(), value);
            }
        }
        attributes.replaceFromIdp(userId, given, mappings.names(IdpMappings.Source.SCIM));
    }

    // 글 하나이거나 글의 배열 — IdP 가 숫자·참거짓으로 준 값은 글로 읽는다. 그 밖의 모양은 KeptAttributes 가 버리고 남긴다.
    private static Object value(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isValueNode()) {
            return node.asText();
        }
        if (node.isArray()) {
            List<Object> out = new ArrayList<>();
            node.forEach(n -> out.add(n.isValueNode() ? n.asText() : n));
            return out;
        }
        return node;
    }

    // 그룹 클레임은 글의 배열이 보통이고, 글 하나로 주는 IdP 도 있다.
    private static List<String> texts(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node == null || node.isNull()) {
            return out;
        }
        if (node.isArray()) {
            node.forEach(n -> {
                if (n.isValueNode()) {
                    out.add(n.asText());
                }
            });
        } else if (node.isValueNode()) {
            out.add(node.asText());
        }
        return out;
    }
}
