package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Webhook 비밀 헤더의 값 — MCP Server Version 밖, 그 Webhook 의 MCP Server Version 이력 옆 칸에 헤더 이름별로 하나씩
 * 암호화해 둔다. OAuth client secret 과 같은 키·같은 스위치로 암호화된다(키가 없는 배포는 평문이다).
 *
 * <p>text_store 칸이다 — Webhook 을 지우면 이력과 함께 지워지고, 걷어낼 때 칸 하나를 더 안 쓰면 된다.
 *
 * <p>함정: 헤더 이름은 대소문자를 가리지 않는다. 정의의 이름과 저장된 이름의 글자 모양이 달라도 같은 헤더다.
 */
@Component
@RequiredArgsConstructor
public class WebhookSecretStore {

    static final String FIELD = "secrets";
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final TextStoreService textStoreService;
    private final SecretCipher secretCipher;
    private final ObjectMapper objectMapper;

    /**
     * 빈 값은 저장된 값을 그대로 둔다 — 값을 지우는 길은 그 헤더를 정의에서 빼는 것이다({@link #retain}).
     *
     * @return 저장돼 있던 값과 다른 값이 하나라도 있었는가 — 저장된 값을 열지 못하면 다른 것으로 본다
     */
    public boolean put(Long webhookId, Map<String, String> plaintextByHeader) {
        Map<String, String> stored = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        stored.putAll(readRaw(webhookId));
        boolean given = false;
        boolean differs = false;
        for (Map.Entry<String, String> e : plaintextByHeader.entrySet()) {
            if (e.getKey() == null || e.getKey().isBlank() || e.getValue() == null || e.getValue().isBlank()) continue;
            String value = e.getValue().trim();
            differs |= !value.equals(openQuietly(stored.get(e.getKey().trim())));
            stored.put(e.getKey().trim(), secretCipher.encrypt(value));
            given = true;
        }
        if (given) write(webhookId, stored);
        return differs;
    }

    /** {@code headerNames} 에 없는 이름의 값을 지운다. 이름은 대소문자를 가리지 않는다. */
    public void retain(Long webhookId, Set<String> headerNames) {
        Set<String> keep = headerNames.stream().map(n -> n.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        Map<String, String> stored = readRaw(webhookId);
        Map<String, String> kept = new LinkedHashMap<>();
        stored.forEach((name, sealed) -> {
            if (keep.contains(name.toLowerCase(Locale.ROOT))) kept.put(name, sealed);
        });
        if (kept.size() == stored.size()) return;
        if (kept.isEmpty()) {
            textStoreService.deleteByField(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(webhookId), FIELD);
        } else {
            write(webhookId, kept);
        }
    }

    /** 값이 저장된 헤더 이름. 복호화하지 않는다 — 화면의 "저장됨" 이 읽는다. */
    public Set<String> storedNames(Long webhookId) {
        return lowerNames(readRaw(webhookId));
    }

    public Map<Long, Set<String>> storedNames(List<Long> webhookIds) {
        if (webhookIds.isEmpty()) return Map.of();
        Map<String, String> raw = textStoreService.readBatch(TextStoreEntityType.MCP_SERVER_VERSION,
                webhookIds.stream().map(String::valueOf).toList(), FIELD);
        Map<Long, Set<String>> out = new HashMap<>();
        raw.forEach((id, json) -> out.put(Long.valueOf(id), lowerNames(parse(json))));
        return out;
    }

    /**
     * 보낼 때만 부른다. 키가 바뀌어 못 여는 값은 예외다 — 옛 키의 암호문을 헤더 값으로 내보내지 않는다.
     *
     * @return 헤더 이름(소문자) → 평문
     */
    public Map<String, String> open(Long webhookId) {
        Map<String, String> out = new HashMap<>();
        readRaw(webhookId).forEach((name, sealed) -> out.put(name.toLowerCase(Locale.ROOT),
                secretCipher.open(sealed)));
        return out;
    }

    private String openQuietly(String sealed) {
        try {
            return secretCipher.open(sealed);
        } catch (IllegalStateException e) {
            return null;
        }
    }

    private void write(Long webhookId, Map<String, String> sealedByHeader) {
        // 고치지 않은 헤더의 값도 같이 다시 쓴다 — 키가 없던 때의 평문이 그대로 다시 쓰이지 않게 여기서 봉인한다.
        Map<String, String> out = new LinkedHashMap<>();
        sealedByHeader.forEach((name, sealed) -> out.put(name, secretCipher.reseal(sealed)));
        try {
            textStoreService.write(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(webhookId), FIELD,
                    objectMapper.writeValueAsString(out));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> readRaw(Long webhookId) {
        return parse(textStoreService.read(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(webhookId), FIELD));
    }

    private Map<String, String> parse(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Webhook 비밀 값 칸을 읽지 못했습니다", e);
        }
    }

    private static Set<String> lowerNames(Map<String, String> raw) {
        return raw.keySet().stream().map(n -> n.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }
}
