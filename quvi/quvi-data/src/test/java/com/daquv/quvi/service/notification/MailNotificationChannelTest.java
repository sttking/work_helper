package com.daquv.quvi.service.notification;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 알림 메일은 SMTP 로 받는 사람 전원에게 가거나 아무에게도 안 가고, 값은 HTML 로 해석되지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>꺼져 있거나 host·from 이 없으면 보낼 수 없다고 말하고, 보내려 해도 거절한다. 그 까닭은 화면이 언어별 문장으로 바꿀 코드로도 나온다.</li>
 *   <li>받는 주소가 하나라도 틀리면 한 통도 나가지 않는다.</li>
 *   <li>글과 표의 값은 escape 되고, 행 상한에서 끊겼으면 그렇다고 적는다. 글은 허용한 서식 태그·style 만 태그로 실리고 나머지는 글자다.</li>
 *   <li>응답 링크가 있는 알림은 표 위에 응답 카드를 한 번 싣고, 없는 알림은 싣지 않는다. 기록을 받지 않는 알림은 다음 알림에 반영된다고 말하지 않는다. 버튼은 배포 색을 따르고, 색 모양이 아닌 값은 버린다.</li>
 *   <li>참조(Cc)는 헤더에 실려 받는 사람에게 보이고, 숨은 참조(Bcc)는 받지만 헤더에 없다. 그 주소가 하나라도 틀리면 받는 사람에게도 안 간다.</li>
 *   <li>알림은 이름으로 고른 통로에만 가고, 없는 통로는 거절된다.</li>
 *   <li>STARTTLS 를 켠 통로는 릴레이가 STARTTLS 를 내주지 않으면 평문으로 보내지 않고 거절한다.</li>
 *   <li>시험 발송은 꺼진 통로 설정으로도 적은 주소 하나에 정해진 글만 보내고, host·from 이 없으면 보내지 않는다.</li>
 *   <li>통로는 허용 도메인 밖 주소를 밖으로 판정하고, 시험 발송에는 허용 도메인을 걸지 않는다.</li>
 * </ul>
 */
class MailNotificationChannelTest {

    @RegisterExtension
    static final GreenMailExtension SMTP = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

    private static MailNotificationChannel channel(boolean enabled, String host, String from) {
        return channel(enabled, host, from, null);
    }

    private static MailNotificationChannel channel(boolean enabled, String host, String from, String accent) {
        NotificationMailRelay relay = relay(enabled, host, from);
        return new MailNotificationChannel(() -> relay, accent);
    }

    private static NotificationMailRelay relay(boolean enabled, String host, String from) {
        return new NotificationMailRelay(enabled, host, SMTP.getSmtp().getPort(), "", "", false, from);
    }

    private static NotificationMessage message(List<String> to, Object[]... rows) {
        return new NotificationMessage(to, "[QUVI] 점검", null, new NotificationMessage.Table("월별 매출",
                List.of("월", "금액"), List.of(false, true), Arrays.asList(rows), false), null);
    }

    @Test
    void offOrWithoutHostOrFromItSaysSoAndRefusesToSend() {
        assertThat(channel(false, "localhost", "q@example.com").notReady()).contains("turned off");
        assertThat(channel(true, "", "q@example.com").notReady()).contains("host");
        assertThat(channel(true, "localhost", "").notReady()).contains("from");
        assertThat(channel(true, "localhost", "q@example.com").notReady()).isNull();

        assertThat(MailNotificationChannel.notReadyCode(relay(false, "localhost", "q@example.com")))
                .isEqualTo(MailNotificationChannel.NotReady.OFF);
        assertThat(MailNotificationChannel.notReadyCode(relay(true, " ", "q@example.com")))
                .isEqualTo(MailNotificationChannel.NotReady.NO_HOST);
        assertThat(MailNotificationChannel.notReadyCode(relay(true, "localhost", null)))
                .isEqualTo(MailNotificationChannel.NotReady.NO_FROM);
        assertThat(MailNotificationChannel.notReadyCode(relay(true, "localhost", "q@example.com"))).isNull();

        assertThatThrownBy(() -> channel(false, "localhost", "q@example.com")
                .send(message(List.of("a@example.com"), new Object[]{"2026-09", 1200L})))
                .isInstanceOf(IllegalStateException.class);
        assertThat(SMTP.getReceivedMessages()).isEmpty();
    }

    @Test
    void ccIsShownInTheHeaderAndBccReceivesWithoutBeingShown() throws Exception {
        NotificationMessage m = message(List.of("to@example.com"), new Object[]{"2026-09", 1200L});
        NotificationMessage withCopies = new NotificationMessage(m.recipients(), m.subject(), m.text(), m.evidence(),
                m.held(), null, null, null, List.of("cc@example.com"), List.of("bcc@example.com"));

        channel(true, "localhost", "q@example.com").send(withCopies);

        MimeMessage[] received = SMTP.getReceivedMessages();
        // 받는 사람·참조·숨은 참조 한 명에 한 통씩 — 숨은 참조까지 받았다.
        assertThat(received).hasSize(3);
        MimeMessage any = received[0];
        assertThat(Arrays.toString(any.getHeader("To"))).contains("to@example.com");
        assertThat(Arrays.toString(any.getHeader("Cc"))).contains("cc@example.com");
        assertThat(any.getHeader("Bcc")).isNull();
    }

    @Test
    void aWrongCcOrBccAddressSendsNothingToAnyone() {
        NotificationMessage m = message(List.of("to@example.com"), new Object[]{"2026-09", 1200L});

        assertThatThrownBy(() -> channel(true, "localhost", "q@example.com").send(new NotificationMessage(m.recipients(),
                m.subject(), m.text(), m.evidence(), m.held(), null, null, null, null, List.of("not-an-address"))))
                .isInstanceOf(Exception.class);
        assertThat(SMTP.getReceivedMessages()).isEmpty();
    }

    @Test
    void withStarttlsOnItRefusesARelayThatOffersNoStarttls() {
        NotificationMailRelay relay = new NotificationMailRelay(true, "localhost", SMTP.getSmtp().getPort(),
                "", "", true, "q@example.com");
        MailNotificationChannel tls = new MailNotificationChannel(() -> relay, null);

        assertThatThrownBy(() -> tls.send(message(List.of("a@example.com"), new Object[]{"2026-09", 1200L})))
                .hasStackTraceContaining("STARTTLS is required");
        assertThat(SMTP.getReceivedMessages()).isEmpty();
    }

    @Test
    void oneBadAddressSendsNothingToAnyone() {
        assertThatThrownBy(() -> channel(true, "localhost", "q@example.com")
                .send(message(List.of("a@example.com", "not-an-address"), new Object[]{"2026-09", 1200L})))
                .isInstanceOf(Exception.class);

        assertThat(SMTP.getReceivedMessages()).isEmpty();
    }

    @Test
    void valuesAreEscapedAndACutTableSaysSo() throws Exception {
        NotificationMessage cut = new NotificationMessage(List.of("a@example.com", "b@example.com"), "[QUVI] 점검",
                "<img src=x onerror=1>agent</img> wrote\nthis", new NotificationMessage.Table("t", List.of("v"), List.of(false),
                        List.<Object[]>of(new Object[]{"<script>x</script>"}), true), null);

        channel(true, "localhost", "q@example.com").send(cut);

        MimeMessage[] received = SMTP.getReceivedMessages();
        assertThat(received).hasSize(2);
        String body = (String) received[0].getContent();
        assertThat(body).doesNotContain("<script>", "<img").contains("&lt;script&gt;", "앞 1행만 실었습니다.",
                "&lt;img src=x onerror=1&gt;agent&lt;/img&gt; wrote");
        assertThat(received[0].getSubject()).isEqualTo("[QUVI] 점검");
    }

    @Test
    void allowedFormattingInTheTextArrivesAsMarkupWhileTableValuesStayLiteral() throws Exception {
        NotificationMessage m = new NotificationMessage(List.of("a@example.com"), "[QUVI] 점검",
                "**긴급** <span style=\"color:#d00\">빨강</span> <script>x</script>",
                new NotificationMessage.Table("t", List.of("v"), List.of(false),
                        List.<Object[]>of(new Object[]{"**표 값** <b>x</b>"}), false), null);

        channel(true, "localhost", "q@example.com").send(m);

        String body = (String) SMTP.getReceivedMessages()[0].getContent();
        assertThat(body).contains("<strong>긴급</strong>", "<span style=\"color:#d00;\">빨강</span>", "&lt;script&gt;x&lt;/script&gt;",
                "<td style=\"border:1px solid #d0d7de;padding:4px 8px;white-space:pre-line\">**표 값** &lt;b&gt;x&lt;/b&gt;</td>")
                .doesNotContain("<script");
    }

    @Test
    void aResponseLinkIsCarriedOnlyWhenTheNotificationHasOne() throws Exception {
        String url = "https://quvi.example/notification-response?t=abc.def&x=<y>";
        NotificationMessage.Table table = new NotificationMessage.Table(null, List.of("v"), List.of(false),
                List.<Object[]>of(new Object[]{"1"}), false);
        NotificationMessage linked = new NotificationMessage(List.of("a@example.com"), "[QUVI] 점검", null, table, null,
                null, new NotificationContent.Response(url));

        channel(true, "localhost", "q@example.com").send(linked);
        channel(true, "localhost", "q@example.com").send(message(List.of("b@example.com"), new Object[]{"2026-09", 1L}));

        MimeMessage[] received = SMTP.getReceivedMessages();
        String linkedBody = (String) received[0].getContent();
        assertThat(linkedBody).contains("href=\"https://quvi.example/notification-response?t=abc.def&amp;x=&lt;y&gt;\"")
                .doesNotContain("다음 알림부터 반영됩니다");
        // 표가 길어도 열자마자 보이게 표 위에 한 번만 선다.
        assertThat(linkedBody.split("응답하기", -1)).hasSize(2);
        assertThat(linkedBody.indexOf("응답하기")).isLessThan(linkedBody.indexOf("<th"));
        assertThat((String) received[1].getContent()).doesNotContain("notification-response", "응답하기");
    }

    @Test
    void theResponseButtonTakesTheDeploymentColorAndAMalformedOneFallsBack() throws Exception {
        NotificationMessage.Table table = new NotificationMessage.Table(null, List.of("v"), List.of(false),
                List.<Object[]>of(new Object[]{"1"}), false);
        NotificationContent.Response response = new NotificationContent.Response("https://quvi.example/r");

        channel(true, "localhost", "q@example.com", "#0A7E3D").send(
                new NotificationMessage(List.of("a@example.com"), "s", null, table, null, null, response));
        channel(true, "localhost", "q@example.com", "red;\"><script>x</script>").send(
                new NotificationMessage(List.of("b@example.com"), "s", null, table, null, null, response));

        MimeMessage[] received = SMTP.getReceivedMessages();
        assertThat((String) received[0].getContent()).contains("bgcolor=\"#0A7E3D\"");
        // 배포 값은 style 속성에 들어간다 — 색 모양이 아니면 버리고 기본색으로 그린다.
        assertThat((String) received[1].getContent()).contains("bgcolor=\"#1785ff\"").doesNotContain("<script>");
    }

    @Test
    void downloadLinksGoAsLinksNeverAsAttachedFiles() throws Exception {
        NotificationMessage withLinks = new NotificationMessage(List.of("a@example.com"), "[QUVI] 점검", null,
                new NotificationMessage.Table(null, List.of("v"), List.of(false), List.<Object[]>of(new Object[]{"1"}),
                        false), null, null, null,
                new NotificationContent.Downloads("https://q/files/rows/x", "https://q/files/rows/c", "<r>.xlsx",
                        "https://q/files/notified/f"));

        channel(true, "localhost", "q@example.com").send(withLinks);

        MimeMessage[] received = SMTP.getReceivedMessages();
        assertThat(received[0].getContent()).isInstanceOf(String.class);
        assertThat((String) received[0].getContent()).contains("href=\"https://q/files/rows/x\"", ">Excel</a>",
                "href=\"https://q/files/notified/f\"", "&lt;r&gt;.xlsx</a>");
    }

    @Test
    void theDownloadHintNamesTheDeploymentServiceAndFallsBackToQuviWhenBlank() throws Exception {
        NotificationMessage.Table table = new NotificationMessage.Table(null, List.of("v"), List.of(false),
                List.<Object[]>of(new Object[]{"1"}), false);
        NotificationContent.Downloads links = new NotificationContent.Downloads("https://q/files/rows/x",
                "https://q/files/rows/c", null, null);
        NotificationMailRelay relay = new NotificationMailRelay(true, "localhost", SMTP.getSmtp().getPort(), "", "",
                false, "q@example.com");

        new MailNotificationChannel(() -> relay, null, "Acme <Insight>").send(
                new NotificationMessage(List.of("a@example.com"), "s", null, table, null, null, null, links));
        new MailNotificationChannel(() -> relay, null, " ").send(
                new NotificationMessage(List.of("b@example.com"), "s", null, table, null, null, null, links));

        MimeMessage[] received = SMTP.getReceivedMessages();
        // 배포 값은 메일 HTML 에 들어간다 — escape 한다.
        assertThat((String) received[0].getContent()).contains("Acme &lt;Insight&gt; 에 로그인하면 받습니다")
                .doesNotContain("QUVI 에 로그인하면");
        assertThat((String) received[1].getContent()).contains("QUVI 에 로그인하면 받습니다");
    }

    @Test
    void aTrialGoesToTheOneAddressEvenWhenTheChannelIsOffAndCarriesNoData() throws Exception {
        NotificationMailRelay off = new NotificationMailRelay(false, "localhost", SMTP.getSmtp().getPort(),
                "", "", false, "QUVI <q@example.com>");

        MailNotificationChannel.sendTrial(off, "admin@example.com");

        MimeMessage[] received = SMTP.getReceivedMessages();
        assertThat(received).hasSize(1);
        assertThat(received[0].getAllRecipients()).extracting(Object::toString).containsExactly("admin@example.com");
        assertThat((String) received[0].getContent()).doesNotContain("<table");

        NotificationMailRelay noHost = new NotificationMailRelay(true, "", SMTP.getSmtp().getPort(),
                "", "", false, "q@example.com");
        assertThatThrownBy(() -> MailNotificationChannel.sendTrial(noHost, "admin@example.com"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("host");
        assertThat(SMTP.getReceivedMessages()).hasSize(1);
    }

    @Test
    void anAddressOutsideTheAllowedDomainsIsJudgedOutsideButATrialIsNotLocked() throws Exception {
        NotificationMailRelay locked = new NotificationMailRelay(true, "localhost", SMTP.getSmtp().getPort(),
                "", "", false, "q@example.com", List.of("example.com"));
        MailNotificationChannel channel = new MailNotificationChannel(() -> locked, null);

        assertThat(channel.notAllowed(List.of("a@example.com"))).isNull();
        assertThat(channel.notAllowed(List.of("a@example.com", "x@other.org"))).contains("other.org");
        assertThat(SMTP.getReceivedMessages()).isEmpty();

        MailNotificationChannel.sendTrial(locked, "admin@other.org");
        assertThat(SMTP.getReceivedMessages()).hasSize(1);
    }

    @Test
    void aNotificationGoesOnlyToTheChannelItNamesAndAnUnknownOneIsRefused() throws Exception {
        List<NotificationMessage> seen = new ArrayList<>();
        NotificationChannel recording = new NotificationChannel() {
            @Override
            public String id() {
                return "mail";
            }

            @Override
            public String notReady() {
                return null;
            }

            @Override
            public void send(NotificationMessage m) {
                seen.add(m);
            }
        };
        NotificationSender sender = new NotificationSender(List.of(recording));
        NotificationMessage m = message(List.of("a@example.com"), new Object[]{"2026-09", 1L});

        sender.sendNotification("mail", m);

        assertThat(seen).containsExactly(m);
        assertThatThrownBy(() -> sender.sendNotification("slack", m)).isInstanceOf(IllegalArgumentException.class);
    }
}
