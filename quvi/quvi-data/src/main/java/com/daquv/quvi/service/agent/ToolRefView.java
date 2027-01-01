package com.daquv.quvi.service.agent;

/**
 * node 에 저장된 도구 이름 하나.
 *
 * @param category 설정 화면의 묶음 머리 ({@code NativeToolDefaults#categoryOf})
 * @param tag      런타임에 해석되지 않는 이름에만 붙는 사유 꼬리표. 정상이면 빈 문자열
 */
public record ToolRefView(String name, String category, String tag) {}
