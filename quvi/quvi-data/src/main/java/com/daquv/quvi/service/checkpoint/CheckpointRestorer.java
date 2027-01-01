package com.daquv.quvi.service.checkpoint;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 한 종류의 항목을 지난 모습으로 되돌린다. 되돌리기는 그 항목을 고치는 보통 경로를 그대로 타야 한다 — 권한 판정과
 * 검증이 거기 있고, 기록도 거기서 남는다(출처가 붙은 새 건으로).
 */
public interface CheckpointRestorer {

    Set<VersionItemKind> kinds();

    /**
     * @param key   그 항목의 key — 기록할 때 쓴 것 그대로
     * @param state 돌아갈 모습. 비밀값 칸은 들어 있지 않고, 되돌려도 비밀값은 지금 값이 남는다
     * @return 고치는 경로가 저장하며 남긴 경고 코드(저장은 됐다). 없으면 빈 목록 — 버리면 되돌린 운영자가 경고를 못 본다
     */
    List<String> restore(VersionItemKind kind, String key, Map<String, Object> state);
}
