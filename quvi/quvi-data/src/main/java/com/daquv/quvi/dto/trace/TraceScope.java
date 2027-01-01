package com.daquv.quvi.dto.trace;

/**
 * 목록·요약이 볼 범위. Universe id 하나로는 부족하다 — <b>배포 기본 Universe</b>를 보는 사람에게는
 * 배정이 빈 행위자의 발화도 자기 Universe 의 것이기 때문이다.
 *
 * <p>왜 이 구분이 필요한가: 행위자의 Universe 는 "배정된 것, 없으면 배포 기본" 으로 풀린다
 * ({@code SettingService.effectiveUniverseId}). 그런데 발화를 거를 때 배정만 보면 <b>요청자 쪽과
 * 대상 쪽이 서로 다른 자를 쓰게 된다</b> — 기본 Universe 에 선 운영자가 같은 기본 Universe 에 선 사용자의
 * 발화를 못 보게 되고, 그 누락은 빈 목록으로 보여 아무도 눈치채지 못한다. 배정이 빈 채로 서는
 * 것은 사고가 아니라 정상값이므로(Signup Code 없이 가입한 사용자가 그렇다) 더 흔한 쪽이다.
 *
 * <p>{@code universeId} 가 null 이면 Universe 로 거르지 않는다 — "모르는 Universe" 가 아니라 "가리지
 * 않는다" 다. Universe 를 모르는 경우(=공집합)는 질의 전에 호출자가 끊는다.
 */
public record TraceScope(Long universeId, boolean includesUnassigned) {

    /**
     * Universe 를 가리지 않는다. Universe 를 모르는 운영자의 범위로 쓰지 않는다 — 그 운영자는 범위가 없고(empty),
     * 이 값을 받은 저장소는 모든 Universe 의 발화를 돌려준다.
     */
    public static final TraceScope ALL = new TraceScope(null, false);

    public boolean isAll() {
        return universeId == null;
    }
}
