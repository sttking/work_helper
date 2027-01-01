package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 권한 셰이핑 고지 문구의 <b>단일 정본</b>. 사용자 눈에 그대로 나가는 문장이라 표면마다 새로 쓰지
 * 않는다 — 같은 셰이핑을 두고 대화 답변과 SQL 편집기가 다른 말을 하면, 둘 중 어느 쪽이 이 배포의
 * 규칙인지 사용자가 판정할 수 없다.
 *
 * <p><b>두 문장을 가르는 이유</b>: 범위 고지는 셰이핑이 걸린 모든 결과에 해당하는 상시 각주지만,
 * 왜곡 경고가 매번 뜨면 아무도 안 읽어 "신호 없음"으로 되돌아간다. 경고가 값을 하려면 실제로
 * 결과가 <b>틀릴 수 있는</b> 때만 떠야 한다.
 *
 * <p><b>권한 밖 행에 관한 사실은 싣지 않는다</b> — 몇 행이 가려졌는지 세려면 셰이핑 없는 쿼리를
 * 한 번 더 돌려야 하고, 그 수치 자체가 권한 밖 행의 존재를 알려준다. 규칙 표현식·권한값·물리
 * 컬럼명도 같은 이유로 나가지 않는다.
 */
public final class AccessNotices {

    private AccessNotices() {}

    /**
     * @param applied            이번 실행에 셰이핑이 실제로 걸렸는가. 거짓이면 빈 목록이다 —
     *                           규칙 없는 배포에 각주가 뜨면 아무 뜻도 없는 문장이 상시로 남는다.
     * @param distortionContexts 셰이핑된 source 가 결과 의미를 뒤집는 자리에 있었나(부정 문맥·
     *                           차집합·anti-join·집계·윈도우). 비어 있으면 범위 고지 한 문장뿐이다.
     */
    public static List<String> build(boolean applied, Set<String> distortionContexts) {
        if (!applied) {
            return List.of();
        }
        StringBuilder notice = new StringBuilder("※ 이 결과는 조회 권한 범위 안에서 계산됐습니다.");
        if (distortionContexts != null && !distortionContexts.isEmpty()) {
            notice.append(" 권한 밖 행은 집계·비교 대상에서 빠지므로 '없음'·비율·순위는"
                    + " 전체가 아니라 조회 가능한 범위 기준입니다.");
        }
        return List.of(notice.toString());
    }

    /**
     * 한 응답이 둘 이상의 출처(자기 agent 와 맡긴 답들)에서 받은 고지를 한 목록으로 모은다. 범위 고지뿐인 문장은 같은 말에
     * 왜곡 경고를 더한 문장이 있으면 그쪽에 흡수된다 — 같은 각주가 두 번 나가지 않는다.
     */
    public static List<String> merge(List<String> first, List<String> second) {
        Set<String> all = new LinkedHashSet<>();
        for (List<String> list : Arrays.asList(first, second)) {
            if (list != null) {
                list.stream().filter(n -> n != null && !n.isBlank()).forEach(all::add);
            }
        }
        List<String> merged = new ArrayList<>();
        for (String notice : all) {
            if (all.stream().noneMatch(other -> !other.equals(notice) && other.startsWith(notice))) {
                merged.add(notice);
            }
        }
        return merged;
    }
}
