package com.daquv.quvi.agent.tool.settings;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.sl.VersionSettingService;

/**
 * 설정 영역을 맡는 도구 한 쌍 — 사이드바 묶음 하나에 읽기 하나와 카드 하나. 영역은 꼭 한 쌍에만 서고, 다른 쌍으로 부르면 맡은 쌍을
 * 알려 주며 거절한다. 데이터 작업(Pipeline)은 묶음 안에 있어도 정의와 실행 기록이 커서 제 한 쌍이다. Context 묶음은 화면마다 제
 * 도구라, 그 화면의 영역은 이미 있는 그 화면의 도구가 {@code area} 인자로 받는다({@link #hosted}).
 */
public enum SettingBundle {

    RESOURCES(ToolName.READ_RESOURCES, ToolName.EDIT_RESOURCES, null, false),
    QU_FEED(ToolName.READ_QU_FEED, ToolName.EDIT_QU_FEED, null, false),
    PIPELINES(ToolName.READ_PIPELINES, ToolName.EDIT_PIPELINES, PipelinesSettingArea.NAME, false),
    // Agent 화면과 Context 화면 — 배선·태그·Tool Tuning·custom context.
    CONTEXT(ToolName.LIST_CONTEXTS, ToolName.EDIT_CONTEXT, null, true),
    // Version 화면과 Settings 화면의 Version 값.
    VERSIONS(ToolName.READ_VERSIONS, ToolName.EDIT_VERSIONS, null, true),
    EVAL(ToolName.READ_EVAL, ToolName.EDIT_EVAL, null, true),
    SEMANTIC_LAYER(ToolName.LIST_TABLES, ToolName.EDIT_TABLE, null, true),
    PROSPECTOR(ToolName.READ_PROSPECTOR, ToolName.EDIT_PROSPECTOR, null, false),
    STARTER_QUESTIONS(ToolName.READ_STARTER_QUESTIONS, ToolName.EDIT_STARTER_QUESTIONS, null, false);

    // 함정: 옛 두 도구는 영역 모두를 맡았다 — 대화에 남은 그 이름의 카드는 영역이 지금 선 쌍으로 보낸다. seed formerNames 는
    // 이름 하나를 새 이름 하나로만 옮겨서(ReadResources·EditResources) 여기서 갈라야 한다.
    public static final String FORMER_READ = "GetSettings";
    public static final String FORMER_EDIT = "EditSettings";

    private final ToolName read;
    private final ToolName edit;
    private final String onlyArea;
    private final boolean hosted;

    SettingBundle(ToolName read, ToolName edit, String onlyArea, boolean hosted) {
        this.read = read;
        this.edit = edit;
        this.onlyArea = onlyArea;
        this.hosted = hosted;
    }

    /**
     * 그 화면의 도구가 제 일 곁에 영역을 받는가 — 그 도구는 {@code area} 가 있는 호출만 영역으로 보내고, 없는 호출은 제 일이다.
     * 영역 목록은 {@code area} 없이 읽지 못한다.
     */
    public boolean hosted() {
        return hosted;
    }

    public ToolName read() {
        return read;
    }

    public ToolName edit() {
        return edit;
    }

    /** 영역이 하나뿐인 쌍의 그 영역 — 그 쌍은 area 를 받지 않는다. 여럿이면 null */
    public String onlyArea() {
        return onlyArea;
    }

    /**
     * 사람 없이 연 turn(Trigger)에서도 카드를 세우는가 — 그 카드는 그 대화에 남아 사람이 열어 누를 때까지 기다린다. Pipeline 초안은
     * 사람 없는 turn 이 쓰고 System Admin 이 나중에 누르는 일이라 그 쌍만 그렇다. 나머지 쌍은 카드를 세우지 않고 거절한다.
     */
    public boolean cardsWaitForAPerson() {
        return this == PIPELINES;
    }

    /** 그 도구가 {@link #cardsWaitForAPerson()} 인 쌍의 카드 도구인가 — 카드를 실을지 정하는 쪽은 쌍이 아니라 도구 이름만 안다. */
    public static boolean cardsWaitForAPerson(String tool) {
        return Arrays.stream(values()).anyMatch(b -> b.cardsWaitForAPerson() && b.edit().matches(tool));
    }

    /**
     * Settings 화면의 값을 맡는 쌍인가 — Universe 와 배포의 값은 Resources 쌍이 area 없는 호출로, Version 의 값은 Version 도구가
     * {@code area settings} 로 맡는다.
     */
    public boolean holdsSettingsScreen() {
        return this == RESOURCES || this == VERSIONS;
    }

    /**
     * 대화에 남은 옛 카드의 도구를 지금 그 영역을 맡은 쌍의 카드로 — 옛 이름이 아니면 그대로 돌려준다.
     *
     * @param area  카드 인자의 area. 비었거나 Settings 화면의 값이면 EditResources
     * @param areas 배포의 영역 모두 — 꺼진 영역도 든다(꺼진 기능의 카드는 받는 쪽이 거절한다)
     */
    public static String currentCardTool(String tool, Object area, List<SettingArea> areas) {
        boolean former = FORMER_EDIT.equalsIgnoreCase(tool);
        // 영역을 옮긴 쌍의 카드도 같다 — 옮기기 전에 세운 EditResources 카드가 지금 Context 도구의 영역을 들고 있을 수 있다.
        if (!former && Arrays.stream(values()).noneMatch(b -> b.edit.matches(tool))) {
            return tool;
        }
        if (!(area instanceof String name) || name.isBlank()) {
            return former ? RESOURCES.edit.wire() : tool;
        }
        // currentCardArguments 가 Version 값을 실은 옛 카드에 area settings 를 달았다 — 그 카드는 Version 도구의 것이다.
        if (SettingAreas.SETTINGS.equals(name)) {
            return former || RESOURCES.edit.matches(tool) ? VERSIONS.edit.wire() : tool;
        }
        return areas.stream().filter(a -> a.name().equals(name) || a.formerNames().contains(name))
                .map(a -> a.bundle().edit.wire()).findFirst().orElse(former ? RESOURCES.edit.wire() : tool);
    }

    /**
     * 대화에 남은 옛 카드의 인자를 지금 길에 맞춘다 — Settings 화면의 Version 값을 실은 옛 카드는 Version 도구의 {@code area settings}
     * 카드가 된다. 그 밖은 그대로 돌려준다.
     */
    public static Map<String, Object> currentCardArguments(String tool, Map<String, Object> arguments) {
        boolean former = FORMER_EDIT.equalsIgnoreCase(tool) || RESOURCES.edit.matches(tool);
        if (!former || arguments == null || arguments.get("area") instanceof String a && !a.isBlank()
                && !SettingAreas.SETTINGS.equals(a)) {
            return arguments;
        }
        Object settings = arguments.get("settings") != null ? arguments.get("settings") : arguments.get("values");
        boolean versionValues = settings instanceof Map<?, ?> keys
                && keys.keySet().stream().anyMatch(VersionSettingService.KEYS::contains);
        Map<String, Object> out = new LinkedHashMap<>(arguments);
        // area settings 는 Version 도구로 가는 표지라, Universe·배포 값만 실은 옛 카드에서는 뗀다.
        if (versionValues) {
            out.put("area", SettingAreas.SETTINGS);
        } else {
            out.remove("area");
        }
        return out;
    }

    /** 카드 도구(또는 읽기) 이름으로 그 쌍의 읽기 이름 — 카드가 agent 에게 어디서 id 를 읽는지 말할 때. 모르는 이름이면 ReadResources */
    public static String readOf(String toolName) {
        return ofTool(toolName).orElse(RESOURCES).read.wire();
    }

    public static Optional<SettingBundle> ofTool(String toolName) {
        return Arrays.stream(values()).filter(b -> b.read.matches(toolName) || b.edit.matches(toolName)).findFirst();
    }
}
