package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.common.WithNames;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.SuggestionApplyRequest;
import com.daquv.quvi.dto.suggestion.SuggestionBatchDto;
import com.daquv.quvi.dto.suggestion.SuggestionBatchesDto;
import com.daquv.quvi.dto.suggestion.SuggestionCountsDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.GoldSqlRunCheck;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * Suggestion 큐 보기와 판정. 판정(반영·버림)은 사람이 누른 요청만 부른다 — Suggestions 화면의 버튼과 판정 카드의
 * 버튼이 이 한 길을 함께 써서, 두 창구의 검사·Branch·확인이 갈리지 않는다.
 *
 * <p>Universe 는 호출자 신원에서만 유도한다 — 후보는 Universe 접두로 저장되므로 남의 Universe 후보는 찾아지지 않는다.
 */
@RestController
@RequestMapping("/suggestions")
@RequiredArgsConstructor
public class SuggestionController {

    private final SuggestionReviewService reviewService;
    private final SuggestionApplyService applyService;
    private final SettingService settingService;
    private final GoldSqlRunCheck goldSqlRunCheck;
    private final UniverseScopeGuard scopeGuard;
    private final UserNameService userNames;

    @GetMapping
    public ResponseEntity<SuccessResponse<Page<SuggestionItemDto>>> list(
            @RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String batch,
            @RequestParam(defaultValue = "false") boolean loose,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        QuviUserDetails u = requireReader();
        return ResponseEntity.ok(SuccessResponse.success(reviewService.list(
                settingService.universeIdOf(u.getUserId()), filterOf(status, kind, action, source, q),
                new SuggestionReviewService.Grouping(batch, loose), sortOf(sort), page, size)));
    }

    /** Batch 보기 — Batch 머리를 한 쪽씩. Batch 안의 행은 {@code GET /suggestions?batch=} 로 읽는다. */
    @GetMapping("/batches")
    public ResponseEntity<SuccessResponse<WithNames<SuggestionBatchesDto>>> batches(
            @RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        QuviUserDetails u = requireReader();
        SuggestionBatchesDto batches = reviewService.batches(
                settingService.universeIdOf(u.getUserId()), filterOf(status, kind, action, source, q), page, size);
        return ResponseEntity.ok(SuccessResponse.success(new WithNames<>(batches,
                userNames.namesOf(batches.batches().map(SuggestionBatchDto::userId).toList()))));
    }

    /** 종류 × 동사 표와 상태·출처 고르는 줄의 개수. */
    @GetMapping("/counts")
    public ResponseEntity<SuccessResponse<SuggestionCountsDto>> counts(
            @RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String batch,
            @RequestParam(defaultValue = "false") boolean loose) {
        QuviUserDetails u = requireReader();
        return ResponseEntity.ok(SuccessResponse.success(reviewService.counts(
                settingService.universeIdOf(u.getUserId()), filterOf(status, kind, action, source, q),
                new SuggestionReviewService.Grouping(batch, loose))));
    }

    /** Suggestion 하나 — 목록의 행과 같은 모양이고 상태와 무관하게 찾는다. */
    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<SuggestionItemDto>> item(@PathVariable String id) {
        QuviUserDetails u = requireReader();
        return ResponseEntity.ok(SuccessResponse.success(
                reviewService.item(settingService.universeIdOf(u.getUserId()), id)));
    }

    /**
     * 새 Eval Case Suggestion 의 Gold SQL 을 돌려 본다. SQL 은 요청에서 받지 않고 저장된 Suggestion 에서 읽는다.
     *
     * @param versionId 돌릴 Branch. 없으면 main
     */
    @GetMapping("/{id}/run")
    public ResponseEntity<SuccessResponse<GoldSqlRunCheck.Outcome>> run(
            @PathVariable String id, @RequestParam(required = false) Long versionId) {
        QuviUserDetails u = requireJudge();
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        Long universeId = settingService.universeIdOf(u.getUserId());
        Suggestion s = reviewService.require(universeId, id);
        if (!AgentSuggestionService.isEvalCase(s)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Gold SQL 이 있는 것은 새 Eval Case Suggestion 뿐입니다.");
        }
        Object goldSql = s.arguments() == null ? null : s.arguments().get("goldSql");
        return ResponseEntity.ok(SuccessResponse.success(goldSqlRunCheck.run(universeId, u.getUserId(), versionId,
                goldSql == null ? null : goldSql.toString())));
    }

    /**
     * 판정 카드와 같은 내용(지금 값 → 바꿀 값). 화면의 보기가 [반영] 앞에 보인다.
     *
     * @param versionId 지금 값을 읽을 Branch. 없으면 main
     */
    @GetMapping("/{id}/card")
    public ResponseEntity<SuccessResponse<Object>> card(
            @PathVariable String id, @RequestParam(required = false) Long versionId) {
        QuviUserDetails u = requireReader();
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(applyService.card(
                settingService.universeIdOf(u.getUserId()), id, versionId, u.getUserId())));
    }

    /**
     * [반영]. 편집 도구가 함께 바뀌는 것을 보이며 확인을 요구하면 아무것도 쓰지 않고 그 목록을 돌려준다 — 누른 화면이나
     * 카드가 사람에게 보이고 {@code confirm=true} 로 다시 부른다.
     */
    @PostMapping("/{id}/apply")
    public ResponseEntity<SuccessResponse<SuggestionApplyService.Applied>> apply(
            @PathVariable String id, @RequestBody SuggestionApplyRequest body) {
        QuviUserDetails u = requireJudge();
        return ResponseEntity.ok(SuccessResponse.success(applyService.apply(
                settingService.universeIdOf(u.getUserId()), id, body == null ? null : body.versionId(),
                body == null ? null : body.arguments(), body != null && Boolean.TRUE.equals(body.confirm()),
                u.getUserId())));
    }

    /**
     * 큐에 항목이 없는 새 Eval Case 카드의 [Apply] — 콘솔 대화에서 띄운 카드가 인자를 실어 부른다. 등록은 큐의
     * [반영] 과 같은 길이라 Gold SQL 이 그 Branch 에서 돌지 않으면 아무것도 등록하지 않는다.
     */
    @PostMapping("/eval-cases")
    public ResponseEntity<SuccessResponse<AddEvalCasesResponse>> applyNewEvalCase(@RequestBody SuggestionApplyRequest body) {
        QuviUserDetails u = requireJudge();
        return ResponseEntity.ok(SuccessResponse.success(applyService.applyNewEvalCase(
                settingService.universeIdOf(u.getUserId()), body.versionId(), body.arguments(), u.getUserId())));
    }

    /** [버림] — 본문의 {@code note} 는 버린 사유이고 없어도 된다. */
    @PostMapping("/{id}/dismiss")
    public ResponseEntity<SuccessResponse<Suggestion>> dismiss(
            @PathVariable String id, @RequestBody(required = false) Map<String, String> body) {
        QuviUserDetails u = requireJudge();
        return ResponseEntity.ok(SuccessResponse.success(applyService.dismiss(
                settingService.universeIdOf(u.getUserId()), id, body == null ? null : body.get("note"),
                u.getUserId())));
    }

    private QuviUserDetails requireReader() {
        return requireAny(SuggestionReviewService.READERS);
    }

    // Semantic Layer·Eval Case 쓰기인 반영은 그 편집 도구가 Editor 를 다시 잰다 — 여기서는 판정하는 자리에 설 수 있는지만 본다.
    private QuviUserDetails requireJudge() {
        return requireAny(SuggestionReviewService.JUDGES);
    }

    private static QuviUserDetails requireAny(Set<QuviRole> roles) {
        QuviUserDetails details = AuthContext.getCurrentUserDetails();
        if (details == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (!AuthContext.hasAnyRole(roles.toArray(QuviRole[]::new))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        return details;
    }

    /** 모르는 이름·빈 값은 거르지 않는 것으로 읽는다 — 큐가 비는 것보다 낫다. */
    private static <E extends Enum<E>> E parse(Class<E> type, String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return Enum.valueOf(type, name.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static SuggestionReviewService.Filter filterOf(String status, String kind, String action, String source,
                                                           String q) {
        return new SuggestionReviewService.Filter(parse(Suggestion.Status.class, status),
                parse(Suggestion.Kind.class, kind), parse(Suggestion.Action.class, action),
                parse(Suggestion.Source.class, source), q);
    }

    private static SuggestionReviewService.Sort sortOf(String name) {
        SuggestionReviewService.Sort sort = parse(SuggestionReviewService.Sort.class, name);
        return sort != null ? sort : SuggestionReviewService.Sort.SAME_TARGET;
    }
}
