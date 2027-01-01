package com.daquv.quvi.service.notification;

import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookTemplate;
import com.daquv.quvi.service.mcp.webhook.WebhookVariables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Webhook 통로 — 받는 곳은 등록된 Webhook 의 Alias 이고, 보내는 것은 {@link WebhookSender} 가 한다(승인된 URL 말고는 나가지
 * 않는다). 근거 표는 {@code {{rows.json}}}, 제목·글은 {@code {{notification.subject}}}·{@code {{notification.text}}} 로 싣는다.
 * 부른 쪽이 사건을 넘기면(MCP Event) 그 이름·구독 id·사건 시각이 {@code {{event.name}}}·{@code {{subscription.id}}}·
 * {@code {{fired_at}}} 이고, 없으면 {@code notification}·빈 값·보낸 시각이다.
 */
@Component
public class WebhookChannel implements NotificationChannel {

    public static final String ID = "webhook";
    static final String EVENT_NAME = "notification";

    private final WebhookSender webhookSender;
    private final Clock clock;

    @Autowired
    public WebhookChannel(WebhookSender webhookSender) {
        this(webhookSender, Clock.systemUTC());
    }

    WebhookChannel(WebhookSender webhookSender, Clock clock) {
        this.webhookSender = webhookSender;
        this.clock = clock;
    }

    @Override
    public String id() {
        return ID;
    }

    /** 통로 자체는 늘 선다 — 보낼 수 있는지는 Alias 마다라 보낼 때 {@link WebhookSender} 가 가린다. */
    @Override
    public String notReady() {
        return null;
    }

    @Override
    public int maxRows() {
        return WebhookTemplate.MAX_ROWS;
    }

    @Override
    public void send(NotificationMessage message) {
        if (message.recipients() == null || message.recipients().isEmpty()) {
            throw new IllegalArgumentException("no Webhook alias");
        }
        NotificationContent.Event event = message.event();
        WebhookVariables vars = new WebhookVariables(
                event == null || event.name() == null ? EVENT_NAME : event.name(),
                event == null ? null : event.subscriptionId(),
                event == null || event.firedAt() == null ? clock.instant() : event.firedAt(),
                message.evidence().rows().size(), rowsOf(message.evidence()), message.subject(), textWithNotes(message));
        // Alias 가 여럿이면 하나라도 실패한 순간 멈춘다 — 앞의 것은 이미 나갔다. 받는 곳 하나가 Alias 하나라 보통 한 번이다.
        for (String alias : message.recipients()) {
            WebhookSendResult result = webhookSender.send(alias, vars, message.actor());
            if (!result.ok()) {
                throw new IllegalStateException(result.error() == null ? "Webhook send failed" : result.error());
            }
        }
    }

    // 표를 따로 실을 자리가 없어 보류 건수와 끊김은 글 뒤에 한 줄씩 붙인다. 글은 메일 서식 태그를 걷어 싣는다 — 받는 쪽은 HTML 로
    // 그리지 않아 태그가 글자로 보인다.
    static String textWithNotes(NotificationMessage message) {
        StringBuilder out = new StringBuilder(message.text() == null ? "" : NotificationMailText.plain(message.text()));
        NotificationFrameText frame = message.frame();
        if (message.held() != null && !message.held().rows().isEmpty()) {
            StringBuilder line = new StringBuilder(message.held().title() == null ? "" : message.held().title()).append(": ");
            List<Object[]> rows = message.held().rows();
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) line.append(", ");
                line.append(frame.heldCountInline(rows.get(i)[0], rows.get(i)[1]));
            }
            appendLine(out, line);
        }
        if (message.evidence().truncated()) {
            appendLine(out, frame.truncatedNote(message.evidence().rows().size()));
        }
        return out.isEmpty() ? null : out.toString();
    }

    private static void appendLine(StringBuilder out, CharSequence line) {
        if (!out.isEmpty()) out.append("\n\n");
        out.append(line);
    }

    // 같은 이름의 열이 겹치면 뒤의 것에 번호를 붙여 값이 덮이지 않게 한다.
    private static List<Map<String, Object>> rowsOf(NotificationMessage.Table table) {
        List<String> keys = new ArrayList<>();
        for (String column : table.columns()) {
            String key = column;
            for (int n = 2; keys.contains(key); n++) {
                key = column + "_" + n;
            }
            keys.add(key);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object[] row : table.rows()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < keys.size(); i++) {
                map.put(keys.get(i), i < row.length ? row[i] : null);
            }
            out.add(map);
        }
        return out;
    }
}
