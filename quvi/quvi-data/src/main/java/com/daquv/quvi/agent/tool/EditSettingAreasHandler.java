package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.SecretValues;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingTests;
import com.daquv.quvi.agent.tool.settings.WebLoginSettingArea;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.dto.setting.SettingDefaults;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 설정 도구 한 쌍의 카드 — 그 쌍({@link SettingBundle})이 맡은 화면의 값과 버튼을 바꾸는 확인 카드. EditResources 는 Settings
 * 화면이 저장하는 값도 바꾼다. Version 의 설정은 이 대화의 Branch 에, Universe 와 배포의 값은 누르는
 * 즉시 그 자리에 쓴다. 첫 호출은 거절될 것을 미리 거절하고 카드만 세우며, 카드를 누른 사람의 호출이 설정 화면의 저장과 같은
 * service 로 쓴다. op test 만 카드 없이 곧바로 돈다 — 화면의 시험 버튼은 저장하는 것이 없다({@link SettingEvalRun}).
 *
 * <p>함정: semantic schema 밖의 문장을 거부하는 스위치는 {@link #KEYS} 에 넣지 않는다 — 허용으로 바꾸는 카드는 숨긴 열의 값이
 * 가려지지 않고 나갈 수 있다는 경고를 실어야 해서, 그 경고를 싣는 영역(rejectOutsideSemanticSchema) 하나로만 바꾼다. 고객 화면
 * 자리의 하한선(chatSurfaceFloors)도 넣지 않는다 — 자리 하나씩 바꾸는 제 영역이 있다.
 */
public class EditSettingAreasHandler extends AbstractToolHandler<ToolState, EditSettingAreasArgs> {

    // Universe 가 갖는 값 — Branch 를 타지 않고, 저장하면 그 Universe 에 선 사람 모두에게 곧바로 선다.
    static final Set<String> UNIVERSE_KEYS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(
            "evalRetentionDays", "evalRetentionMaxRuns",
            "webSearchBackend", "webSearchModel", "webSearchMcpTool",
            "chatEmptyHeadingKo", "chatEmptyHeadingEn", "chatInputPlaceholderKo", "chatInputPlaceholderEn",
            "chatFootnoteKo", "chatFootnoteEn")));

    // 위의 UNIVERSE_KEYS 보다 먼저 두면 초기화 순서 탓에 null 을 담는다.
    /** 이 카드가 바꾸는 칸. seed 의 parameters 가 같은 이름을 광고한다. */
    public static final Set<String> KEYS = keys();

    static final String CHAT_SURFACE_FLOORS = "chatSurfaceFloors";

    private final SettingBundle bundle;
    private final SettingService settingService;
    private final SettingAreaEdit areaEdit;
    private final SettingEvalRun evalRun;

    public EditSettingAreasHandler(SettingService settingService) {
        this(settingService, SettingAreas.none());
    }

    public EditSettingAreasHandler(SettingService settingService, SettingAreas areas) {
        this(settingService, areas, List.of());
    }

    public EditSettingAreasHandler(SettingService settingService, SettingAreas areas, List<SettingAreaPart> parts) {
        this(settingService, areas, parts, null);
    }

    /** @param screenTests Settings 화면의 시험 버튼(op test, area settings). 없으면 null */
    public EditSettingAreasHandler(SettingService settingService, SettingAreas areas, List<SettingAreaPart> parts,
                               SettingTests screenTests) {
        this(SettingBundle.RESOURCES, settingService, areas, parts, screenTests);
    }

    public EditSettingAreasHandler(SettingBundle bundle, SettingService settingService, SettingAreas areas) {
        this(bundle, settingService, areas, List.of(), null);
    }

    public EditSettingAreasHandler(SettingBundle bundle, SettingService settingService, SettingAreas areas,
                                   List<SettingAreaPart> parts) {
        this(bundle, settingService, areas, parts, null);
    }

    /** @param areas 배포의 영역 모두 — 이 쌍이 맡지 않는 것은 걸러 낸다 */
    public EditSettingAreasHandler(SettingBundle bundle, SettingService settingService, SettingAreas areas,
                                   List<SettingAreaPart> parts, SettingTests screenTests) {
        super(EditSettingAreasArgs.class);
        this.bundle = bundle;
        this.settingService = settingService;
        SettingAreas mine = areas.in(bundle);
        this.areaEdit = new SettingAreaEdit(mine, new SettingAreaParts(parts));
        this.evalRun = new SettingEvalRun(mine, bundle.holdsSettingsScreen() ? screenTests : null);
    }

    private static Set<String> keys() {
        Set<String> keys = new LinkedHashSet<>(VersionSettingService.KEYS);
        keys.remove(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        keys.addAll(UNIVERSE_KEYS);
        keys.addAll(SettingService.DEPLOYMENT_KEYS);
        // web UI 로그인 값은 제 영역(WebLoginSettingArea)이 바꾼다 — 그 카드가 "다음 로그인부터" 를 말한다.
        keys.removeAll(SettingService.LOGIN_KEYS);
        return Collections.unmodifiableSet(keys);
    }

    @Override
    public boolean canHandle(String toolName) {
        return bundle.edit().matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditSettingAreasArgs args) {
        // 영역 하나만 맡는 쌍은 area 를 받지 않는다 — 아래 길은 모두 area 로 영역을 찾으니 여기서 채운다.
        if (bundle.onlyArea() != null && (args.area() == null || args.area().isBlank())) {
            args = args.inArea(bundle.onlyArea());
        }
        // 시험은 카드를 세우지 않아 누를 사람이 없는 turn 에서도 돈다 — 화면 검사보다 앞에 둔다.
        if (args.op() != null && SettingEdit.TEST.equals(args.op().strip())) {
            Long universeId = UniverseScope.universeIdOf(state, settingService);
            return universeId == null ? UniverseScope.notConfigured(state) : evalRun.run(state, args, universeId);
        }
        if (args.test() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "test goes with op test only. Nothing was "
                    + "changed.");
        }
        // Pipeline 의 카드는 사람 없는 turn 에서도 서서 그 대화에 남는다 — 누르는 것은 나중에 대화를 연 System Admin 이다.
        if (!state.hasScreenForCards() && !bundle.cardsWaitForAPerson()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Settings are changed by a person pressing a "
                    + "card in the console conversation screen, so it cannot be done here. A person does it on the "
                    + "Settings screen.");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        if (args.area() != null && !SettingAreas.SETTINGS.equals(args.area())) {
            return areaEdit.handle(state, toolName, args, universeId);
        }
        if (!bundle.holdsSettingsScreen()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "area is required — a name from areas of "
                    + bundle.read().wire() + " without area. The Settings screen's values are "
                    + SettingBundle.RESOURCES.edit().wire() + "'s. Nothing was changed.");
        }
        // Settings 화면의 값은 settings 로도 values 로도 받는다 — area 를 적은 호출은 다른 영역처럼 values 를 쓴다.
        Map<String, Object> settings = args.settings() != null ? args.settings() : args.values();
        if (settings == null || settings.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    bundle == SettingBundle.VERSIONS ? "settings is required — keys of ReadVersions area settings"
                            : "settings is required — keys of ReadResources outsideVersion");
        }
        if (args.op() != null && !SettingEdit.SET.equals(args.op())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "The Settings screen's values take op set, not `"
                    + args.op() + "`");
        }
        // Version 도구의 카드는 area settings 를 실어야 누를 때 다시 이 길로 온다 — 없으면 Version 도구 본래의 일로 간다.
        args = new EditSettingAreasArgs(settings, args.confirm());
        if (bundle == SettingBundle.VERSIONS) {
            args = args.inArea(SettingAreas.SETTINGS);
        }
        if (args.settings().containsKey(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA
                    + " is not in settings: change it with area " + VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA
                    + ", op set, values {\"reject\": true or false} — its card carries the warning the person reads "
                    + "before allowing. Nothing was changed.");
        }
        // Settings 화면의 값은 둘로 갈린다 — Version 의 값은 Version 도구가, Universe 와 배포의 값은 Resources 쌍이 바꾼다.
        Set<String> mine = keysOf(bundle);
        List<String> elsewhere = args.settings().keySet().stream()
                .filter(k -> KEYS.contains(k) && !mine.contains(k)).toList();
        if (!elsewhere.isEmpty()) {
            SettingBundle owner = bundle == SettingBundle.VERSIONS ? SettingBundle.RESOURCES : SettingBundle.VERSIONS;
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, elsewhere + " are changed with "
                    + owner.edit().wire() + (owner == SettingBundle.VERSIONS ? " area settings" : " settings")
                    + "; one card holds one side. Nothing was changed.");
        }
        List<String> unknown = args.settings().keySet().stream().filter(k -> !KEYS.contains(k)).toList();
        if (!unknown.isEmpty()) {
            String floors = unknown.contains(CHAT_SURFACE_FLOORS) ? " " + CHAT_SURFACE_FLOORS + " (who sees each place "
                    + "of the chat screen) is its own area: area " + CHAT_SURFACE_FLOORS + ", op update, a place's key "
                    + "as id." : "";
            String login = unknown.stream().anyMatch(SettingService.LOGIN_KEYS::contains) ? " "
                    + SettingService.LOGIN_KEYS + " (web UI login) are their own area: area " + WebLoginSettingArea.NAME
                    + ", op set." : "";
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Not a setting this card changes: " + unknown
                    + "." + floors + login + " Settings: " + mine);
        }
        for (Map.Entry<String, Object> e : args.settings().entrySet()) {
            String path = SecretValues.firstSecretLooking(e.getKey(), e.getValue());
            if (path != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        SettingAreaEdit.secretShapeRefusal(path, "The Settings screen's values hold no secret field."));
            }
        }
        ObjectNode patch = JsonMappers.DEFAULT.valueToTree(args.settings());
        VersionSettingService.requireWellTyped(patch);
        boolean versionPart = touches(patch, VersionSettingService.KEYS);
        boolean universePart = touches(patch, UNIVERSE_KEYS);
        boolean deploymentPart = touches(patch, SettingService.DEPLOYMENT_KEYS);
        // 첫 호출(대화의 사람)과 누름(누른 사람) 모두 설정 화면의 저장과 같은 역할로 잰다 — 누를 수 없는 사람에게 카드를 세우지
        // 않는다. Version 의 값은 저장이 Semantic Layer 단계도 재므로 여기서 함께 잰다.
        if (!AuthContext.hasUniverseAdminAccess()) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Changing settings takes the Universe Admin role, as "
                    + "on the Settings screen — nothing was changed.");
        }
        if (deploymentPart && !AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, SettingService.DEPLOYMENT_KEYS + " apply to the whole "
                    + "deployment and take the System Admin role, as on the Settings screen — nothing was changed.");
        }
        if (versionPart && !QuviRole.expand(AuthContext.getCurrentRoles()).contains(QuviRole.SL_EDITOR)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Changing the Version's settings also takes a Semantic "
                    + "Layer level (SL_EDITOR or above), as on the Settings screen — nothing was changed.");
        }
        // Branch 가 필요한 것은 Version 의 설정뿐이다 — Universe 와 배포의 값은 Version 밖이라 main 위에서도 카드가 선다.
        if (versionPart) {
            String required = state.branchRequired();
            if (required != null) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
            }
            state.beforeBranchWrite();
        }
        Setting current = settingService.loadSettingForEditor(state.getUserId(), state.getVersionId());
        JsonNode now = JsonMappers.DEFAULT.valueToTree(current);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        patch.fields().forEachRemaining(e -> {
            JsonNode before = now.path(e.getKey());
            if (!sameValue(before, e.getValue())) {
                changes.add(ConfirmRequiredData.Change.of(e.getKey(), shown(e.getKey(), before),
                        shown(e.getKey(), e.getValue())));
            }
        });
        if (changes.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "These settings already have these values — nothing to change.");
        }
        if (!state.confirms(args.confirm())) {
            return ToolResponse.success(ConfirmRequiredData.forSettings(changes,
                    speech(versionPart, universePart, deploymentPart), state, toolName, args));
        }
        Setting saved = settingService.updateSettingFields(state.getUserId(), patch, state.getVersionId());
        JsonNode after = JsonMappers.DEFAULT.valueToTree(saved);
        Map<String, Object> values = new LinkedHashMap<>();
        changes.forEach(c -> values.put(c.target(), after.path(c.target()).isMissingNode() ? null
                : JsonMappers.DEFAULT.convertValue(after.get(c.target()), Object.class)));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", versionPart ? "Settings saved; the Version's ones on this Branch." : "Settings saved.");
        data.put("settings", values);
        return ToolResponse.success(data);
    }

    /** 그 쌍이 바꾸는 Settings 화면의 값 — Version 의 값과 그 밖이 겹치지 않는다. */
    static Set<String> keysOf(SettingBundle bundle) {
        Set<String> out = new LinkedHashSet<>(KEYS);
        if (bundle == SettingBundle.VERSIONS) {
            out.retainAll(VersionSettingService.KEYS);
        } else {
            out.removeAll(VersionSettingService.KEYS);
        }
        return Collections.unmodifiableSet(out);
    }

    private static boolean touches(ObjectNode patch, Set<String> keys) {
        return keys.stream().anyMatch(patch::has);
    }

    private static CardSpeech speech(boolean versionPart, boolean universePart, boolean deploymentPart) {
        String lead = versionPart ? "lead.settings.version"
                : deploymentPart ? "lead.settings.deployment" : "lead.settings.universe";
        return CardSpeech.of(Said.of(lead), Said.all(
                        versionPart ? Said.of("effect.versionSettingOnBranch") : null,
                        universePart ? Said.of("effect.settings.universe") : null,
                        deploymentPart ? Said.of("effect.settings.deployment") : null))
                .forAgent("A null value clears the setting to the product default (productDefaults of the same read).");
    }

    // 숫자는 형을 가리지 않는다 — 저장된 2 와 모델이 쓴 2.0 은 같은 값이다.
    private static boolean sameValue(JsonNode a, JsonNode b) {
        if (empty(a) || empty(b)) {
            return empty(a) == empty(b);
        }
        if (a.isNumber() && b.isNumber()) {
            return a.decimalValue().compareTo(b.decimalValue()) == 0;
        }
        return Objects.equals(a, b);
    }

    private static boolean empty(JsonNode v) {
        return v == null || v.isMissingNode() || v.isNull();
    }

    // 빈 칸은 "없음" 이 아니라 제품 기본값이 서는 칸이다 — 카드는 그 값을 함께 보인다.
    private static CardValue shown(String key, JsonNode v) {
        if (empty(v)) {
            SettingDefaults defaults = SettingService.productDefaults();
            Object fallback = defaults.values().get(key);
            Said value = fallback != null ? CardValue.of(fallback).said()
                    : defaults.noLimitWhenBlank().contains(key) ? Said.of("value.noLimit") : null;
            return value == null ? CardValue.word("value.productDefault")
                    : CardValue.word("value.productDefaultOf", "value", value);
        }
        return v.isBoolean() ? CardValue.on(v.booleanValue())
                : CardValue.code(key, v.isTextual() ? v.asText() : v.toString());
    }
}
