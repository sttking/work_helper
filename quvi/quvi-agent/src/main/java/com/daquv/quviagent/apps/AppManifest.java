package com.daquv.quviagent.apps;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.daquv.quviagent.starterquestion.StarterQuestionLimits;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 앱의 이름표 — {@code manifest.json} 의 값. {@code needs} 는 보임 조건({@link AppNeeds})의 JSON 글자이고 없으면 null 이다 — 이 서버가
 * 모르는 꼴도 받아 두고 숨긴다.
 *
 * <p>{@code starters} 는 그 앱이 보이는 사람의 빈 대화에 보태는 시작 질문이고 null 이 아니다(없으면 빈 목록) — 한도는 {@link StarterQuestionLimits} 다.
 *
 * <p>{@code dataEndpoints} 는 앱이 {@code CallDataEndpoint}·{@code ReadDataEndpoint} 로 부를 수 있는 Data Endpoint 의 id 이고 null 이 아니다. 비었으면 선언하지
 * 않은 것이라 호스트가 id 를 가리지 않는다 — 비어 있는 선언과 선언하지 않은 것은 같다.
 *
 * <p>{@code voice} 는 스스로 고르지 않은 사람에게 이 앱에서 쓰는 보이스의 목소리와 말투이고 없으면 null 이다. 모르는 이름은 아이콘처럼 받아 두고 화면이 없는 것으로 본다.
 */
record AppManifest(String id, String name, String icon, String rail, String needs, List<String> starters,
                   Map<String, List<String>> tools, List<String> dataEndpoints, AppVoice voice) {

    static final Pattern ID = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_-]{0,63}");
    static final int NAME_MAX = 255;
    static final int SHORT_MAX = 64;
    static final int NEEDS_MAX = 1000;
    static final int TOOLS_MAX = 200;
    static final int DATA_ENDPOINTS_MAX = 200;
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");

    /** @throws AppRejectedException id 가 디렉터리 이름({@code expectedId})과 다르거나, 글자가 칸을 넘거나, JSON 이 아닐 때 */
    static AppManifest parse(ObjectMapper json, byte[] bytes, String expectedId) {
        JsonNode root;
        try {
            root = json.readTree(bytes);
        } catch (IOException e) {
            throw new AppRejectedException(Bundle.MANIFEST + " is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            throw new AppRejectedException(Bundle.MANIFEST + " is not a JSON object");
        }
        String id = text(root, "id");
        if (expectedId != null && !expectedId.equals(id)) {
            throw new AppRejectedException(Bundle.MANIFEST + ": id must equal the directory name");
        }
        return of(id, text(root, "name"), text(root, "icon"), text(root, "rail"), root.get("needs"),
                strings(root, "starters"), root.get("tools"), strings(root, "dataEndpoints")).withVoice(voice(root.get("voice")));
    }

    static AppManifest of(String id, String name, String icon, String rail, JsonNode needs, List<String> starters) {
        return of(id, name, icon, rail, needs, starters, null);
    }

    /** 앱이 Data Endpoint 의 id 로 부를 수 있는 글인가 — 서버가 내는 id 는 {@code endpoint-<12 hex>} 다. */
    static boolean isDataEndpointId(String id) {
        return id != null && TOOL_NAME.matcher(id).matches();
    }

    /**
     * @param starters null 이면 없는 것이다
     * @param tools    서버가 스스로 밝힌 이름({@code serverInfo.name}) → 앱이 부르는 그 서버의 도구 이름. null 이면 아무것도
     *                 부르지 않는다
     */
    static AppManifest of(String id, String name, String icon, String rail, JsonNode needs, List<String> starters,
                          JsonNode tools) {
        return of(id, name, icon, rail, needs, starters, tools, null);
    }

    /** @param dataEndpoints null 이면 선언하지 않은 것이다 */
    static AppManifest of(String id, String name, String icon, String rail, JsonNode needs, List<String> starters,
                          JsonNode tools, List<String> dataEndpoints) {
        if (id == null || !ID.matcher(id).matches() || id.equals(Bundle.KIT_DIR)) {
            throw new AppRejectedException("id must be 1-64 letters, digits, '_' or '-' (not '" + Bundle.KIT_DIR + "')");
        }
        if (name == null || name.isBlank() || name.length() > NAME_MAX) {
            throw new AppRejectedException("name is required and at most " + NAME_MAX + " characters");
        }
        if ((icon != null && icon.length() > SHORT_MAX) || (rail != null && rail.length() > SHORT_MAX)) {
            throw new AppRejectedException("icon and rail are at most " + SHORT_MAX + " characters");
        }
        String needsText = needs == null || needs.isNull() ? null : needs.toString();
        if (needsText != null && needsText.length() > NEEDS_MAX) {
            throw new AppRejectedException("needs is longer than " + NEEDS_MAX + " characters");
        }
        List<String> normalized;
        try {
            normalized = starters == null ? List.of() : List.copyOf(StarterQuestionLimits.normalize("starters", starters));
        } catch (StarterQuestionLimits.Violation e) {
            throw new AppRejectedException(e.getMessage());
        }
        return new AppManifest(id, name, icon, rail, needsText, normalized, tools(tools), dataEndpoints(dataEndpoints), null);
    }

    AppManifest withIcon(String icon) {
        return new AppManifest(id, name, icon, rail, needs, starters, tools, dataEndpoints, voice);
    }

    /** @param voice 아무것도 말하지 않으면 없는 것이다 */
    AppManifest withVoice(AppVoice voice) {
        return new AppManifest(id, name, icon, rail, needs, starters, tools, dataEndpoints,
                voice == null || (voice.name() == null && voice.tone() == null) ? null : voice);
    }

    static AppVoice voice(JsonNode voice) {
        if (voice == null || voice.isNull()) {
            return null;
        }
        String name = text(voice, "name");
        String tone = text(voice, "tone");
        if (!voice.isObject() || (name != null && name.length() > SHORT_MAX) || (tone != null && tone.length() > SHORT_MAX)) {
            throw new AppRejectedException("voice must be an object of a name and a tone, each at most " + SHORT_MAX + " characters");
        }
        return new AppVoice(name, tone);
    }

    // 같은 id 가 두 번 서면 한 번이 어디서 왔는지 모르는 실수다 — tools 처럼 거절한다.
    private static List<String> dataEndpoints(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (!isDataEndpointId(id) || !seen.add(id)) {
                throw new AppRejectedException("dataEndpoints: '" + id + "' is not a Data Endpoint id, or is named twice");
            }
        }
        if (ids.size() > DATA_ENDPOINTS_MAX) {
            throw new AppRejectedException("dataEndpoints names more than " + DATA_ENDPOINTS_MAX + " Data Endpoints");
        }
        return List.copyOf(ids);
    }

    // 한 도구가 두 서버 밑에 있으면 앱의 호스트는 앱이 어느 쪽을 뜻했는지 모른다 — 이름은 한 번만 선다.
    private static Map<String, List<String>> tools(JsonNode tools) {
        if (tools == null || tools.isNull()) {
            return Map.of();
        }
        if (!tools.isObject()) {
            throw new AppRejectedException("tools must be an object of server name to a list of tool names");
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        Iterator<Map.Entry<String, JsonNode>> servers = tools.fields();
        while (servers.hasNext()) {
            Map.Entry<String, JsonNode> server = servers.next();
            List<String> names = strings(tools, server.getKey());
            if (!TOOL_NAME.matcher(server.getKey()).matches() || names == null) {
                throw new AppRejectedException("tools: '" + server.getKey() + "' must name a server and list its tools");
            }
            for (String name : names) {
                if (!TOOL_NAME.matcher(name).matches() || !seen.add(name)) {
                    throw new AppRejectedException("tools: '" + name + "' is not a tool name, or is named twice");
                }
            }
            out.put(server.getKey(), List.copyOf(names));
        }
        if (seen.size() > TOOLS_MAX) {
            throw new AppRejectedException("tools names more than " + TOOLS_MAX + " tools");
        }
        return Collections.unmodifiableMap(out);
    }

    /** 서버가 API 본문에서 만드는 manifest.json — 키 순서가 고정이라 같은 입력은 같은 바이트(같은 해시)다. */
    byte[] toBytes(ObjectMapper json) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("name", name);
        if (icon != null) {
            out.put("icon", icon);
        }
        if (rail != null) {
            out.put("rail", rail);
        }
        if (needs != null) {
            try {
                out.put("needs", json.readTree(needs));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        if (!starters.isEmpty()) {
            out.put("starters", starters);
        }
        if (!tools.isEmpty()) {
            out.put("tools", tools);
        }
        if (!dataEndpoints.isEmpty()) {
            out.put("dataEndpoints", dataEndpoints);
        }
        if (voice != null) {
            out.put("voice", voiceFields());
        }
        try {
            return json.writeValueAsBytes(out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 말한 것만 — {@link #voice} 가 null 이 아닐 때 부른다. */
    Map<String, String> voiceFields() {
        Map<String, String> out = new LinkedHashMap<>();
        if (voice.name() != null) {
            out.put("name", voice.name());
        }
        if (voice.tone() != null) {
            out.put("tone", voice.tone());
        }
        return out;
    }

    /** 글 목록이다 — 없으면 null. 글이 아닌 항목은 Jackson 의 강제 변환에 맡기지 않고 거절한다. */
    static List<String> strings(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isArray()) {
            throw new AppRejectedException(field + " must be a list of strings");
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                throw new AppRejectedException(field + " must be a list of strings");
            }
            out.add(item.asText());
        }
        return out;
    }

    private static String text(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new AppRejectedException(Bundle.MANIFEST + ": " + field + " must be a string");
        }
        return value.asText();
    }
}
