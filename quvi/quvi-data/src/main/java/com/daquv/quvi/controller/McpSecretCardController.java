package com.daquv.quvi.controller;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.dto.tool.SecretCardRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.McpSecretCard;
import com.daquv.quvi.service.mcp.server.McpServer;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * MCP client 가 사람에게 링크로 연 비밀 카드 — 그 링크를 받은 사람의 브라우저만 부른다. [적용]의 응답은 그
 * 브라우저에만 가므로 저장이 발급한 비밀은 이 응답에만 싣는다.
 *
 * <p>같은 카드를 두 문이 연다. {@code /quvi-bot/secret-cards} 는 web_quvi 가 로그인한 사람을 실어 부르는 문이고,
 * {@link McpServer#ENDPOINT_SECRET_CARDS} 는 그 사람의 MCP access token 이 신원인 문이다(platform 의 agent 가 그 token 으로 부른다).
 * 두 문은 행동이 같아야 하므로 한 controller 가 맡는다 — 어느 문이 신원을 세우는지는 인증 전략이 경로로 가른다.
 */
@RestController
@RequestMapping({"/quvi-bot/secret-cards", McpServer.ENDPOINT_SECRET_CARDS})
@RequiredArgsConstructor
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpSecretCardController {

    private final McpSecretCard secretCards;

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> view(@RequestParam("card") String card) {
        return ResponseEntity.ok(SuccessResponse.success(secretCards.view(card, userId())));
    }

    @PostMapping("/apply")
    public ResponseEntity<SuccessResponse<ConfirmCardApplied>> apply(@RequestBody SecretCardRequest body,
                                                                     HttpServletRequest request) {
        String userId = userId();
        if (body == null || body.card() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "카드가 없습니다.");
        }
        // 콘솔 카드의 [적용]처럼 줄은 도구 dispatcher 가, 도구 앞의 거절은 McpSecretCard·ConfirmCardApplyService 가 그 tool 줄로
        // 남긴다. 읽히지 않는 링크는 실은 호출을 알 수 없어 넘기지 않는다 — 공통 입구가 막힌 시도로 남긴다.
        if (secretCards.readable(body.card())) {
            request.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
        }
        return ResponseEntity.ok(SuccessResponse.success(secretCards.apply(body.card(), body.secrets(), userId)));
    }

    /** 카드의 [취소] — 아무것도 쓰지 않는다. */
    @PostMapping("/cancel")
    public ResponseEntity<SuccessResponse<Void>> cancel(@RequestBody SecretCardRequest body) {
        String userId = userId();
        if (body == null || body.card() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "카드가 없습니다.");
        }
        secretCards.cancel(body.card(), userId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    private static String userId() {
        QuviUserDetails u = AuthContext.getCurrentUserDetails();
        if (u == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        return u.getUserId();
    }
}
