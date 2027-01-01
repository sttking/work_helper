package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.EffortPresets;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 읽기 전용이다 — 고치는 자리는 운영 설정 화면의 Chat UI 탭 하나뿐이다.
 * 대상은 언제나 요청자 자신이라 사용자를 인자로 받지 않는다.
 */
@RestController
@RequestMapping("/chat/ui-policy")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatUiPolicyController {

    private final ChatUiPolicyService chatUiPolicyService;
    private final SettingService settingService;
    private final NodeConfigResolver nodeConfigResolver;

    static final String EFFORT_PRESET_KEY = "effortPreset";
    static final String EFFORT_PRESETS_DEFINED_KEY = "effortPresetsDefined";

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> get() {
        String userId = AuthContext.getCurrentUserId();
        Map<String, Object> policy = new LinkedHashMap<>(
                chatUiPolicyService.policyFor(userId, AuthContext.getCurrentRoles()));
        // version 이 Effort Preset 을 켰는가 — 꺼져 있으면 칩에 생각 수준 묶음이 서지 않는다(자리 하한선과 따로다).
        Setting setting = settingService.loadSetting(userId);
        boolean effortPresets = Boolean.TRUE.equals(setting.getEffortPresetEnabled());
        policy.put(EFFORT_PRESET_KEY, effortPresets);
        // 칩이 고르는 단계 곁에, 그 단계를 정한 node 가 없으면 고른 단계가 아무 node 도 바꾸지 않는다고 알린다.
        if (effortPresets && setting.getUniverseId() != null) {
            policy.put(EFFORT_PRESETS_DEFINED_KEY,
                    EffortPresets.definedBy(nodeConfigResolver.resolveForView(setting.getUniverseId(), null)));
        }
        // 모델을 고르지 않은 사람이 답받는 Universe 의 모델이 생각 수준을 읽는가 — 고른 모델의 것은 모델 목록의 줄에 실린다.
        return ResponseEntity.ok(SuccessResponse.success(policy));
    }

    /** 계약: 키는 "자리.화면 언어"이고 운영자가 정한 칸만 실린다 — 빠진 칸은 화면이 제품 문구를 그대로 둔다. */
    @GetMapping("/texts")
    public ResponseEntity<SuccessResponse<Map<String, String>>> texts() {
        return ResponseEntity.ok(SuccessResponse.success(settingService.chatScreenTexts(AuthContext.getCurrentUserId())));
    }
}
