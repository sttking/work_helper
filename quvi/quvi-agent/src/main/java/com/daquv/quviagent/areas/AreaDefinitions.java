package com.daquv.quviagent.areas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** 영역 도구의 인자 정의를 짓는 곳 — 읽기와 쓰기, 새로 서는 쌍과 화면의 도구에 얹는 경우가 같은 모양을 쓴다. */
final class AreaDefinitions {

    private AreaDefinitions() {
    }

    /** 도구 설명 머리에 쓸, 이 묶음이 닿는 것을 사람이 묻는 말로. */
    static String what(SettingBundle bundle) {
        return switch (bundle) {
            case SETTINGS -> "how this deployment is set up (the models and their providers, web search, image "
                    + "attachment, the sign-in provider, the Claude and Codex accounts, sandbox profiles, the signing "
                    + "key, registered MCP Servers, Announcements, who may use each customer domain, its kept "
                    + "accounts and host keys, the servers' always-ask patterns, the internal boxes' "
                    + "stop switches) and the signed-in person's own preferences (language, theme, "
                    + "time display, default model)";
            case PEOPLE -> "who can use this service and what they may do (accounts and roles, Groups, Request Attributes, "
                    + "Signup Codes, Custom Roles, the IdP role mapping and kept values, the SCIM token)";
            case MARKET -> "what is shared in the market (the apps and Skills people put up, one's picks, revisions, "
                    + "proposals and who maintains an item)";
            case APPS -> "the apps one sees (one's own apps and their sharing, organization apps, one's pins, first screen "
                    + "and folders)";
            case CONTEXT -> "the Memory and Skills screen's other areas (a person's own items, Approval Requests, "
                    + "another person's items, importing a version export)";
        };
    }

    static String standsAsOf(SettingBundle bundle) {
        return "This call only. It can be changed on the screen or in another conversation at any time, so in a later turn "
                + "do not answer from here what stands or that something is already set: call " + bundle.readTool() + " or "
                + bundle.editTool() + " again.";
    }

    /** 비밀 칸이 있는 영역의 읽기에 붙는 말 — 사람이 치지 않고 원격 서버의 값을 넣는 법. */
    static String sealing(SettingArea area, String recipient) {
        return "A value that stands on a server attached to this conversation goes into a secret field without anybody seeing "
                + "or typing it. There (it needs `age`) run, as one command, with the command that prints only the value in "
                + "place of VALUE_COMMAND and the secret field's name in place of FIELD: "
                + "s=$({ echo '" + area.name() + "/FIELD'; VALUE_COMMAND; } | age -a -r " + recipient + ") && echo \"$s\" && "
                + "printf %s \"$s\" | tr -d '[:space:]' | sha256sum | cut -c1-20 — it prints the encrypted text and its id. "
                + "Within the hour pass {\"sealed\": \"<id>\"} for that field: the card names the server, the command and the "
                + "value's length, and the person only approves. Never print the value itself.";
    }

    static Map<String, Object> areaProperty(SettingBundle bundle, SettingAreas areas, String description) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "string");
        property.put("enum", names(bundle, areas));
        property.put("description", description);
        return property;
    }

    static List<String> names(SettingBundle bundle, SettingAreas areas) {
        return areas.in(bundle).stream().map(SettingArea::name).sorted().toList();
    }

    static List<String> ops(SettingBundle bundle, SettingAreas areas) {
        TreeSet<String> ops = new TreeSet<>();
        areas.in(bundle).forEach(a -> ops.addAll(a.ops()));
        return new ArrayList<>(ops);
    }

    /** 쓰기 도구가 받는 인자 — {@code area}·{@code op}·{@code id}·{@code values}. */
    static Map<String, Object> editProperties(SettingBundle bundle, SettingAreas areas) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("area", areaProperty(bundle, areas, "The area to change"));
        properties.put("op", Map.of("type", "string", "enum", ops(bundle, areas), "description",
                "Which write; each area takes only the ops its list in " + bundle.readTool() + " names"));
        properties.put("id", Map.of("type", "string", "description", "The `id` of the row to change, from "
                + bundle.readTool() + "; leave it out for an op that makes a new row or acts on the area as a whole"));
        properties.put("values", Map.of("type", "object", "description", "The fields to write, by the names the area's "
                + "list in " + bundle.readTool() + " gives; a field you leave out keeps its value"));
        return properties;
    }
}
