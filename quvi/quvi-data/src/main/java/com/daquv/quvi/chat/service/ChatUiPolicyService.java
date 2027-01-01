package com.daquv.quvi.chat.service;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.ChatSurfaceFloor;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 이 사람의 고객 화면에 어느 자리가 있는가. 하한선은 그 사람이 선 범위가 정하고
 * ({@code quvi_universe_config.chat_surface_floors}), 판정은 그 사람의 역할이 한다.
 *
 * <p>돌려주는 것은 <b>해소된 참/거짓</b>이다 — 하한선도, 제품 기본값도 브라우저로 나가지 않는다.
 * 하한선 판정이 두 벌이 되면 단계가 늘거나 이름이 바뀔 때 둘이 갈리고, 갈린 쪽이 화면이면 안 보여야
 * 할 것이 보인다.
 *
 * <p>자리 목록도, 자리끼리의 의존도 {@link ChatSurface} 가 정본이라 이 클래스는 자리를 하나도
 * 모른다 — 자리를 더해도, 그 자리가 남의 자리에 얹혀 있어도 여기는 안 바뀐다.
 */
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatUiPolicyService {

    private final SettingService settingService;

    @Transactional(readOnly = true)
    public Map<String, Boolean> policyFor(String userId, Set<QuviRole> roles) {
        return resolve(settingService.loadSetting(userId).getChatSurfaceFloors(), roles);
    }

    /**
     * 하한선 한 벌과 역할로 자리마다 참/거짓을 푼다. 화면이 받는 정책과, 화면 밖에서 자리가 닫혔는지 묻는 실행 경로
     * (닫힌 모델 칩의 조정을 걷는 자리)가 같은 이것을 부른다 — 둘이 따로 풀면 화면에 없는 칩이 답을 바꾼다.
     */
    public static Map<String, Boolean> resolve(Map<String, String> floors, Set<QuviRole> roles) {
        Map<String, String> stored = floors == null ? Map.of() : floors;
        Map<String, Boolean> policy = new LinkedHashMap<>();
        for (ChatSurface surface : ChatSurface.values()) {
            policy.put(surface.key(), admits(stored, surface, roles));
        }
        foldDependencies(policy);
        return policy;
    }

    /**
     * 남의 자리에 얹힌 자리를 그 부모로 곱해 끈다. <b>여기서 곱해 두어야 소비자가 둘을 다시
     * 묻지 않는다</b> — 화면이 제 나름대로 곱하면 판정이 두 벌이 되고, 갈린 쪽이 화면이면
     * 빈 탭이 선다.
     *
     * <p>부모가 또 부모를 가질 수 있어 더 바뀌지 않을 때까지 돈다. 값은 참에서 거짓으로만 가므로
     * 사슬이 어떻게 얽혀 있어도(순환이어도) 끝난다.
     */
    private static void foldDependencies(Map<String, Boolean> policy) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (ChatSurface surface : ChatSurface.values()) {
                if (!policy.get(surface.key())) continue;
                // 모르는 부모 이름은 거짓으로 친다 — 이름이 틀렸는데 그 자리가 조용히 열리는 것이
                // 이 곱셈이 막으려던 일이다(ChatUiPolicyServiceTest 가 이름을 잠근다).
                boolean parentsOpen = surface.requires().stream()
                        .allMatch(parent -> Boolean.TRUE.equals(policy.get(parent)));
                if (!parentsOpen) {
                    policy.put(surface.key(), false);
                    changed = true;
                }
            }
        }
    }

    // 모르는 이름·빈 값은 그 자리의 제품 기본값으로 떨어진다 — 넓히는 쪽이 아니라 좁히는 쪽이다
    // (기본값 자체가 이 축이 생기기 전의 화면이므로 그보다 넓어지지 않는다).
    private static boolean admits(Map<String, String> stored, ChatSurface surface, Set<QuviRole> roles) {
        return ChatSurfaceFloor.of(stored.get(surface.key()), surface.defaultFloor()).admits(roles);
    }
}
