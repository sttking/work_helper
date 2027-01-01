package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestResult;
import com.daquv.quvi.dto.notification.NotificationMailView;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Notifications 화면의 메일 통로(SMTP) — 배포 전체 한 벌이라 System Admin 이 누른다. 비밀번호는 카드에서 사람이 넣고, 읽기는 그 출처만
 * 싣는다.
 *
 * <p>허용 도메인은 이 영역의 칸이 아니라 {@link NotificationAllowedDomainsSettingArea} 다 — 여기 저장은 지금 값을 잇는다.
 * 시험 발송({@code send})은 화면의 [시험 발송]처럼 지금 값 위에 준 칸을 얹은 설정으로 한 통을 실제로 보내고, 아무것도 저장하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class NotificationMailSettingArea implements SettingArea {

    static final String NAME = "notificationMail";
    static final String PASSWORD = "password";
    static final String TO = "to";
    private static final String RETYPE = "changing host, port or username requires the password typed again: pass "
            + "password as {\"secret\": true}. Nothing was changed.";

    private final NotificationSettingsService service;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.QU_FEED;
    }

    @Override
    public String summary() {
        return "The deployment's mail channel for Notifications (SMTP relay, login, sender), shared by every Universe";
    }

    @Override
    public String screen() {
        return "Notifications screen";
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET, SettingEdit.DELETE, SettingEdit.SEND);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("enabled", "boolean").note("the mail channel is off by default"),
                SettingField.of("host", "string").note("the SMTP relay host"),
                SettingField.of("port", "integer").note("1 to 65535; 25 when empty"),
                SettingField.of("starttls", "boolean")
                        .note("when on, mail is never sent in plain text: a relay without STARTTLS is refused"),
                SettingField.of("username", "string").note("the SMTP login; empty sends without login and drops a "
                        + "saved password"),
                SettingField.secret(PASSWORD).note("left out, the password in use is kept — only while host, port and "
                        + "username stay as they are"),
                SettingField.of("from", "string").note("the sender address"),
                SettingField.of(TO, "string").note("send only, required there: the one address the trial mail goes "
                        + "to. The allowed mail domains do not apply to it"));
    }

    @Override
    public Object read(SettingScope scope) {
        NotificationSettingsView v = service.view(scope.userId());
        NotificationMailView m = v.mail();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", m.source());
        out.put("enabled", m.enabled());
        out.put("host", m.host());
        out.put("port", m.port());
        out.put("starttls", m.starttls());
        out.put("username", m.username());
        // 값이 아니라 출처만 — screen(화면에서 넣은 것)·env·null(없음).
        out.put("passwordFrom", m.passwordFrom());
        out.put("from", m.from());
        out.put("allowedDomains", m.allowedDomains());
        if (m.updatedBy() != null) {
            out.put("updatedBy", m.updatedBy());
            out.put("updatedAt", String.valueOf(m.updatedAt()));
        }
        if (v.mailNotReady() != null) {
            out.put("mailNotReady", v.mailNotReady());
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NotificationMailView m = service.view(scope.userId()).mail();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (!"screen".equals(m.source())) {
                throw SettingRefusal.invalid("No SMTP settings are saved on the screen — the mail channel already "
                        + "stands on the deployment's env values. Nothing was changed.");
            }
            if (!edit.values().isEmpty()) {
                throw SettingRefusal.invalid("delete takes no values; it clears the saved SMTP settings.");
            }
            NotificationAreaValues.change(changes, "source", Said.of("item.notificationMail.source"),
                    CardValue.code("notificationMail.source", "screen"),
                    CardValue.code("notificationMail.source", "env"));
            return SettingPlan.of(channel(), changes).effect(Said.of("effect.notificationMail.delete"));
        }
        boolean send = SettingEdit.SEND.equals(edit.op());
        String to = send ? trialAddress(edit) : null;
        if (!send && edit.has(TO)) {
            throw SettingRefusal.invalid("to is only for op send, the trial mail.");
        }
        NotificationMailRequest next = merged(m, edit, null);
        NotificationAreaValues.change(changes, "enabled", m.enabled(), next.enabled());
        NotificationAreaValues.change(changes, "host", m.host(), next.host());
        NotificationAreaValues.change(changes, "port", m.port(), next.port());
        NotificationAreaValues.change(changes, "starttls", m.starttls(), next.starttls());
        NotificationAreaValues.change(changes, "username", m.username(), next.username());
        NotificationAreaValues.change(changes, "from", Said.of("item.notificationMail.from"), m.from(), next.from());
        // 비밀번호를 다시 넣지 않고 그 비밀번호가 가던 곳을 옮기면 저장이 거절한다. 보이는 값이 그 비밀번호의 곳일 때만 미리 거절한다
        // — 화면에서 저장한 SMTP 가 env 의 비밀번호를 쓰는 경우는 service 가 가린다.
        boolean viewIsTarget = "env".equals(m.source()) || "screen".equals(m.passwordFrom());
        boolean moved = !same(m.host(), next.host(), true) || m.port() != next.port()
                || !same(m.username(), next.username(), false);
        if (viewIsTarget && moved && !blank(next.username()) && !edit.has(PASSWORD)) {
            throw SettingRefusal.missing(RETYPE);
        }
        if (send) {
            if (blank(next.host())) {
                throw SettingRefusal.invalid("No SMTP relay host is set, so there is nowhere to send the trial mail "
                        + "through: pass host.");
            }
            boolean tried = !changes.isEmpty() || edit.has(PASSWORD);
            changes.add(0, ConfirmRequiredData.Change.named(TO, Said.of("item.notificationMail.to"), null, to));
            return SettingPlan.of(to, changes).effect(Said.all(
                    Said.of("effect.notificationMail.send", "to", to, "host", next.host(),
                            "port", next.port()),
                    Said.of(tried ? "effect.notificationMail.sendTried" : "effect.notificationMail.sendAsIs"),
                    Said.of("effect.notificationMail.sendNotCounted")));
        }
        return SettingPlan.of(channel(), changes).effect(Said.of("effect.notificationMail.set"));
    }

    private static Said channel() {
        return Said.of("target.notificationMail");
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        if (SettingEdit.SEND.equals(edit.op())) {
            return sendTrial(scope, edit, secrets.get(PASSWORD));
        }
        if (SettingEdit.DELETE.equals(edit.op())) {
            service.clearMail(scope.userId());
        } else {
            NotificationMailView m = service.view(scope.userId()).mail();
            service.saveMail(scope.userId(), merged(m, edit, secrets.get(PASSWORD)));
        }
        return read(scope);
    }

    // 화면의 [시험 발송]과 같은 요청 — 입력 중인 칸(여기서는 지금 값 위에 준 칸)과 받을 주소. 비밀번호가 비면 service 가 지금 쓰는 것을 쓴다.
    private Object sendTrial(SettingScope scope, SettingEdit edit, String password) {
        String to = trialAddress(edit);
        NotificationMailRequest relay = merged(service.view(scope.userId()).mail(), edit, password);
        NotificationMailTestResult result = service.testMail(new NotificationMailTestRequest(relay.enabled(),
                relay.host(), relay.port(), relay.username(), relay.password(), relay.starttls(), relay.from(), null,
                to));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(TO, to);
        out.put("sent", result.sent());
        if (!result.sent()) {
            out.put("failure", "The relay did not take the trial mail: " + result.error());
        }
        return out;
    }

    private static String trialAddress(SettingEdit edit) {
        String to = NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, TO));
        if (to == null) {
            throw SettingRefusal.missing("to is required for send: the one address the trial mail goes to.");
        }
        try {
            new InternetAddress(to, true);
        } catch (AddressException e) {
            throw SettingRefusal.invalid("to is not an email address: " + to);
        }
        return to;
    }

    // 주지 않은 칸은 지금 보이는 값을 잇는다. 비밀번호가 비면 지금 쓰는 비밀번호, 허용 도메인은 null 이라 지금 값 그대로다.
    private static NotificationMailRequest merged(NotificationMailView m, SettingEdit edit, String password) {
        Boolean enabled = edit.has("enabled") ? NotificationAreaValues.bool(edit, "enabled") : null;
        Boolean starttls = edit.has("starttls") ? NotificationAreaValues.bool(edit, "starttls") : null;
        Long port = edit.has("port") ? NotificationAreaValues.number(edit, "port") : null;
        if (port != null && (port < 1 || port > 65535)) {
            throw SettingRefusal.invalid("port is between 1 and 65535.");
        }
        String host = edit.has("host") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "host"))
                : m.host();
        String username = edit.has("username")
                ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "username")) : m.username();
        String from = edit.has("from") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "from"))
                : m.from();
        return new NotificationMailRequest(enabled == null ? m.enabled() : enabled, host,
                port == null ? (edit.has("port") ? 25 : m.port()) : port.intValue(), username,
                password == null ? "" : password, starttls == null ? m.starttls() : starttls, from, null);
    }

    private static boolean same(String a, String b, boolean ignoreCase) {
        String x = blank(a) ? "" : a.strip();
        String y = blank(b) ? "" : b.strip();
        return ignoreCase ? x.equalsIgnoreCase(y) : x.equals(y);
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }
}
