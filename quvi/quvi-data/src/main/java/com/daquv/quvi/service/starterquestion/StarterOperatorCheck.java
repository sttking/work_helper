package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Set;

/** 발화 뽑기를 켠 Operator 신원을 계속 쓸 수 있는가의 판정 — 저작 화면이 사유로 문구를 고른다. */
@Service
@RequiredArgsConstructor
public class StarterOperatorCheck {

    // operatorRefusal 의 사유 — 저작 화면이 이 값으로 문구를 고른다.
    public static final String OPERATOR_NONE = "NO_OPERATOR";
    public static final String OPERATOR_LEFT_UNIVERSE = "OPERATOR_LEFT_UNIVERSE";
    public static final String OPERATOR_LOST_ROLE = "OPERATOR_LOST_ROLE";
    public static final String OPERATOR_UNUSABLE = "OPERATOR_UNUSABLE";

    private final SettingService settingService;
    private final UserRoleService userRoleService;

    /**
     * Operator 로 확인 실행을 돌릴 수 없는 사유, 돌릴 수 있으면 null. 칸을 저장하는 관문과 같은 판정이다 — 저장할 수 없게 된 사람의
     * 신원으로 계속 돌면 안 된다. 다른 사람으로 대신하지 않는다(SX-I9).
     */
    public String operatorRefusal(String operatorUserId, Long universeId) {
        if (operatorUserId == null) return OPERATOR_NONE;
        if (!Objects.equals(settingService.universeIdOf(operatorUserId), universeId)) return OPERATOR_LEFT_UNIVERSE;
        Set<QuviRole> roles = userRoleService.rolesOfUserId(operatorUserId);
        // 칸을 켜고 후보를 검토하는 역할이 Semantic Layer 수정이다(SQ-I4) — 그 역할을 잃으면 그 사람 신원으로 더 돌지 않는다.
        if (roles.stream().noneMatch(QuviRole.SL_LADDER::contains)) return OPERATOR_LOST_ROLE;
        // 회수·만료돼도 배정과 역할은 남는다 — 위 둘만 보면 통과하고, 확인 실행마다 실패해 문장들이 탓을 진다.
        if (userRoleService.authenticationOf(operatorUserId).isEmpty()) return OPERATOR_UNUSABLE;
        return null;
    }
}
