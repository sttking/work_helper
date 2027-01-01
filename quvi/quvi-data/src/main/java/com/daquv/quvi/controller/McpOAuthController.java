package com.daquv.quvi.controller;

import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/**
 * MCP OAuth consent bootstrap 엔드포인트.
 *
 * <ul>
 *   <li>{@code GET /mcp/oauth/authorize?server=alias&ticket=…} — 행위자는 암호화 {@code ticket}(consent 트리거
 *       시점에 quvi-data 가 발급, 브라우저 session 불필요)에서 *오직* 얻는다. ticket 없거나 해석 실패 시 거부
 *       (session 폴백 금지 — cross-identity 차단). ticket 은 발급된 {@code server} 에서 한 번만 통한다.
 *       PKCE/state 생성 후 그 state 에 묶인 cookie 를 심고 고객사 AS authorize 로 302 redirect.</li>
 *   <li>{@code GET /mcp/oauth/callback?code&state} — AS redirect 수신(permitAll, state 와 authorize 가 심은 cookie 로 검증).
 *       code 교환 → grant 저장 → 완료 HTML.</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/mcp/oauth")
@RequiredArgsConstructor
public class McpOAuthController {

    private final McpOAuthService oauthService;

    @GetMapping("/authorize")
    public ResponseEntity<?> authorize(@RequestParam("server") String serverAlias,
                                       @RequestParam(value = "ticket", required = false) String ticket) {
        // 행위자(chat 사용자) 신원은 *오직* 암호화 ticket 으로만 운반한다. 정당한 ConsentRequired URL 은
        // authorizeInitUrl 이 항상 ticket 을 붙이므로, ticket 이 없거나 해석 실패하면 거부한다 —
        // session 폴백 금지: 브라우저에 우연히 있는 session(예: 공용 dev 계정)이 grant 주인이 되는 cross-identity 차단.
        if (ticket == null || ticket.isBlank()) {
            log.warn("MCP OAuth authorize: ticket 없음 (server={}) — 거부", serverAlias);
            return html("유효하지 않은 인증 요청입니다. 대화에서 안내된 링크로 다시 시도해 주세요.");
        }
        String userId;
        try {
            userId = oauthService.resolveConsentTicket(ticket, serverAlias);
        } catch (Exception e) {
            warnFailure("MCP OAuth authorize: ticket 해석 실패 (server=" + serverAlias + ")", e);
            return html("인증 요청이 만료되었거나 유효하지 않습니다. 대화에서 다시 시도해 주세요.");
        }
        // 브라우저 탭에서 바로 열리는 주소다 — 모르는 alias·AS metadata 조회 실패가 GlobalExceptionHandler 의 JSON 으로
        // 새지 않게 안내 HTML 로 끝낸다.
        McpOAuthService.AuthorizationStart start;
        URI asAuthorizeUri;
        try {
            start = oauthService.startAuthorization(serverAlias, userId);
            asAuthorizeUri = URI.create(start.authorizeUrl());
        } catch (Exception e) {
            String errorId = AgentExceptions.currentReferenceId();
            warnFailure("MCP OAuth authorize: 인증 서버 연결 실패 [오류 ID: " + errorId + "] (server=" + serverAlias + ")", e);
            return html("인증 서버에 연결하지 못했습니다. 잠시 후 대화에서 다시 시도해 주세요."
                    + (errorId != null ? " (오류 ID: " + esc(errorId) + ")" : ""));
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(asAuthorizeUri)
                .header(HttpHeaders.SET_COOKIE, start.browserCookie()).build();
    }

    @GetMapping(value = "/callback", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> callback(@RequestParam(value = "code", required = false) String code,
                                           @RequestParam(value = "state", required = false) String state,
                                           @RequestParam(value = "error", required = false) String error,
                                           HttpServletRequest request) {
        if (error != null && !error.isBlank()) {
            return html("인증이 취소되었거나 실패했습니다: " + esc(error));
        }
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            return html("잘못된 콜백 요청입니다.");
        }
        try {
            String alias = oauthService.completeCallback(state, code, cookiesOf(request));
            return html("<b>" + esc(alias) + "</b> 계정 연결이 완료되었습니다. 이 창을 닫고 대화로 돌아가세요.");
        } catch (Exception e) {
            // 원문은 token endpoint 의 응답·내부 id 를 싣는다 — 화면에는 정해진 문장과 오류 ID 만, 원문은 로그에.
            String errorId = AgentExceptions.currentReferenceId();
            warnFailure("MCP OAuth callback 실패 [오류 ID: " + errorId + "]", e);
            return html("연결에 실패했습니다. 대화로 돌아가 다시 연결해 보시고, 같은 증상이 계속되면 관리자에게 문의해 주세요."
                    + (errorId != null ? " (오류 ID: " + esc(errorId) + ")" : ""));
        }
    }

    private static Map<String, String> cookiesOf(HttpServletRequest request) {
        Map<String, String> cookies = new HashMap<>();
        Cookie[] sent = request.getCookies();
        if (sent != null) {
            for (Cookie c : sent) {
                cookies.put(c.getName(), c.getValue());
            }
        }
        return cookies;
    }

    // 정해진 실패(McpClientException — 만료·변조된 ticket·state, 모르는 alias, AS 거절)는 문장이 곧 사유다. 그 밖(NPE·DB
    // 장애 등)은 문장이 비거나 원인을 말하지 않으니 class 와 stack 째 남긴다.
    private static void warnFailure(String what, Exception e) {
        if (e instanceof McpToolClient.McpClientException) {
            log.warn("{}: {}", what, e.getMessage());
        } else {
            log.warn(what, e);
        }
    }

    private ResponseEntity<String> html(String body) {
        String page = "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>quvi 계정 연결</title></head>"
                + "<body style=\"font-family:sans-serif;max-width:520px;margin:64px auto;padding:0 16px;line-height:1.6\">"
                + "<p>" + body + "</p></body></html>";
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(page);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
