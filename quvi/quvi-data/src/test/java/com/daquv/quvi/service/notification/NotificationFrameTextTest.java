package com.daquv.quvi.service.notification;

import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 알림 글 둘레의 고정 문구(버튼·안내·보류 표)는 배포 언어를 따르고, 링크 기한 안내는 링크를 서명하는 쪽의 기한에서 센다.
 */
class NotificationFrameTextTest {

    private static final Pattern HANGUL = Pattern.compile("[가-힣]");

    private static NotificationMessage message(String language, boolean truncated) {
        NotificationMessage.Table evidence = new NotificationMessage.Table(null, List.of("n"), List.of(true),
                List.<Object[]>of(new Object[]{1}), truncated);
        NotificationMessage.Table held = new NotificationMessage.Table("held", List.of("a", "b"), List.of(false, true),
                List.<Object[]>of(new Object[]{NotificationFrameText.of(language).reasonLabel(Reason.DAILY_CAP), 2}), false);
        return new NotificationMessage(List.of("alias"), "s", null, evidence, held, null,
                new NotificationContent.Response("https://q.example/r?t=1"), null, null, null, null, null, language);
    }

    private static String mail(String language) {
        NotificationMessage m = message(language, true);
        return NotificationMailHtml.render(null, m.tables(), m.response(),
                new NotificationContent.Downloads("https://q.example/x", "https://q.example/c", null, null), null, "Acme", null,
                m.frame());
    }

    @Test
    void englishDeploymentSendsNoKoreanFrameText() {
        String html = mail("en");

        assertThat(html).contains("Respond", "Only the first 1 rows are shown.", "Download all rows:",
                "Log in to Acme to download. The links close after 7 days.");
        assertThat(HANGUL.matcher(html).find()).as("mail frame in en has no Hangul").isFalse();
    }

    @Test
    void koreanIsTheDefaultAndKeepsItsText() {
        for (String language : new String[]{"ko", null}) {
            assertThat(mail(language)).contains("응답하기", "앞 1행만 실었습니다.", "행 전부 내려받기:",
                    "Acme 에 로그인하면 받습니다. 7일 뒤 닫힙니다.");
        }
    }

    @Test
    void linkLifetimeFollowsTheSignerTtl() {
        long days = DownloadLinkSigner.TTL.toDays();

        assertThat(NotificationFrameText.KO.downloadLoginNote("Acme", DownloadLinkSigner.TTL)).contains(days + "일");
        assertThat(NotificationFrameText.of("en").downloadLoginNote("Acme", DownloadLinkSigner.TTL)).contains(days + " days");
        assertThat(NotificationFrameText.KO.downloadLoginNote("Acme", Duration.ofHours(1))).contains("1시간");
        assertThat(NotificationFrameText.of("en").downloadLoginNote("Acme", Duration.ofDays(1))).contains("1 day.");
    }

    @Test
    void webhookNotesFollowTheLanguage() {
        String en = WebhookChannel.textWithNotes(message("en", true));
        String ko = WebhookChannel.textWithNotes(message("ko", true));

        assertThat(en).contains("daily cap reached 2").contains("Only the first 1 rows are shown.");
        assertThat(HANGUL.matcher(en).find()).isFalse();
        assertThat(ko).contains("하루 상한에 걸림 2건").contains("앞 1행만 실었습니다.");
    }

    @Test
    void everyReasonHasALabelInBothLanguages() {
        List<String> labels = new ArrayList<>();
        for (Reason reason : Reason.values()) {
            String ko = NotificationFrameText.KO.reasonLabel(reason);
            String en = NotificationFrameText.of("en").reasonLabel(reason);
            assertThat(ko).isNotBlank();
            assertThat(en).isNotBlank();
            assertThat(HANGUL.matcher(en).find()).as(reason + " en label").isFalse();
            labels.add(en);
        }
        assertThat(labels).doesNotHaveDuplicates();
    }
}
