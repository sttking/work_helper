package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.agent.tool.dto.ReadSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.agent.tool.settings.SettingTests;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.setting.SettingDefaults;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 설정 도구 한 쌍의 읽기 — 그 쌍({@link SettingBundle})이 맡은 화면을 그 사람에게 보이는 만큼 읽는다. ReadResources 는 Settings
 * 화면의 값도 읽는다: 화면과 같은 service 를 부르고 같은 칸을 가린다 — LLM 주소·키 파일 경로, LLM 호출 정책과 개인 조정 모델은
 * Universe Admin·System Admin 에게만 싣는다.
 */
public class ReadSettingAreasHandler extends AbstractToolHandler<ToolState, ReadSettingAreasArgs> {

    // 사람마다 붙는 값이고 설정이 아니다 — 대화의 사용자와 Universe 는 이미 안다.
    private static final Set<String> NOT_SETTINGS = Set.of("userId", "universeId");

    // 제 영역이 읽는 값 — 여기에도 실으면 한 값이 두 모양으로 선다.
    private static final Set<String> AREA_VALUES = Set.of(EditSettingAreasHandler.CHAT_SURFACE_FLOORS,
            SettingService.LOGIN_IDLE_MINUTES, SettingService.LOGIN_CONCURRENT_LIMIT);

    private final SettingService settingService;

    private final SettingBundle bundle;
    private final SettingAreaRead areaRead;
    private final SettingTests screenTests;

    public ReadSettingAreasHandler(SettingService settingService) {
        this(settingService, SettingAreas.none());
    }

    public ReadSettingAreasHandler(SettingService settingService, SettingAreas areas) {
        this(settingService, areas, List.of());
    }

    public ReadSettingAreasHandler(SettingService settingService, SettingAreas areas,
                              List<SettingAreaPart> parts) {
        this(settingService, areas, parts, null);
    }

    /** @param screenTests Settings 화면의 시험 버튼 — 응답의 {@code tests} 로 EditResources op test 에 알린다. 없으면 null */
    public ReadSettingAreasHandler(SettingService settingService, SettingAreas areas,
                              List<SettingAreaPart> parts, SettingTests screenTests) {
        this(SettingBundle.RESOURCES, settingService, areas, parts, screenTests);
    }

    public ReadSettingAreasHandler(SettingBundle bundle, SettingService settingService,
                                   SettingAreas areas) {
        this(bundle, settingService, areas, List.of(), null);
    }

    public ReadSettingAreasHandler(SettingBundle bundle, SettingService settingService,
                                   SettingAreas areas, List<SettingAreaPart> parts) {
        this(bundle, settingService, areas, parts, null);
    }

    /** @param areas 배포의 영역 모두 — 이 쌍이 맡지 않는 것은 걸러 낸다 */
    public ReadSettingAreasHandler(SettingBundle bundle, SettingService settingService, SettingAreas areas,
                              List<SettingAreaPart> parts, SettingTests screenTests) {
        super(ReadSettingAreasArgs.class);
        this.bundle = bundle;
        this.settingService = settingService;
        this.areaRead = new SettingAreaRead(areas.in(bundle), new SettingAreaParts(parts));
        this.screenTests = bundle.holdsSettingsScreen() ? screenTests : null;
    }

    @Override
    public boolean canHandle(String toolName) {
        return bundle.read().matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadSettingAreasArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        String area = args == null ? null : args.area();
        if (bundle.onlyArea() != null && (area == null || area.isBlank())) {
            area = bundle.onlyArea();
        }
        boolean onArea = area != null && !area.isBlank() && !SettingAreas.SETTINGS.equals(area);
        if (args != null && args.view() != null && !args.view().isBlank()) {
            if (!onArea) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "view is a record of one area's screen: give "
                        + "area too, a name from areas of a call without area.");
            }
            if (args.id() != null && !args.id().isBlank()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "id reads one row of an area in full; a view "
                        + "takes none — pass view or id, not both.");
            }
            return areaRead.view(state, universeId, area, args.view().strip(), args.filters(), args.offset());
        }
        if (args != null && args.filters() != null && !args.filters().isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "filters go with a view; without view an area "
                    + "reads whole.");
        }
        if (onArea) {
            return areaRead.read(area, args == null ? null : args.offset(),
                    args == null ? null : args.id(), new SettingScope(state.getUserId(), universeId,
                    state.getVersionId()));
        }
        if (args != null && args.id() != null && !args.id().isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "id is a row of an area, read with that area; "
                    + "the Settings screen's values have no rows.");
        }
        // Settings 화면의 값은 ReadResources 가 맡는다 — 다른 쌍은 맡은 영역 목록만 준다.
        if (!bundle.holdsSettingsScreen()) {
            return ToolResponse.success(Map.of("areas", areaRead.list()));
        }
        // Access Admin 만 가진 사람에게는 Settings 화면이 열리지 않는다 — 그 사람이 읽는 영역 목록만 준다.
        if (!ToolAccess.readsCuration(AuthContext.getCurrentRoles())) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("hidden", List.of("version", "outsideVersion", "productDefaults"));
            data.put("areas", areaRead.list());
            return ToolResponse.success(data);
        }
        boolean universeAdmin = AuthContext.hasUniverseAdminAccess();
        Setting setting = settingService.loadSettingForEditor(state.getUserId(), state.getVersionId());
        JsonNode values = JsonMappers.DATE_AS_STRING.valueToTree(setting);
        ObjectNode version = JsonMappers.DATE_AS_STRING.createObjectNode();
        VersionSettingService.KEYS.forEach(key -> version.set(key, values.path(key).isMissingNode()
                ? NullNode.getInstance() : values.get(key)));
        ObjectNode outside = JsonMappers.DATE_AS_STRING.createObjectNode();
        values.fields().forEachRemaining(e -> {
            if (!VersionSettingService.KEYS.contains(e.getKey()) && !NOT_SETTINGS.contains(e.getKey())
                    && !AREA_VALUES.contains(e.getKey())) {
                outside.set(e.getKey(), e.getValue());
            }
        });
        SettingDefaults defaults = SettingService.productDefaults();
        // Settings 화면의 값은 둘로 갈린다 — Version 의 값은 Version 도구(area settings)가, 그 밖은 Resources 쌍이 읽는다.
        boolean versionSide = bundle == SettingBundle.VERSIONS;
        Map<String, Object> data = new LinkedHashMap<>();
        if (versionSide) {
            data.put("versionId", state.getVersionId());
            data.put("version", version);
        } else {
            data.put("outsideVersion", outside);
        }
        data.put("productDefaults", onSide(defaults.values(), versionSide));
        data.put("noLimitWhenBlank", defaults.noLimitWhenBlank().stream()
                .filter(k -> VersionSettingService.KEYS.contains(k) == versionSide).toList());
        if (versionSide) {
            return ToolResponse.success(data);
        }
        if (universeAdmin && screenTests != null && !screenTests.tests().isEmpty()) {
            data.put("tests", screenTests.tests());
        }
        data.put("areas", areaRead.list());
        return ToolResponse.success(data);
    }

    private static Map<String, Object> onSide(Map<String, ?> values, boolean versionSide) {
        Map<String, Object> out = new LinkedHashMap<>();
        values.forEach((k, v) -> {
            if (VersionSettingService.KEYS.contains(k) == versionSide) {
                out.put(k, v);
            }
        });
        return out;
    }
}
