package com.daquv.quviagent.mcp.oauth;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.OAuthClientUnnamed;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.words.Words;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * MCP 서버 동의의 브라우저 쪽 — 동의 주소(사람은 그 주소의 표에서만 온다, 브라우저의 로그인에서 오지 않는다), 인가 서버에서 돌아오는
 * callback, 인가 서버가 읽는 이 quring 의 Client ID Metadata Document. 앞의 둘은 브라우저 탭에서 바로 열리므로 안내 HTML 로 끝낸다.
 */
@Slf4j
@RestController
@ConditionalOnExpression("!'${quvi.agent.issuer.url:}'.isBlank()")
class McpOAuthController {

    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    private final McpOAuthService oauth;

    McpOAuthController(McpOAuthService oauth) {
        this.oauth = oauth;
    }

    @GetMapping(value = McpOAuthService.AUTHORIZE_PATH)
    ResponseEntity<String> authorize(@RequestParam(value = "ticket", required = false) String ticket,
                                     HttpServletRequest request) {
        // 사람은 표로만 운반한다 — 표가 없거나 풀리지 않으면 거절한다. 브라우저에 우연히 있는 로그인이 grant 의 주인이 되면 안 된다.
        if (ticket == null || ticket.isBlank()) {
            log.warn("MCP OAuth authorize: ticket 없음 — 거부");
            return html(Words.say("oauth.invalid"));
        }
        McpOAuthService.Consent consent;
        try {
            consent = oauth.resolveTicket(ticket);
        } catch (Exception e) {
            return openedAgain(ticket, request, e);
        }
        McpOAuthService.AuthorizationStart start;
        URI asAuthorizeUri;
        try {
            start = oauth.startAuthorization(consent);
            asAuthorizeUri = URI.create(start.authorizeUrl());
        } catch (PcRouteUnavailable e) {
            warnFailure("MCP OAuth authorize: PC 를 거쳐 닿지 못함 (server=" + consent.server() + ")", e);
            return html(viaPcUnreached(e));
        } catch (OAuthClientUnnamed e) {
            warnFailure("MCP OAuth authorize: 등록이 client 를 대지 않음 (server=" + consent.server() + ")", e);
            return html(esc(e.getMessage()));
        } catch (Exception e) {
            String errorId = errorId();
            warnFailure("MCP OAuth authorize: 인증 서버 연결 실패 [오류 ID: " + errorId + "] (server=" + consent.server()
                    + ")", e);
            return html(Words.say("oauth.unreachable", "id", esc(errorId)));
        }
        return redirect(asAuthorizeUri, start);
    }

    private ResponseEntity<String> openedAgain(String ticket, HttpServletRequest request, Exception why) {
        try {
            Optional<McpOAuthService.AuthorizationStart> open = oauth.resume(ticket, cookiesOf(request));
            if (open.isPresent()) {
                log.info("MCP OAuth authorize: 끝나지 않은 동의를 같은 브라우저가 다시 열어 이어 간다");
                return redirect(URI.create(open.get().authorizeUrl()), open.get());
            }
        } catch (PcRouteUnavailable e) {
            warnFailure("MCP OAuth authorize: PC 를 거쳐 닿지 못함", e);
            return html(viaPcUnreached(e));
        } catch (Exception e) {
            warnFailure("MCP OAuth authorize: 다시 연 동의를 잇지 못함", e);
        }
        warnFailure("MCP OAuth authorize: ticket 해석 실패", why);
        return html(Words.say("oauth.expired"));
    }

    private static ResponseEntity<String> redirect(URI to, McpOAuthService.AuthorizationStart start) {
        if (start.personal()) {
            return leaving(to, start);
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(to)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, start.browserCookie()).build();
    }

    // 누구나 등록할 수 있는 주소라, 이 제품의 주소로 된 링크가 곧바로 아무 곳으로나 보내지 않게 한다.
    private static ResponseEntity<String> leaving(URI to, McpOAuthService.AuthorizationStart start) {
        if (to.getHost() == null || !"https".equalsIgnoreCase(to.getScheme()) && !"http".equalsIgnoreCase(to.getScheme())) {
            return html(Words.say("oauth.invalid"));
        }
        ResponseEntity<String> page = html(Words.say("oauth.leaving", "host", esc(to.getHost()), "link", esc(to.toString())));
        return ResponseEntity.status(page.getStatusCode()).headers(page.getHeaders())
                .header(HttpHeaders.SET_COOKIE, start.browserCookie()).header("Referrer-Policy", "no-referrer")
                .body(page.getBody());
    }

    @GetMapping(value = McpOAuthService.CALLBACK_PATH)
    ResponseEntity<String> callback(@RequestParam(value = "code", required = false) String code,
                                    @RequestParam(value = "state", required = false) String state,
                                    @RequestParam(value = "error", required = false) String error,
                                    HttpServletRequest request) {
        if (error != null && !error.isBlank()) {
            return html(Words.say("oauth.cancelled", "error", esc(error)));
        }
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            return html(Words.say("oauth.badCallback"));
        }
        try {
            String server = oauth.completeCallback(state, code, cookiesOf(request));
            return html(Words.say("oauth.connected", "server", esc(server)));
        } catch (PcRouteUnavailable e) {
            warnFailure("MCP OAuth callback: PC 를 거쳐 닿지 못함", e);
            return html(viaPcUnreached(e));
        } catch (Exception e) {
            // 원문은 token 엔드포인트의 응답·내부 id 를 싣는다 — 화면에는 정해진 문장과 오류 ID 만, 원문은 로그에.
            String errorId = errorId();
            warnFailure("MCP OAuth callback 실패 [오류 ID: " + errorId + "]", e);
            return html(Words.say("oauth.failed", "id", esc(errorId)));
        }
    }

    @GetMapping(value = McpOAuthService.CLIENT_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> client() {
        return ResponseEntity.ok(oauth.clientMetadata());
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

    // 정해진 실패(만료·변조된 표·state, 인가 서버 거절)는 문장이 곧 사유다. 그 밖은 문장이 원인을 말하지 않으니 stack 째 남긴다.
    private static void warnFailure(String what, Exception e) {
        if (e instanceof McpClientException) {
            log.warn("{}: {}", what, e.getMessage());
        } else {
            log.warn(what, e);
        }
    }

    private static String viaPcUnreached(PcRouteUnavailable e) {
        return Words.say("oauth.pcUnreached", "why", esc(e.getMessage()));
    }

    private static String errorId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static ResponseEntity<String> html(String body) {
        String page = "<!doctype html><html lang=\"" + Words.language() + "\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + Words.say("oauth.pageTitle") + "</title></head>"
                + "<body style=\"font-family:sans-serif;max-width:520px;margin:64px auto;padding:0 16px;line-height:1.6\">"
                + "<p>" + body + "</p></body></html>";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(HTML).body(page);
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
