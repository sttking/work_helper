package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.queryguard.QueryGuardSqlQueryService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.entity.QueryGuardVerdict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 게이트 판정 로그 조회 — 운영자의 <b>사건 대응 진입점</b>.
 *
 * <p>PASS 도 남으므로 "차단된 게 없다"와 "게이트가 안 돌았다"를 구분할 수 있다 — 0 과 결측을 같은
 * 값으로 합치지 않는다. SQL 단위로
 * dedup 되는 생명주기 행과 달리 이 로그는 "누가 언제 무엇을 던졌나"를 갖는다.</p>
 *
 * <p>행에 사용자·Workflow 가 실리므로 호출자 Universe 가 묶은 DbSource 의 판정만 낸다.</p>
 */
@Slf4j
@RestController
@RequestMapping("/query-guard/gate/logs")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardGateLogController {

    public static final ListSort<ListSort.Property> SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("judgedAt"),
            "verdict", ListSort.Property.of("verdict"),
            "sql", ListSort.Property.of("sqlId")));

    private final QueryGuardSqlQueryService queryService;
    private final UniverseScopeGuard scopeGuard;

    /** {@code dbConnectionId} 를 비우면 호출자 Universe 가 묶은 DbSource 전부다 — 배포 전체가 아니다. */
    @GetMapping
    public ResponseEntity<SuccessResponse<Page<QueryGuardVerdict>>> list(
            @RequestParam(required = false) Long dbConnectionId,
            @RequestParam(required = false) String verdict,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<Long> connIds;
        if (dbConnectionId != null) {
            scopeGuard.requireConnection(dbConnectionId);
            connIds = List.of(dbConnectionId);
        } else {
            connIds = scopeGuard.requireCallerConnectionIds();
        }
        return ResponseEntity.ok(SuccessResponse.success(queryService.listVerdicts(connIds, verdict,
                PageBounds.of(page, size, ListSort.toSort(SORT.resolve(sort), "id")))));
    }
}
