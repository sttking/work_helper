package com.daquv.quvi.service.agent;

/**
 * node 도구 목록의 한 칸.
 *
 * @param category 설정 화면의 묶음 머리 ({@code NativeToolDefaults#categoryOf})
 * @param tag      런타임에 해석되지 않는 이름, 또는 이 node 가 받지 못한 제품 기본 도구에 붙는 꼬리표. 정상이면 빈 문자열
 * @param hint     그 꼬리표를 보고 취할 조치. 라벨은 상태를 말할 뿐이라 무엇을 해야 하는지는 여기만 안다
 * @param stateTag 꼬리표가 고장이 아니라 상태다 — 운영자가 일부러 그렇게 둘 수 있어 경고로 그리지 않는다
 * @param required 이 node 에서 끌 수 없다 — 배선에 없어도 {@code on} 이고, 빼고 저장하면 거절된다
 */
public record ToolChoiceView(
        String name,
        String description,
        String category,
        boolean on,
        String tag,
        String hint,
        boolean stateTag,
        boolean required) {}
