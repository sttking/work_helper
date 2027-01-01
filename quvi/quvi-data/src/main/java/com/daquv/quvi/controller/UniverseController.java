package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.universe.UniverseAssignRequest;
import com.daquv.quvi.dto.universe.UniverseCreateRequest;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.dto.universe.UniverseNameDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseDeletionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/universes")
@RequiredArgsConstructor
public class UniverseController {

    private final UniverseSourceViewService sourceViewService;
    private final UniverseService universeService;
    private final SettingService settingService;
    private final UniverseScopeGuard scopeGuard;
    private final UniverseCrudService universeCrudService;
    private final UniverseDeletionService deletionService;
    private final UniverseAssignmentService assignmentService;

    /**
     * 고를 수 있는 Universe 목록. 이름순.
     *
     * <p><b>System Admin·Access Admin 만 전부 본다.</b> 그 외에는 자기가 선 Universe 하나뿐이라 0~1 건이다 — 무필터로
     * 내주면 이 응답 자체가 "이 배포에 어떤 고객 Universe 들이 있는가" 의 목록이 된다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<List<UniverseNameDto>>> listNames() {
        return ResponseEntity.ok(SuccessResponse.success(visibleUniverses().stream()
                .map(u -> new UniverseNameDto(u.getUniverseId(), u.getName()))
                .toList()));
    }

    /**
     * 목록 화면이 한 페이지의 이름만 물을 때. 없는 id 는 조용히 빠진다 — 지워진 Universe 를
     * 가리키는 옛 행이 있어도 표시일 뿐이라 던지지 않는다. <b>범위 밖 id 도 같은 방식으로 빠진다</b>
     * (거절이 아니라 누락) — 이 표면은 행 옆에 이름을 채우는 자리라, 한 행이 범위 밖이라고 페이지
     * 전체가 에러가 되면 화면이 통째로 죽는다.
     */
    @GetMapping("/names")
    public ResponseEntity<SuccessResponse<List<UniverseNameDto>>> namesOf(
            @RequestParam(required = false) List<Long> universeIds) {
        if (universeIds == null || universeIds.isEmpty()) {
            return ResponseEntity.ok(SuccessResponse.success(List.of()));
        }
        Map<Long, String> names = universeService.namesOf(visible(universeIds));
        return ResponseEntity.ok(SuccessResponse.success(names.entrySet().stream()
                .map(e -> new UniverseNameDto(e.getKey(), e.getValue()))
                .toList()));
    }

    @GetMapping("/{universeId}/sources")
    public ResponseEntity<SuccessResponse<List<UniverseSourceDto>>> getDbSources(
            @PathVariable Long universeId) {
        requireVisibleUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(sourceViewService.dbSourcesOf(universeId)));
    }

    /**
     * 조립. System Admin 전용이며 그 판정은 {@link UniverseCrudService} 가 소유한다 — 같은 연산에 TUI 와
     * 계정 생성도 닿으므로 채널마다 재면 다음 채널 하나가 빠진다.
     */
    @PostMapping
    public ResponseEntity<SuccessResponse<UniverseNameDto>> create(
            @RequestBody UniverseCreateRequest request) {
        Universe created = universeCrudService.create(
                request.getName(), request.getDbConnectionIds());
        return ResponseEntity.ok(SuccessResponse.success(
                new UniverseNameDto(created.getUniverseId(), created.getName())));
    }

    /** 배정. System Admin 이 자기 자신을 대상으로 부르면 그것이 곧 "갈아타기" 다. */
    @PostMapping("/{universeId}/assign")
    public ResponseEntity<SuccessResponse<Void>> assign(
            @PathVariable Long universeId,
            @RequestBody @Valid UniverseAssignRequest request) {
        universeCrudService.assign(request.getTargetUserId(), universeId);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * Universe 마다 걸린 Assignment Condition — 보이는 Universe 만. <b>목록으로 내주는 것이 계약이다</b>: 겹침과 빈틈은
     * 여러 Universe 를 한눈에 놓고 봐야 보인다.
     */
    @GetMapping("/assignment-conditions")
    public ResponseEntity<SuccessResponse<Map<Long, String>>> assignmentConditions() {
        Map<Long, String> all = assignmentService.conditions();
        Map<Long, String> visible = new LinkedHashMap<>();
        for (Universe universe : visibleUniverses()) {
            String condition = all.get(universe.getUniverseId());
            if (condition != null) {
                visible.put(universe.getUniverseId(), condition);
            }
        }
        return ResponseEntity.ok(SuccessResponse.success(visible));
    }

    /**
     * Assignment Condition 을 쓴다. 명시한 빈 문자열만 조건을 내린다 — {@code condition} 이 없거나 null 이면 거절한다.
     * 게이트는 배정과 같다.
     */
    @PostMapping("/{universeId}/assignment-condition")
    public ResponseEntity<SuccessResponse<Void>> saveAssignmentCondition(
            @PathVariable Long universeId, @RequestBody Map<String, String> body) {
        String condition = body.get("condition");
        // service 는 null 을 "" 로 읽어 조건을 내린다 — 키가 빠진(오타 난) 본문이 조용히 조건을 지우지 않게 막는다.
        if (condition == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "condition 이 필요합니다. 조건을 내리려면 빈 문자열을 보냅니다.");
        }
        assignmentService.save(universeId, condition);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 이번 요청이 실어 온 속성으로 배정을 다시 판정한다.
     *
     * <p>API key 로 선 호출만 닿는다({@code SecurityConfig}) — 신원과 Request Attribute 를 같은 주체가
     * 세운 경로여야 조건을 믿을 수 있다. 대상은 언제나 이 호출의 행위자 자신이라 대상 사용자를 인자로
     * 받지 않는다 — 받는 순간 이것은 조건 배정이 아니라 배정이 되고, 조건이 게이트를 대신하는 근거가
     * 사라진다.
     */
    @PostMapping("/reassign-by-attributes")
    public ResponseEntity<SuccessResponse<Long>> reassignByAttributes() {
        return ResponseEntity.ok(SuccessResponse.success(assignmentService.reassign(
                AuthContext.getCurrentUserId(), RequestAttributeContext.current())));
    }

    /** 이름만 바꾼다. 소스 구성은 선 뒤에 못 바꾼다. */
    @PostMapping("/{universeId}/rename")
    public ResponseEntity<SuccessResponse<UniverseNameDto>> rename(@PathVariable Long universeId,
            @RequestBody Map<String, String> body) {
        Universe renamed = universeCrudService.rename(universeId, body.get("name"));
        return ResponseEntity.ok(SuccessResponse.success(
                new UniverseNameDto(renamed.getUniverseId(), renamed.getName())));
    }

    /**
     * 해체 전에 지워질 것을 센다. 가드도 여기서 재서 {@code blocked} 로 실어 보낸다 — 사람이 이름을
     * 다시 치기 전에 못 지운다는 걸 알아야 한다.
     */
    @GetMapping("/{universeId}/delete-preview")
    public ResponseEntity<SuccessResponse<UniverseDeletionSummary>> deletePreview(
            @PathVariable Long universeId) {
        return ResponseEntity.ok(SuccessResponse.success(deletionService.preview(universeId)));
    }

    /**
     * 해체. 단계마다 커밋하고 각 단계가 멱등이라, 도중에 끊긴 뒤 다시 불러도 남은 데부터 이어서
     * 지운다 — 즉 이 호출의 재시도는 안전하다.
     */
    @PostMapping("/{universeId}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long universeId,
            @RequestBody(required = false) Map<String, String> body) {
        deletionService.deleteConfirmed(universeId, body == null ? null : body.get("name"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 이 컨트롤러의 게이트는 <b>내용물 게이트가 아니라 Universe 축 게이트</b>다 — 그래서 여기서만
     * 배포 전체를 보는 사람이 전부를 본다({@link UniverseScopeGuard} 는 반대로 우회를 두지 않는다).
     *
     * <p>가르는 기준은 "고객 데이터인가 Universe 의 정체인가"다. 이름과 소스 집합은 Universe 의 정체이고
     * (소스 집합이 곧 그 Universe 다), 조립·배정·해체를 하는 사람은 그 정체를 볼 수
     * 있어야 그 일을 할 수 있다. 반면 그 안에 쌓인 Semantic Layer·테스트·라벨은 고객 데이터라 자기
     * Universe 것만 본다.
     */
    private void requireVisibleUniverse(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId 가 필요합니다.");
        }
        if (scopeGuard.isDeploymentWide()) return;
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        if (!universeId.equals(own)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    private List<Universe> visibleUniverses() {
        if (scopeGuard.isDeploymentWide()) {
            return universeService.listAll();
        }
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        return own == null ? List.of() : universeService.listAll().stream()
                .filter(u -> own.equals(u.getUniverseId()))
                .toList();
    }

    private List<Long> visible(List<Long> universeIds) {
        if (scopeGuard.isDeploymentWide()) return universeIds;
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        return own == null ? List.of() : universeIds.stream().filter(own::equals).toList();
    }
}
