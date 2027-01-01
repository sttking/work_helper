package com.daquv.quvi.service.notification;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.function.Supplier;

/**
 * 메일 통로 — 글과 표를 HTML 로 만들어 SMTP 릴레이 하나로 보낸다. 릴레이 설정은 보낼 때마다 {@link NotificationMailSettings} 에서
 * 읽는다(화면에서 저장한 값, 없으면 env).
 *
 * <p>Spring Boot 의 {@code spring.mail.*} 자동 구성을 안 쓰는 이유: 그 키는 배포 env 어휘({@code QUVI_*}) 밖이고, 다른 기능이
 * 같은 bean 을 집어 쓰기 시작하면 이 기능을 걷을 때 함께 뽑혀 나간다.
 */
@Component
public class MailNotificationChannel implements NotificationChannel {

    public static final String ID = "mail";

    private final Supplier<NotificationMailRelay> relay;
    private final String accent;
    private final String brandName;

    @Autowired
    public MailNotificationChannel(NotificationMailSettings settings,
                                   @Value("${quvi.notification.mail.accent-color:#1785ff}") String accent,
                                   @Value("${quvi.notification.mail.brand-name:QUVI}") String brandName) {
        this(settings::current, accent, brandName);
    }

    public MailNotificationChannel(Supplier<NotificationMailRelay> relay, String accent) {
        this(relay, accent, null);
    }

    /**
     * @param relay     부를 때마다 지금 쓸 설정. 못 읽으면 {@link IllegalStateException} 에 사유를 싣는다
     * @param accent    응답 버튼 색. {@code #RRGGBB} 가 아니면 기본색
     * @param brandName 링크 안내 글의 서비스 이름. 비면 {@code QUVI}
     */
    public MailNotificationChannel(Supplier<NotificationMailRelay> relay, String accent, String brandName) {
        this.relay = relay;
        this.accent = accent;
        this.brandName = brandName;
    }

    @Override
    public String id() {
        return ID;
    }

    /** 메일 통로를 쓸 수 없는 까닭 — 화면은 이 이름을 언어별 문장으로 바꾸고, 거절 기록과 예외는 {@link #reason()} 을 싣는다. */
    public enum NotReady {
        OFF("mail notification is turned off in this deployment"),
        NO_HOST("the SMTP host is not set"),
        NO_FROM("the from address is not set"),
        // 저장된 설정을 못 읽음 — notReady() 는 이 문장 대신 읽다 난 예외의 메시지(무엇을 다시 넣을지)를 싣는다.
        SETTINGS_UNREADABLE("the saved mail settings cannot be read");

        private final String reason;

        NotReady(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    @Override
    public String notReady() {
        try {
            NotReady code = notReadyCode(relay.get());
            return code == null ? null : code.reason();
        } catch (RuntimeException e) {
            return e.getMessage();
        }
    }

    /** 쓸 수 있으면 {@code null}. 설정을 못 읽은 경우({@link NotReady#SETTINGS_UNREADABLE})는 부른 쪽이 가린다. */
    static NotReady notReadyCode(NotificationMailRelay r) {
        if (!r.enabled()) return NotReady.OFF;
        return unusable(r);
    }

    private static NotReady unusable(NotificationMailRelay r) {
        if (r.host() == null || r.host().isBlank()) return NotReady.NO_HOST;
        if (r.from() == null || r.from().isBlank()) return NotReady.NO_FROM;
        return null;
    }

    // 설정을 못 읽으면 허용 도메인도 모른다 — 모르는 채 보내면 잠금이 풀린 것과 같다.
    @Override
    public String notAllowed(List<String> targets) {
        try {
            return NotificationMailDomains.outside(relay.get().allowedDomains(), targets);
        } catch (RuntimeException e) {
            return e.getMessage();
        }
    }

    /**
     * 저장하지 않은 설정으로 정해진 시험 글 한 통을 보낸다 — 켜기 전에 확인하는 자리라 꺼져 있어도 보낸다. 데이터를 싣지 않아
     * 허용 도메인을 걸지 않는다.
     *
     * @throws IllegalStateException host·from 이 없음
     */
    public static void sendTrial(NotificationMailRelay r, String to) throws MessagingException {
        NotReady unusable = unusable(r);
        if (unusable != null) {
            throw new IllegalStateException(unusable.reason());
        }
        deliver(r, new NotificationMessage(List.of(to), TRIAL_SUBJECT, TRIAL_TEXT, null, null), null, null);
    }

    static final String TRIAL_SUBJECT = "[QUVI] Notification mail test";
    static final String TRIAL_TEXT = "This is a test mail to check the Notification mail channel settings. "
            + "QUVI 알림 메일 통로 설정을 확인하는 시험 메일입니다.";

    /** 주소가 하나라도 틀리면 한 통도 보내지 않는다 — 일부만 받은 발송은 누가 못 받았는지 안 보인다. */
    @Override
    public void send(NotificationMessage message) throws MessagingException {
        NotificationMailRelay r = relay.get();
        NotReady notReady = notReadyCode(r);
        if (notReady != null) {
            throw new IllegalStateException(notReady.reason());
        }
        deliver(r, message, accent, brandName);
    }

    private static void deliver(NotificationMailRelay r, NotificationMessage message, String accent,
                                String brandName) throws MessagingException {
        InternetAddress[] to = parse(message.recipients());
        JavaMailSenderImpl sender = sender(r);
        MimeMessage mime = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mime, StandardCharsets.UTF_8.name());
        helper.setFrom(r.from());
        helper.setTo(to);
        if (message.cc() != null && !message.cc().isEmpty()) helper.setCc(parse(message.cc()));
        if (message.bcc() != null && !message.bcc().isEmpty()) helper.setBcc(parse(message.bcc()));
        helper.setSubject(message.subject());
        helper.setText(html(message, accent, brandName), true);
        sender.send(mime);
    }

    static String html(NotificationMessage message, String accent, String brandName) {
        // 시험 글은 근거 표가 없다 — tables() 는 근거가 있다고 본다.
        return NotificationMailHtml.render(message.text(), message.evidence() == null ? List.of() : message.tables(),
                message.response(), message.downloads(), accent, brandName, message.mailStyle(), message.frame());
    }

    private static JavaMailSenderImpl sender(NotificationMailRelay r) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(r.host());
        sender.setPort(r.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties props = sender.getJavaMailProperties();
        if (r.username() != null && !r.username().isBlank()) {
            sender.setUsername(r.username());
            sender.setPassword(r.password());
            props.put("mail.smtp.auth", "true");
        }
        props.put("mail.smtp.starttls.enable", String.valueOf(r.starttls()));
        // enable 만으로는 릴레이가 STARTTLS 를 안 내주면 평문으로 내려가 로그인 비밀번호까지 평문으로 나간다.
        props.put("mail.smtp.starttls.required", String.valueOf(r.starttls()));
        // 릴레이가 응답하지 않을 때 호출한 스레드가 무기한 묶이지 않게.
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "30000");
        props.put("mail.smtp.writetimeout", "30000");
        return sender;
    }

    static InternetAddress[] parse(List<String> recipients) throws AddressException {
        if (recipients == null || recipients.isEmpty()) {
            throw new AddressException("no recipients");
        }
        InternetAddress[] out = new InternetAddress[recipients.size()];
        for (int i = 0; i < recipients.size(); i++) {
            out[i] = new InternetAddress(recipients.get(i), true);
        }
        return out;
    }
}
