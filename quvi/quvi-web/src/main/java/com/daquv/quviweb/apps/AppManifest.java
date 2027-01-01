package com.daquv.quviweb.apps;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code manifest.json} of an app. {@code needs} is who it is listed to ({@link AppNeeds}). {@code tools} names, per
 * server — the name an attached server gives itself ({@code serverInfo.name}) or a registered server's registered name —
 * the MCP tools the app calls; its host refuses any other. {@code dataEndpoints}, when not empty, lists the Data Endpoint ids
 * the app may call with {@code CallDataEndpoint} or {@code ReadDataEndpoint}; its host refuses any other id. Empty is not declared: the host does not
 * judge the id. {@code voice} is how the voice speaks in it to a person who chose nothing themselves; null when it does not say.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AppManifest(String id, String name, String icon, String rail, JsonNode needs,
                          Map<String, List<String>> tools, List<String> dataEndpoints, AppVoice voice) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");
    private static final int TOOLS_MAX = 200;
    private static final int DATA_ENDPOINTS_MAX = 200;

    /** @throws IllegalArgumentException when {@code needs}, {@code tools} or {@code dataEndpoints} is not of its shape */
    public AppManifest {
        tools = declaredTools(tools);
        dataEndpoints = declaredDataEndpoints(dataEndpoints);
        AppNeeds.of(needs);
    }

    public AppManifest(String id, String name, String icon, String rail, JsonNode needs, Map<String, List<String>> tools) {
        this(id, name, icon, rail, needs, tools, null, null);
    }

    /**
     * The declaration, checked and unmodifiable; null is none.
     *
     * @throws IllegalArgumentException when it names something that is not a Data Endpoint id, an id twice, or more than 200
     */
    public static List<String> declaredDataEndpoints(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (id == null || !NAME.matcher(id).matches() || !seen.add(id)) {
                throw new IllegalArgumentException("dataEndpoints: '" + id + "' is not a Data Endpoint id, or is named twice");
            }
        }
        if (ids.size() > DATA_ENDPOINTS_MAX) {
            throw new IllegalArgumentException("dataEndpoints names more than " + DATA_ENDPOINTS_MAX + " Data Endpoints");
        }
        return List.copyOf(ids);
    }

    /**
     * The declaration, checked and unmodifiable. A tool named under two servers would leave the host guessing which one
     * the app meant, so each name stands once.
     *
     * @throws IllegalArgumentException when it names something that is not a server or a tool, a tool twice, or more than
     *                                  200 tools
     */
    public static Map<String, List<String>> declaredTools(Map<String, List<String>> tools) {
        Map<String, List<String>> checked = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        (tools == null ? Map.<String, List<String>>of() : tools).forEach((server, names) -> {
            if (server == null || !NAME.matcher(server).matches() || names == null) {
                throw new IllegalArgumentException("tools: '" + server + "' must name a server and list its tools");
            }
            for (String tool : names) {
                if (tool == null || !NAME.matcher(tool).matches() || !seen.add(tool)) {
                    throw new IllegalArgumentException("tools: '" + tool + "' is not a tool name, or is named twice");
                }
            }
            checked.put(server, List.copyOf(names));
        });
        if (seen.size() > TOOLS_MAX) {
            throw new IllegalArgumentException("tools names more than " + TOOLS_MAX + " tools");
        }
        return Collections.unmodifiableMap(checked);
    }

    public AppNeeds visibility() {
        return AppNeeds.of(needs);
    }
}
