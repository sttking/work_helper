package com.daquv.quvi.controller;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.dto.tool.ConfirmCardApplyRequest;
import com.daquv.quvi.dto.tool.ConfirmCardDeclineRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 확인 카드의 [적용] — 사람이 누른 요청만 부른다. agent 의 도구 호출에는 이 길이 없다. 응답은 누른 사람의 브라우저에만
 * 가므로, 저장이 발급한 비밀은 이 응답에만 싣는다.
 */
@RestController
@RequestMapping("/quvi-bot/confirm-cards")
@RequiredArgsConstructor
public class ConfirmCardController {

    private final ConfirmCardApplyService applyService;

    @PostMapping("/apply")
    public ResponseEntity<SuccessResponse<ConfirmCardApplied>> apply(@RequestBody ConfirmCardApplyRequest body,
                                                         HttpServletRequest request) {
        // 누가 이 편집을 부를 수 있는지는 service 가 도구 권한으로 잰다 — Semantic Layer Editor 도 카드를 누른다.
        QuviUserDetails u = AuthContext.getCurrentUserDetails();
        if (u == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (body == null || body.tool() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "카드가 실은 호출이 없습니다.");
        }
        // Universe·Branch 검사도 service 가 한다 — 여기서부터는 막힌 누름도 service 가 tool 줄로 남기므로 공통 입구가 빠진다.
        // 이 표식보다 앞에서 거절된 누름(위의 두 검사, 읽지 못한 본문)은 공통 입구가 막힌 시도로 남긴다.
        request.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
        return ResponseEntity.ok(SuccessResponse.success(applyService.apply(
                body.versionId(), body.tool(), body.arguments(), body.secrets(), u.getUserId())));
    }

    /** 카드의 [취소] — 아무것도 쓰지 않는다. 읽기 전용이 아닌 문장의 카드는 그 거절이 까닭과 함께 service 에서, 다른 카드는 공통 입구에서 남는다. */
    @PostMapping("/decline")
    public ResponseEntity<SuccessResponse<Void>> decline(@RequestBody ConfirmCardDeclineRequest body,
                                                         HttpServletRequest request) {
        QuviUserDetails u = AuthContext.getCurrentUserDetails();
        if (u == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        if (body == null || body.tool() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "카드가 실은 호출이 없습니다.");
        }
        // 쓰기 카드의 거절은 service 가 Write 줄로 남긴다 — 그때만 넘겨 공통 입구가 같은 누름을 한 줄 더 남기지 않게 한다.
        // 다른 카드의 취소는 service 가 남기지 않으므로 공통 입구가 쓰기 요청으로 남긴다.
        if (applyService.decline(body.tool(), body.arguments(), body.reason(), u.getUserId(), null)) {
            request.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
        }
        return ResponseEntity.ok(SuccessResponse.success(null));
    }
}
