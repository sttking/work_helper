package com.daquv.quvi.dto.trace;

import java.util.List;

/**
 * session 하나와 그 안의 발화들.
 *
 * <p>대화 말풍선은 여기 없다 — 그건 브라우저 채널이 자기 저장소에 들고 있고, 화면이
 * 이 판독 위에 덧붙인다.
 */
public record TraceSessionDetailDto(TraceSessionDto session, List<TraceWorkflowDto> workflows) {
}
