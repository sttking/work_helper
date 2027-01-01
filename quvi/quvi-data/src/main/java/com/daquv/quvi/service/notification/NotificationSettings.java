package com.daquv.quvi.service.notification;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Universe 하나의 Notification 설정 — text_store 한 칸의 JSON 이다. 보내기 전 조건의 값, 이름 붙은 받는 곳, 받는 곳마다의
 * SQL 조건을 든다. 통로 상태(SMTP)와 승인된 Webhook 목록은 여기 없다 — 배포 전체 한 벌이다.
 *
 * <p>값 칸이 null 이면 배포 기본값({@code quvi.notification.*})을 따른다.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NotificationSettings {

    /** 같은 받는 곳에 같은 근거를 다시 보내지 않는 시간(분). 0 은 막지 않는다. */
    private Integer duplicateWindowMinutes;
    /** 받는 곳 하나가 하루(KST)에 받는 알림 수. 0 은 상한이 없다. */
    private Integer dailyCapPerRecipient;
    private Integer maxEvidenceRows;
    private List<Recipient> recipients = new ArrayList<>();
    private String updatedBy;
    private Instant updatedAt;

    public Recipient recipientById(String id) {
        return recipients.stream().filter(r -> r.getId().equals(id)).findFirst().orElse(null);
    }

    public Recipient recipientByName(String name) {
        return recipients.stream().filter(r -> sameName(r.getName(), name)).findFirst().orElse(null);
    }

    // 받는 곳 이름은 대소문자를 가리지 않는다 — agent 가 이름 하나로 고르므로, 저장할 때 막는 규칙과 고를 때 맞추는 규칙이 같아야
    // 'Ops' 로 저장한 받는 곳을 'ops' 로 불러도 거절하지 않는다.
    public static boolean sameName(String a, String b) {
        return a != null && b != null && a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
    }

    /** 이름으로 고르는 받는 곳 하나 — 통로 하나와 그 통로의 받는 곳(메일 주소들 또는 Webhook Alias 하나). */
    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Recipient {
        /** 이름을 바꿔도 장부·조건이 따라가게 하는 고정 id. */
        private String id;
        private String name;
        private String description;
        /** {@link MailNotificationChannel#ID} 또는 {@link WebhookChannel#ID}. */
        private String channel;
        /** 메일의 받는 사람(To). */
        private List<String> addresses = new ArrayList<>();
        /** 메일의 참조(Cc) — 받는 사람과 서로 보인다. 옛 설정에는 없어 null 일 수 있다. */
        private List<String> ccAddresses = new ArrayList<>();
        /** 메일의 숨은 참조(Bcc) — 다른 받는 곳에는 보이지 않는다. 옛 설정에는 없어 null 일 수 있다. */
        private List<String> bccAddresses = new ArrayList<>();
        private String webhookAlias;
        /** 전부 맞아야 보낸다. */
        private List<Condition> conditions = new ArrayList<>();
        /** 이 받는 곳이 받는 Issue 열림. null 이면 받지 않는다. */
        private IssueAlert issueAlert;
        /**
         * agent 가 만든 파일의 링크를 받는다 — 기본 꺼짐. 파일에는 근거 표 최대 행이 걸리지 않아 운영자가 받는 곳마다 켠다.
         */
        private boolean files;
        private String updatedBy;
        private Instant updatedAt;

        public Condition conditionById(String id) {
            return conditions.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
        }

        /** 메일 참조(Cc). 없으면 빈 목록. */
        public List<String> ccTargets() {
            return ccAddresses == null ? List.of() : ccAddresses;
        }

        /** 메일 숨은 참조(Bcc). 없으면 빈 목록. */
        public List<String> bccTargets() {
            return bccAddresses == null ? List.of() : bccAddresses;
        }

        /** 허용 도메인을 거는 메일 주소 전부 — 받는 사람·참조·숨은 참조. Webhook 이면 Alias 하나. */
        public List<String> allTargets() {
            List<String> all = new ArrayList<>(targets());
            if (!WebhookChannel.ID.equals(channel)) {
                all.addAll(ccTargets());
                all.addAll(bccTargets());
            }
            return all;
        }

        /** 통로가 알아듣는 받는 곳. */
        public List<String> targets() {
            return WebhookChannel.ID.equals(channel)
                    ? (webhookAlias == null ? List.of() : List.of(webhookAlias))
                    : (addresses == null ? List.of() : addresses);
        }
    }

    /**
     * 받는 곳에 건 SQL 조건 하나 — 행이 하나라도 나오면 맞은 것이다. {@code active} 는 승인돼 쓰이는 정의, {@code pending} 은
     * 승인을 기다리는 요청 하나다. 처음 요청이 승인되기 전에는 {@code active} 가 없다.
     */
    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Condition {
        private String id;
        private Definition active;
        private Pending pending;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Definition {
        private String name;
        private String sql;
        /** 이 SQL 이 도는 DB Source binding — 요청할 때 못 박는다. */
        private Long universeSourceId;
        private String requestedBy;
        private String approvedBy;
        private Instant approvedAt;
    }

    /**
     * 고른 종류의 Issue 가 열리면 이 받는 곳으로 알린다. 알림은 {@code savedBy} 의 신원으로 문을 지난다 — 받는 곳의 SQL 조건이
     * 그 사람으로 돈다.
     */
    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class IssueAlert {
        /** {@code IssueKind} 이름. 비어 있지 않다. */
        private List<String> kinds = new ArrayList<>();
        private String savedBy;
        private Instant savedAt;
    }

    public enum Change { CREATE, UPDATE, DELETE }

    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Pending {
        private Change change;
        /** {@link Change#DELETE} 면 비어 있다. */
        private String name;
        private String sql;
        private Long universeSourceId;
        private String requestedBy;
        private Instant requestedAt;
    }
}
