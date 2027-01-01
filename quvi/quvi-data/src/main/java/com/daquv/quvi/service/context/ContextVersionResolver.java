package com.daquv.quvi.service.context;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * context(prompt·tool·response format·전역 규칙)를 읽고 쓸 versionId 를 정하는 <b>유일한 자리</b>.
 *
 * <p>이 넷이 version 축에 들어오면서 옛 의미의 "scope=null = 전역 main 행"이 사라졌다. 호출자가
 * 여전히 null 을 넘기는 자리들이 있는데, 그 null 의 뜻은 <b>"지금 이 행위자의 Universe 의 active main"</b>
 * 하나다. 그 해석을 여기 한 곳에 두는 이유는 두 가지다 — 규칙이 바뀔 때 고칠 곳이 하나여야 하고,
 * 해석이 호출자마다 흩어지면 그게 곧 spec 이 금지하는 silent fallback 이 된다.
 *
 * <p><b>계약</b>: {@link #resolve}·{@link #mainOf} 는 null 을 반환하지 않는다. Universe 를 못 찾거나
 * active main 이 없으면 던진다 — 그 상태로 계속 가면 어느 version 을 읽었는지 모르는 채 답이 나간다.
 */
@Service
@RequiredArgsConstructor
public class ContextVersionResolver {

    private final SettingService settingService;
    private final SlVersionQueryService queryService;

    /** @param versionId branch 면 그대로, null 이면 현재 행위자의 active main 으로 편다. */
    @Transactional(readOnly = true)
    public Long resolve(Long versionId) {
        return versionId != null ? versionId : currentMain();
    }

    @Transactional(readOnly = true)
    public Long mainOf(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "context 를 읽을 Universe 가 정해지지 않았다.");
        }
        return queryService.getMainVersion(universeId).getVersionId();
    }

    @Transactional(readOnly = true)
    public Long currentMain() {
        return mainOf(currentUniverseId());
    }

    /**
     * main 줄의 version 인가. versionId 가 있다는 것만으로 Branch 라고 판정하지 말 것 — main 도 versionId 를
     * 가지므로, main 에 pin 된 호출자는 언제나 versionId 를 싣는다.
     */
    @Transactional(readOnly = true)
    public boolean isMain(Long versionId) {
        if (versionId == null) {
            return true;
        }
        return queryService.findVersionById(versionId)
                .map(v -> LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(v.getBranchName()))
                .orElse(false);
    }

    /**
     * 그 version 이 속한 Universe. Universe 직속 데이터(agentTypes)를 version 좌표로 부르는 자리용 —
     * {@code null} 은 {@link #resolve} 와 같은 뜻이라 행위자의 Universe 로 편다.
     */
    @Transactional(readOnly = true)
    public Long universeOf(Long versionId) {
        if (versionId == null) {
            return currentUniverseId();
        }
        return queryService.findVersionById(versionId)
                .map(v -> v.getUniverseId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "version 이 없다: versionId=" + versionId));
    }

    /**
     * 행위자가 없는 경로(스케줄러·부팅)도 여기로 온다 — 그때는 Universe 가 안 잡히고, 그 사실이
     * 예외로 드러나야 한다. 조용히 아무 Universe 나 고르면 그 배포의 다른 Universe 답이 바뀐다.
     *
     * <p>⚠️ 신원을 <b>물어보기만</b> 한다({@code getCurrentUserIdOrNull}) — 여기서 던지면 아무것도
     * 인증하지 않는 자리에서 "인증이 필요합니다" 가 찍혀, 원인이 토큰·session 문제로 읽힌다. 이 자리가
     * 비었다는 것은 인증 실패가 아니라 <b>호출자가 version 을 안 넘겼고 넘길 행위자도 없다</b>는 뜻이다.
     */
    private Long currentUniverseId() {
        String userId = AuthContext.getCurrentUserIdOrNull();
        if (userId == null) {
            // ⛔ 배포 기본 범위로 접지 말 것 — universeIdOf(null) 은 그것을 돌려준다. 행위자가 없다는
            // 것은 "기본값으로 하라" 가 아니라 어느 범위인지 아무도 안 정했다는 뜻이고, 범위가 여럿인
            // 배포에서 그 기본값은 남의 범위다.
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "context 를 읽을 Universe 를 정할 수 없다: 행위자가 없는 실행이 version 도 넘기지 않았다"
                            + " (무인 경로라면 호출자가 versionId 를 실어야 한다).");
        }
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "context 를 읽을 Universe 를 정할 수 없다: userId=" + userId);
        }
        return universeId;
    }
}
