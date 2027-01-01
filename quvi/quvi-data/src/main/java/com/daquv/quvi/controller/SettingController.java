package com.daquv.quvi.controller;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.setting.SettingDefaults;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.ChatSurfaceFloor;
import com.daquv.quvi.entity.ChatSurfaceGroup;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.agent.EffortPresets;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/quvi-setting")
@RequiredArgsConstructor
public class SettingController {

    private final SettingService settingService;
    private final UniverseService universeService;
    private final UniverseScopeGuard scopeGuard;
    private final NodeConfigResolver nodeConfigResolver;

    /** @param versionId agent·채점 기본값을 읽을 version. 없으면 그 Universe 의 active main */
    @GetMapping
    public ResponseEntity<SuccessResponse<Setting>> getSetting(@RequestParam(required = false) Long versionId) {
        if (versionId != null) scopeGuard.requireVersion(versionId);
        String userId = AuthContext.getCurrentUserId();
        Setting setting = settingService.loadSettingForEditor(userId, versionId);
        // 스위치가 저장 전에 켜질 수 있어 꺼져 있어도 싣는다 — 화면은 고친 값으로 알린다.
        if (setting.getUniverseId() != null) {
            setting.setEffortPresetsDefined(EffortPresets.definedBy(
                    nodeConfigResolver.resolveForView(setting.getUniverseId(), versionId)));
        }
        return ResponseEntity.ok(SuccessResponse.success(setting));
    }

    @GetMapping("/defaults")
    public ResponseEntity<SuccessResponse<SettingDefaults>> defaults() {
        return ResponseEntity.ok(SuccessResponse.success(SettingService.productDefaults()));
    }

    /**
     * 계약: Universe 를 안 받은 사용자면 {@code universeId: null} 이다 — 실패가 아니다. 이름을 함께
     * 싣는 것은 web_quvi chat part 가 {@code quvi_universe} 를 직접 못 읽기 때문이다.
     *
     * <p>함정: 위의 {@code GET /quvi-setting} 으로 대신하면 안 된다 — 그쪽 {@code loadSetting} 은
     * 없으면 만드는 쓰기 경로라, 축만 묻는 조회가 Setting 행을 만든다.
     */
    @GetMapping("/universe")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getUniverse() {
        String userId = AuthContext.getCurrentUserId();
        Long universeId = settingService.universeIdOf(userId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("universeId", universeId);
        body.put("universeName", universeService.nameOf(universeId));
        return ResponseEntity.ok(SuccessResponse.success(body));
    }

    /**
     * 고객 화면 자리의 <b>정본 목록</b>. 운영 설정 화면은 줄을 손으로 적지 않고 이것을 받아 그린다
     * — 같은 목록을 화면에도 적어 두면 한쪽만 고쳤을 때 아무 배포도 끌 수 없는 자리가 생기고,
     * 운영자는 그 사실을 화면 어디서도 알 수 없다.
     *
     * <p>계약: {@code floors} 는 <b>좁은 것부터</b>다 — 화면은 그 순서를 그대로 하한선의 너비로
     * 읽어 얹힌 줄의 실효값을 고른다. 이름만 싣고 읽히는 말은 안 싣는다(화면 소관).
     *
     * <p>계약: {@code groups} 도 <b>화면에 설 차례</b>다. 섹션의 읽히는 이름은 안 싣는다(화면
     * 소관) — 없으면 그 섹션은 키를 이름으로 서고 그 안의 줄은 그대로 고를 수 있다.
     *
     * <p>계약: 자리마다 싣는 것은 키·섹션·기본 하한선·의존뿐이다. 라벨과 설명이 화면에 없으면 그
     * 줄은 키를 이름으로 서고, <b>그래도 고를 수는 있다</b> — 자리를 더하는 일이 enum 한 줄로
     * 끝나는 것이 이 표면의 값이다.
     */
    @GetMapping("/chat-surfaces")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getChatSurfaces() {
        AuthContext.requireUniverseAdminAccess();
        List<Map<String, Object>> surfaces = Arrays.stream(ChatSurface.values())
                .map(surface -> Map.<String, Object>of(
                        "key", surface.key(),
                        "group", surface.group().key(),
                        "defaultFloor", surface.defaultFloor().name(),
                        "requires", surface.requires()))
                .toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("floors", Arrays.stream(ChatSurfaceFloor.values()).map(Enum::name).toList());
        body.put("groups", Arrays.stream(ChatSurfaceGroup.values()).map(ChatSurfaceGroup::key).toList());
        body.put("surfaces", surfaces);
        return ResponseEntity.ok(SuccessResponse.success(body));
    }

    /**
     * 이 사용자의 <b>기본</b> DbSource 표시 정보. 자격증명은 싣지 않는다.
     *
     * <p>계약: 묶인 DB 소스가 없으면 <b>빈 맵</b>이다 — 실패가 아니라 "아직 안 골랐다"이고,
     * 화면은 그것을 설정 안내로 읽는다.
     *
     * <p>기본값이지 그 문장의 좌표가 아니다 — 실행되는 문장이 어느 소스로 가는지는 참조 semantic table 이
     * 정한다. 소스가 여럿이면 여기 값은 그중 첫 소스다.
     */
    @GetMapping("/db-connection")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getDbConnection() {
        String userId = AuthContext.getCurrentUserId();
        Long universeId = settingService.universeIdOf(userId);
        Map<String, Object> body = new LinkedHashMap<>();
        universeService.defaultDbConnectionForUniverse(universeId).ifPresent(connection -> {
            body.put("id", connection.getId());
            body.put("dbType", connection.getDbType() != null ? connection.getDbType().name() : null);
            body.put("databaseName", connection.getDatabaseName());
            body.put("host", connection.getHost());
            body.put("port", connection.getPort());
            body.put("schemaName", connection.getSchemaName());
        });
        return ResponseEntity.ok(SuccessResponse.success(body));
    }


    /**
     * 항목 patch — 실린 필드만 바꾼다. 어떤 필드를 어느 화면의 어느 탭에 그리는지는 호출자 소관이고
     * 계약이 아니다.
     *
     * <p>계약: 값의 유효성·기본값·범위 적용은 전부 이쪽이 판정한다. 호출자는 사람이 입력한 값을
     * 그대로 실어 보내고 돌아온 Setting 을 그린다.
     *
     * <p>계약: LLM·agent·채점 기본값은 {@code versionId} 의 branch 에 쓴다. 그 값을 바꾸는데 versionId 가 없거나
     * 살아 있는 branch(ACTIVE) 가 아니면 거절이다 — 나머지 항목도 함께 저장되지 않는다.
     */
    @PostMapping
    public ResponseEntity<SuccessResponse<Setting>> updateSetting(@RequestBody JsonNode patch,
                                                                  @RequestParam(required = false) Long versionId,
                                                                  HttpServletRequest request) {
        AuthContext.requireUniverseAdminAccess();
        // 배포 항목은 배포 전체에 걸려 Universe 하나의 운영으로 좁힐 수 없다 — 화면은 바뀐 칸만 보낸다.
        if (SettingService.DEPLOYMENT_KEYS.stream().anyMatch(patch::has)) {
            AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        }
        if (versionId != null) scopeGuard.requireVersion(versionId);
        String userId = AuthContext.getCurrentUserId();
        // 바꾸기 전에 읽는다 — 로그인 항목의 이전 값은 요청 본문에 없다.
        String loginNote = settingService.loginChangeNote(patch);
        Setting saved = settingService.updateSettingFields(userId, patch, versionId);
        if (loginNote != null) {
            request.setAttribute(AuditLogFilter.NOTE_ATTRIBUTE, loginNote);
        }
        return ResponseEntity.ok(SuccessResponse.success(saved));
    }
}
