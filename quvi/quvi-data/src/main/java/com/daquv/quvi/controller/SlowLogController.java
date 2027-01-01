package com.daquv.quvi.controller;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.log.SlowEventReader;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 최근 슬로우 신호 조회 — admin 화면의 "최근 slow 이벤트" 뷰가 위임으로 부른다. {@code kind=ERROR} 면 지연 신호 대신
 * 로그 수준이 ERROR 인 줄이다(같은 ring 의 다른 필터).
 *
 * <p>읽기 전용이고 저장소를 만들지 않는다. 보이는 범위는 in-memory ring 뿐이라 소스별로 지금 ring 에 든 항목 수
 * ({@code sources})를 함께 내려 화면이 "여기까지만 보인다"와 "이 소스는 볼 로그가 없다"를 말할 수 있게 한다.
 * 설정의 건수 상한은 내리지 않는다 — 글자 수 상한이 먼저 차면 ring 은 그보다 훨씬 적게 들고 있어, 범위로 읽히면 틀린다.
 */
@RestController
@RequestMapping("/logs")
@RequiredArgsConstructor
public class SlowLogController {

    private final SlowEventReader slowEventReader;

    @GetMapping("/slow")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> slow(
            @RequestParam(defaultValue = "" + SlowEventReader.DEFAULT_LIMIT) int limit,
            @RequestParam(required = false) String kind) {
        List<SlowEventReader.SlowEvent> events = SlowEventReader.ERROR_KIND.equals(kind)
                ? slowEventReader.recentErrors(limit)
                : slowEventReader.recent(limit);
        return ResponseEntity.ok(SuccessResponse.success(Map.of(
                "events", events,
                "sources", slowEventReader.sources())));
    }
}
