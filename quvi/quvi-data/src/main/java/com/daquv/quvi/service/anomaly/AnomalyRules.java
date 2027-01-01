package com.daquv.quvi.service.anomaly;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Universe 마다의 탐지 규칙 설정 — 저장한 적 없으면 이 기본값으로 선다. 기본값은 제안이지 정답이 아니다: 무엇이 "비정상"인가는
 * 그 배포의 운영자가 정한다.
 */
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class AnomalyRules {

    /**
     * 저장된 규칙을 읽지 못했다(조회 실패·다른 판이 쓴 값). 기본값(꺼짐)으로 서지만 "끈 것"이 아니다 — 꺼진 것으로 읽으면 Detection 읽기의
     * 자리가 지금으로 밀려 그 사이 turn 이 영영 읽히지 않는다(AW-I11). 저장하지 않는다.
     */
    @JsonIgnore
    private boolean unreadable;


    /**
     * Universe 의 Anomaly Watch 전체 스위치 — 꺼져 있으면 규칙 점검도 Detection 읽기도 돌지 않고 배지도 서지 않는다. 기본은 꺼짐이고,
     * 이 키가 생기기 전에 저장된 규칙도 꺼짐으로 읽힌다. 배포 하한은 켜진 Universe 의 규칙 내용만 묶는다.
     */
    private boolean enabled;
    /**
     * 전체 스위치가 마지막으로 켜진 시각(KST 벽시계) — 규칙 점검은 이 앞의 turn 을 읽지 않는다. 저장할 때 서버가 채우고 화면이 보낸 값은
     * 버린다. 이 키가 생기기 전에 켜진 규칙은 null 이다.
     */
    private LocalDateTime enabledAt;
    private Excessive excessive = new Excessive();
    private OffHours offHours = new OffHours();
    private Repeat repeat = new Repeat();
    private Pattern pattern = new Pattern();
    private Review review = new Review();
    /** 탐지에서 빼는 계정 — 서비스 계정처럼 사람의 조회가 아닌 것. 사유와 등록한 사람을 남긴다. */
    private List<Exclusion> exclusions = new ArrayList<>();
    /** 알림을 보낼 Notification 받는 곳의 이름. 비면 화면 배지만. */
    private String recipient;
    /** 받는 곳으로 보낼 때 부르는 신원 — 설정을 저장한 운영자. */
    private String savedBy;

    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Excessive {
        private boolean enabled = true;
        /** 하루(KST) 질의 수가 이 값 이상이면 탐지. */
        private int dailyLimit = 150;
    }

    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class OffHours {
        private boolean enabled = true;
        /** [startHour, endHour) — startHour 가 endHour 보다 크면 자정을 넘는 구간이다(22~6). */
        private int startHour = 22;
        private int endHour = 6;
        /** 구간 안 질의가 하루 이 수 이상이면 탐지. */
        private int minQueries = 1;
    }

    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Repeat {
        private boolean enabled = true;
        /** 같은 질문(공백·대소문자·문장부호를 접은)이 하루 이 횟수 이상이면 탐지. */
        private int minRepeats = 10;
    }

    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Pattern {
        private boolean enabled = true;
        /** 창 안에서 서로 다른 테이블이 이 수 이상이면 탐지. */
        private int minTables = 10;
        private int windowMinutes = 10;
    }

    /** Prospector 의 Detection 읽기 — turn 을 읽고 이상 질의 패턴을 남긴다. */
    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Review {
        private boolean enabled = true;
        /** 비면 Prospector node 의 모델. */
        private String modelName;
    }

    @Getter
    @Setter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Exclusion {
        private String userId;
        private String reason;
        private String addedBy;
        private String addedAt;
    }

    public static final int MAX_EXCLUSIONS = 200;
    public static final int MAX_EXCLUSION_REASON = 200;

    /** Prospector 가 이 Universe 의 turn 을 Detection 몫으로 읽는가 — 전체 스위치와 읽기 스위치가 둘 다 켜져야 한다. */
    public boolean readsTurns() {
        return enabled && review.enabled;
    }

    // 제외 대상은 대소문자를 접어 견준다 — 조회의 NOT IN 은 DBMS 의 기본 collation 을 따라 어떤 DBMS 에서는 접고 어떤 DBMS 에서는 접지
    // 않는다. 한쪽만 접으면 자기 계정을 대소문자만 바꿔 올린 항목이 자기 제외 거절을 지나고도 규칙 점검에서 자기 질의를 뺀다.
    public boolean excludes(String userId) {
        return userId != null && exclusions.stream().anyMatch(e -> sameAccount(userId, e.getUserId()));
    }

    /** 조회에 거는 제외 대상 — {@code UPPER(userId)} 와 견주는 꼴(대소문자를 접은 id)이다. */
    public List<String> excludedUserKeys() {
        return exclusions.stream().map(Exclusion::getUserId).filter(id -> id != null).map(AnomalyRules::userKey)
                .distinct().toList();
    }

    public static boolean sameAccount(String a, String b) {
        return a != null && b != null && userKey(a).equals(userKey(b));
    }

    static String userKey(String userId) {
        return userId.toUpperCase(Locale.ROOT);
    }

    /**
     * 새로 들어온 제외 대상에 등록한 사람과 시각을 채운다 — 화면이 보낸 값을 믿지 않는다. 이미 있던 대상은 저장된 사본의 것을 쓴다.
     */
    public void stampExclusions(AnomalyRules previous, String operatorId, LocalDateTime now) {
        Map<String, Exclusion> before = new LinkedHashMap<>();
        for (Exclusion e : previous.exclusions) if (e.getUserId() != null) before.put(userKey(e.getUserId()), e);
        for (Exclusion e : exclusions) {
            Exclusion old = before.get(userKey(e.getUserId()));
            e.setAddedBy(old != null ? old.getAddedBy() : operatorId);
            e.setAddedAt(old != null ? old.getAddedAt() : now.toString());
        }
    }

    /**
     * 꺼짐에서 켜짐으로 바뀌는 저장이면 지금을, 켜진 채 저장하면 저장된 사본의 시각을 쓴다. 저장된 사본을 읽지 못했으면 켜져 있었는지
     * 모르므로 비워 둔다 — 지금으로 찍으면 켜져 있던 동안의 turn 을 점검이 놓친다.
     */
    public void stampEnabledAt(AnomalyRules previous, LocalDateTime now) {
        if (!enabled || previous.unreadable) {
            enabledAt = null;
        } else {
            enabledAt = previous.enabled ? previous.enabledAt : now;
        }
    }

    /** 접기 전 제외 대상의 서로 다른 계정 수 — {@link #normalize()} 가 버릴 빈 항목은 세지 않는다. */
    public int distinctExclusionCount() {
        if (exclusions == null) return 0;
        return (int) exclusions.stream().filter(e -> e != null && e.getUserId() != null && !e.getUserId().isBlank())
                .map(e -> userKey(e.getUserId().strip())).distinct().count();
    }

    /** 접기 전 제외 대상 사유 중 가장 긴 것의 길이. */
    public int longestExclusionReason() {
        if (exclusions == null) return 0;
        return exclusions.stream().filter(e -> e != null && e.getReason() != null)
                .mapToInt(e -> e.getReason().strip().length()).max().orElse(0);
    }

    /**
     * 저장 전에 값을 안전한 범위로 접는다 — 0 이하 기준값은 모든 조회를 이상으로 만든다. 없는 갈래·목록은 기본값으로 선다. 제외 대상이
     * 상한을 넘으면 앞에서부터 남기므로, 저장하는 쪽은 접기 전에 {@link #distinctExclusionCount()} 로 거절한다.
     */
    public void normalize() {
        if (excessive == null) excessive = new Excessive();
        if (offHours == null) offHours = new OffHours();
        if (repeat == null) repeat = new Repeat();
        if (pattern == null) pattern = new Pattern();
        if (review == null) review = new Review();
        if (exclusions == null) exclusions = new ArrayList<>();
        excessive.dailyLimit = Math.max(1, excessive.dailyLimit);
        offHours.startHour = Math.floorMod(offHours.startHour, 24);
        offHours.endHour = Math.floorMod(offHours.endHour, 24);
        offHours.minQueries = Math.max(1, offHours.minQueries);
        repeat.minRepeats = Math.max(2, repeat.minRepeats);
        pattern.minTables = Math.max(2, pattern.minTables);
        pattern.windowMinutes = Math.min(1440, Math.max(1, pattern.windowMinutes));
        if (recipient != null && recipient.isBlank()) recipient = null;
        if (review.modelName != null && review.modelName.isBlank()) review.modelName = null;
        Map<String, Exclusion> unique = new LinkedHashMap<>();
        for (Exclusion e : exclusions) {
            if (e == null || e.getUserId() == null || e.getUserId().isBlank()) continue;
            e.setUserId(e.getUserId().strip());
            String reason = e.getReason() == null ? "" : e.getReason().strip();
            e.setReason(reason.length() > MAX_EXCLUSION_REASON ? reason.substring(0, MAX_EXCLUSION_REASON) : reason);
            unique.putIfAbsent(userKey(e.getUserId()), e);
            if (unique.size() >= MAX_EXCLUSIONS) break;
        }
        exclusions = new ArrayList<>(unique.values());
    }
}
