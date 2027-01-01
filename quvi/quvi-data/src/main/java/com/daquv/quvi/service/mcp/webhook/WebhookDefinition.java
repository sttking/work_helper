package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Webhook 하나의 정의 — MCP Server Version 에 실려 승인을 거친다. 보내는 방식은 POST 고정이다.
 *
 * <p>invariant: 비밀 헤더의 값은 여기 없다. {@link #normalized()} 가 지우므로 MCP Server Version·승인 화면·Resources
 * Version 어디에도 실리지 않는다 — 값은 {@link WebhookSecretStore} 에만 산다.
 */
public record WebhookDefinition(String name, String description, String url, List<Header> headers,
                                String bodyTemplate) {

    /** {@code secret} 이면 {@code value} 는 언제나 null 이다. */
    public record Header(String name, String value, boolean secret) {}

    // endpoint column 의 길이다 — 행에 URL 이 그대로 옮겨진다.
    private static final int URL_MAX = RemoteMcpServer.MAX_ENDPOINT;
    private static final int NAME_MAX = 200;
    // RFC 9110 의 token.
    private static final Pattern HEADER_NAME = Pattern.compile("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,100}$");
    // java.net.http 가 스스로 정하는 헤더 — 넘기면 보낼 때 예외가 난다.
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade");

    /** 사람이 보낸 정의를 저장할 꼴로 — 다듬고, 비밀 값을 지우고, 틀리면 {@link BusinessException}(INVALID_INPUT). */
    public WebhookDefinition normalized() {
        String n = required(name, "이름");
        if (n.length() > NAME_MAX) throw invalid("이름은 " + NAME_MAX + "자까지입니다");
        String d = required(description, "설명");
        String u = requireHttpsUrl(required(url, "URL"));
        List<Header> hs = normalizedHeaders(headers);
        String body = required(bodyTemplate, "본문 템플릿");
        WebhookTemplate.requireValid(body);
        return new WebhookDefinition(n, d, u, hs, body);
    }

    public List<Header> headersOrEmpty() {
        return headers == null ? List.of() : headers;
    }

    public List<String> secretHeaderNames() {
        return headersOrEmpty().stream().filter(Header::secret).map(Header::name).toList();
    }

    private static String requireHttpsUrl(String raw) {
        if (raw.length() > URL_MAX) throw invalid("URL 은 " + URL_MAX + "자까지입니다");
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            throw invalid("URL 을 읽지 못했습니다: " + raw);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw invalid("Webhook URL 은 https 만 받습니다: " + raw);
        if (uri.getHost() == null || uri.getHost().isBlank()) throw invalid("URL 에 host 가 없습니다: " + raw);
        // 사용자 정보는 URL 째로 화면·이력에 남는다 — 자격증명은 비밀 헤더로 싣는다.
        if (uri.getUserInfo() != null) throw invalid("URL 에 사용자 정보를 넣지 않습니다. 비밀 헤더로 싣습니다");
        return raw;
    }

    private static List<Header> normalizedHeaders(List<Header> raw) {
        List<Header> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Header h : raw == null ? List.<Header>of() : raw) {
            if (h == null || (isBlank(h.name()) && isBlank(h.value()))) continue;
            String name = required(h.name(), "헤더 이름");
            if (!HEADER_NAME.matcher(name).matches()) throw invalid("헤더 이름에 쓸 수 없는 글자가 있습니다: " + name);
            String key = name.toLowerCase(Locale.ROOT);
            if (RESTRICTED.contains(key)) throw invalid("이 헤더는 보낼 때 정해집니다: " + name);
            if (!seen.add(key)) throw invalid("같은 헤더가 두 번 있습니다: " + name);
            if (h.secret()) {
                out.add(new Header(name, null, true));
                continue;
            }
            // 자격증명 헤더를 비밀로 두지 않으면 그 값이 MCP Server Version 과 승인 화면에 그대로 선다.
            if (AuditLogService.isCredentialHeader(name)) {
                throw invalid("'" + name + "' 헤더는 비밀로 둡니다. 아니면 값이 MCP Server Version 과 승인 화면에 그대로 보입니다");
            }
            String value = h.value() == null ? "" : h.value().trim();
            if (value.isEmpty()) throw invalid("헤더 값이 비었습니다: " + name);
            if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) throw invalid("헤더 값에 줄바꿈을 넣지 않습니다: " + name);
            out.add(new Header(name, value, false));
        }
        return List.copyOf(out);
    }

    private static String required(String value, String label) {
        if (isBlank(value)) throw invalid(label + " 칸이 비었습니다");
        return value.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
