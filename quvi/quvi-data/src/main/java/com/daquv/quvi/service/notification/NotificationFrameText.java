package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;

import java.time.Duration;

/**
 * 알림 글 둘레의 고정 문구(버튼·안내·표 머리) — 배포 언어({@code quvi.seed.prompt-language})를 따른다. agent 가 쓴 글은 여기를 거치지 않는다.
 * 지원하지 않는 값·null 은 한국어다.
 */
final class NotificationFrameText {

    static final NotificationFrameText KO = new NotificationFrameText(true);
    private static final NotificationFrameText EN = new NotificationFrameText(false);

    private final boolean korean;

    private NotificationFrameText(boolean korean) {
        this.korean = korean;
    }

    static NotificationFrameText of(String languageCode) {
        return languageCode == null || SeedPromptLanguage.KOREAN.equals(languageCode) ? KO : EN;
    }

    String respondButton() {
        return korean ? "응답하기" : "Respond";
    }

    String respondTextReportOnly() {
        return korean ? "내용이 이상하면 알려 주세요. 운영자가 확인합니다."
                : "If something looks wrong, let us know. An operator will review it.";
    }

    String truncatedNote(int rows) {
        return korean ? "앞 " + rows + "행만 실었습니다." : "Only the first " + rows + " rows are shown.";
    }

    String rowsDownloadLabel() {
        return korean ? "행 전부 내려받기: " : "Download all rows: ";
    }

    String fileLabel() {
        return korean ? "파일: " : "File: ";
    }

    String reportLabel() {
        return korean ? "보고서: " : "Report: ";
    }

    /** @param brand 이미 escape 된 서비스 이름 */
    String reportLoginNote(String brand) {
        return korean ? brand + " 에 로그인하면 열립니다. 열리지 않으면 이 보고서가 공유되지 않은 계정입니다."
                : "Log in to " + brand + " to open it. If it does not open, this report was not shared with your account.";
    }

    /** @param brand 이미 escape 된 서비스 이름 */
    String downloadLoginNote(String brand, Duration ttl) {
        return korean ? brand + " 에 로그인하면 받습니다. " + lifetime(ttl) + " 뒤 닫힙니다."
                : "Log in to " + brand + " to download. The links close after " + lifetime(ttl) + ".";
    }

    String heldTitle() {
        return korean ? "직전 알림 뒤 보내지 않은 알림" : "Notifications not sent since the previous one";
    }

    String heldReasonColumn() {
        return korean ? "사유" : "Reason";
    }

    String heldCountColumn() {
        return korean ? "건수" : "Count";
    }

    String heldCountInline(Object label, Object count) {
        return korean ? label + " " + count + "건" : label + " " + count;
    }

    String reasonLabel(Reason reason) {
        return switch (reason) {
            case UNKNOWN_RECIPIENT -> korean ? "받는 곳이 없음" : "unknown recipient";
            case CALLER_OUTSIDE_UNIVERSE -> korean ? "부른 사람이 이 Universe 에 없음" : "caller is not in this Universe";
            case NO_EVIDENCE -> korean ? "근거 없음" : "no evidence";
            case CHANNEL_NOT_READY -> korean ? "통로를 쓸 수 없음" : "channel not available";
            case ADDRESS_NOT_ALLOWED -> korean ? "허용 도메인 밖 주소" : "address outside the allowed domains";
            case DELIVERY_FAILED -> korean ? "발송 실패" : "delivery failed";
            case CONDITION_AWAITING_APPROVAL -> korean ? "조건 승인 대기" : "condition awaiting approval";
            case CONDITION_NOT_MET -> korean ? "조건 불충족" : "condition not met";
            case CONDITION_CHECK_FAILED -> korean ? "조건 확인 실패" : "condition check failed";
            case DUPLICATE -> korean ? "같은 근거라 다시 보내지 않음" : "same evidence, not sent again";
            case DAILY_CAP -> korean ? "하루 상한에 걸림" : "daily cap reached";
        };
    }

    // 기한은 링크를 서명하는 쪽의 값에서 센다 — 문구에 숫자를 적어 두면 그 값을 바꿀 때 안내가 거짓이 된다.
    private String lifetime(Duration ttl) {
        boolean wholeDays = ttl.toHours() % 24 == 0 && ttl.toDays() > 0;
        long n = wholeDays ? ttl.toDays() : ttl.toHours();
        if (korean) {
            return n + (wholeDays ? "일" : "시간");
        }
        return n + (wholeDays ? (n == 1 ? " day" : " days") : (n == 1 ? " hour" : " hours"));
    }
}
