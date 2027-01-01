package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;

import java.util.List;
import java.util.Map;

/**
 * node 하나를 고치는 데 필요한 선택지 전부.
 *
 * <p>계약: 이 묶음이 나열하는 것만 고를 수 있다 — 프롬프트 description 과 도구 이름은 카탈로그에
 * 있는 값이고, {@code contextName} 은 아예 고를 값이 아니다(코드가 정한다). 편집 화면이 이 목록을
 * 안 쓰고 자유 입력을 받으면 오타가 저장되고, 그 node 는 실행 시 조용히 프롬프트 없이 돈다.
 *
 * @param userPromptSlot   이 node 가 user prompt 를 조립하는가. 아니면 그 칸 자체가 없다
 * @param promptChoices {@code contextName} 아래 지금 살아 있는 description 들, 그리고 저장돼 있지만 살아 있지
 *                      않은 description 이 꼬리표를 달고 뒤에 선다. 꼬리표 없는 칸이 없으면 이 범위에 그 이름의
 *                      프롬프트가 하나도 없다는 뜻이다
 * @param defaultMaxIterations override 의 {@code maxIterations} 가 비었을 때 서는 값. 시드 이전에
 *                             만들어진 행은 그 칸이 비어 있어 화면이 이것을 보여 줘야 한다. 0 = 루프 없음
 * @param switchDefaults 이 node 만 읽는 on/off override 항목과 비었을 때 서는 값. 화면은 여기 있는 항목만 그린다
 * @param numberDefaults 이 node 만 읽는 숫자 override 항목과 비었을 때 서는 값. 화면은 여기 있는 항목만 그린다
 * @param residentDefaults override 의 {@code residentTools} 가 비었을 때 이 node 에서 Resident 인 tool 이름. 화면이 Resident 토글의 출발점과 "기본값과 같은가" 의 기준으로 쓴다
 * @param residentPinned override 와 무관하게 Resident 인 tool 이름 — 화면은 이 이름의 토글을 막는다
 * @param builtinMcps    이 node 가 쓰는 QUVI 내장 MCP Server(데이터·보고서 표면). 그 서버를 쓰지 않는 node 와 MCP 서버를 켜지 않은 배포는 빈 목록
 */
public record NodeEditorView(
        NodeType nodeType,
        String contextName,
        boolean optional,
        boolean enabled,
        boolean toolCalling,
        boolean userPromptSlot,
        String userPromptDescription,
        String systemPromptDescription,
        List<PromptChoiceView> promptChoices,
        List<ToolChoiceView> tools,
        NodeOverride override,
        int defaultMaxIterations,
        Map<String, Boolean> switchDefaults,
        Map<String, Integer> numberDefaults,
        List<String> effortChoices,
        List<String> residentDefaults,
        List<String> residentPinned,
        List<BuiltinMcpView> builtinMcps) {}
