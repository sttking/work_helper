package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 옮긴 보고서의 자동 갱신을 그 앱 주인의 {@link TriggerSourceKind#SCHEDULE} 트리거 하나로 만든다 — skill {@value #SKILL} 이 앱의 Data
 * Endpoint 를 주인으로 다시 돌려 그 결과를 남긴다. 만든 것은 주인의 보통 트리거라 {@code ListTriggers}·{@code EditTrigger} 로 보고 고치고 지운다.
 * 시간 창·소스별 상한·watermark 는 quvi-data 의 예약 갱신({@code snapshot: "scheduled"})이, 같은 앱의 겹침은 {@link TriggerFiring} 이 지킨다.
 *
 * <p>불변식: 한 앱에 트리거 하나 — 첫 말의 {@code App:} 줄이 그 앱을 가리키는 주인의 {@value #SKILL} 트리거가 있으면 만들지 않는다.
 */
public final class AppRefreshTriggers {

    /** 함정: 저장된 트리거가 이 이름으로 skill 을 찾는다 — Product skill 의 이름과 같아야 하고 바꾸면 만든 트리거가 skill 을 잃는다. */
    public static final String SKILL = "App Refresh";
    static final String APP_LINE = "App: ";
    static final String ENDPOINTS_LINE = "Data Endpoints: ";
    static final String WATCHED_LINE = "Watched: ";
    static final String NAME_PREFIX = "Refresh ";

    // 주기를 cron 으로 옮길 때 고르는 시각 — 하루·주·달 단위의 일정은 벽시계의 한 시각에 서야 하는데, 보고서의 주기는 그것을 말하지 않는다.
    static final String DAILY_AT = "06:00";
    private static final int[] MINUTE_STEPS = {15, 20, 30};
    private static final int[] HOUR_STEPS = {2, 3, 4, 6, 8, 12};

    /**
     * 보고서의 자동 갱신 일정 — {@code ReadMyReport} 의 {@code autoRefresh}.
     *
     * @param cron        여섯 칸 cron, Asia/Seoul. 없으면 null
     * @param intervalSec cron 이 없을 때 쓰이던 주기(초) — 배포의 하한이 이미 걸린 값. null 이면 15분으로 읽는다
     * @param watched     값이 바뀔 때만 갱신하던 감시 대상 테이블 — 보고서에 저장된 이름 그대로. 없으면 빈 목록
     */
    public record Schedule(String cron, Integer intervalSec, List<String> watched) {

        public Schedule {
            watched = watched == null ? List.of() : List.copyOf(watched);
        }
    }

    /**
     * @param triggerId 만들었거나 이미 있던 트리거 — 만들지 못했으면 null
     * @param notes     옮김의 결과 줄에 "빠진 것"으로 얹을 문장. 일정이 그대로 옮겨졌으면 비어 있다
     */
    public record Outcome(Long triggerId, List<String> notes) {
    }

    /**
     * @param cron    트리거의 cron
     * @param words   그 cron 을 사람의 말로
     * @param changed 보고서의 일정이 그대로 서지 않았으면 무엇이었는지 말하는 글, 그대로면 null
     */
    record Plan(String cron, String words, String changed) {
    }

    private final TriggerService service;
    private final Clock clock;

    AppRefreshTriggers(TriggerService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    /**
     * 주인의 트리거를 만든다 — 이 사람이 대화에서 만든 것과 같은 검사(개수 상한, 15분 간격)를 지난다. 만들지 못해도 던지지 않는다: 까닭이 notes 에 온다.
     *
     * @param universeId  트리거의 대화가 서는 Universe — 주인의 계정이 선 것이고 앱은 쥐지 않는다. 서지 않았으면 null
     * @param endpointIds 앱이 읽는 Data Endpoint — 읽기만. 비어 있으면 갱신할 것이 없어 아무것도 만들지 않는다
     */
    public synchronized Outcome carry(String owner, Long universeId, String appId, String appName,
                                      List<String> endpointIds, Schedule schedule) {
        if (endpointIds.isEmpty()) {
            return new Outcome(null, List.of());
        }
        // 같은 보고서를 두 길이 함께 옮기거나 지운 앱을 다시 옮겨도 트리거는 하나다.
        for (QuringTrigger trigger : service.list(owner)) {
            if (SKILL.equals(trigger.getSkill()) && namesApp(service.message(trigger.getTriggerId()), appId)) {
                return new Outcome(trigger.getTriggerId(), List.of());
            }
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Plan plan;
        try {
            plan = plan(schedule, now);
        } catch (IllegalArgumentException unreadable) {
            return new Outcome(null, List.of(notCarried(unreadable.getMessage())));
        }
        String name = cut(NAME_PREFIX + appName, TriggerService.MAX_NAME);
        TriggerService.Draft draft = new TriggerService.Draft(name, TriggerSourceKind.SCHEDULE, null, plan.cron(),
                SKILL, message(appId, appName, endpointIds, schedule.watched()));
        QuringTrigger made;
        try {
            made = service.create(owner, universeId, draft).trigger();
        } catch (TriggerRefused refused) {
            return new Outcome(null, List.of(notCarried(refused.getMessage())));
        }
        List<String> notes = new ArrayList<>();
        if (plan.changed() != null) {
            notes.add(plan.changed() + "; the trigger '" + made.getName() + "' refreshes the app " + plan.words()
                    + " (cron '" + plan.cron() + "', Asia/Seoul) instead, as a trigger fires at most every 15 minutes "
                    + "and on times a cron can name — change it with EditTrigger");
        }
        return new Outcome(made.getTriggerId(), List.copyOf(notes));
    }

    /**
     * 보고서의 일정을 트리거가 쓸 수 있는 cron 으로 — cron 이 15분 넘게 떨어져 서면 그대로, 아니면 같은 시·날에 15분마다. cron 이 없으면 주기를
     * 그 이상인 가장 가까운 cron 으로 올린다(분은 60을 나누는 15·20·30, 시간은 24를 나누는 것, 그 위는 하루·주·달의 {@value #DAILY_AT}).
     *
     * @param nowUtc cron 의 앞날을 재는 시각
     * @throws IllegalArgumentException 보고서의 cron 을 읽을 수 없거나 다시 서지 않는다 — 메시지가 그 까닭이다
     */
    static Plan plan(Schedule schedule, LocalDateTime nowUtc) {
        String cron = schedule.cron() == null || schedule.cron().isBlank() ? null
                : schedule.cron().strip().replaceAll("\\s+", " ");
        if (cron != null) {
            if (!TriggerSchedules.valid(cron)) {
                throw new IllegalArgumentException("its schedule '" + cron + "' is not a 6-field cron a trigger can read");
            }
            if (TriggerSchedules.next(cron, nowUtc) == null) {
                throw new IllegalArgumentException("its schedule '" + cron + "' never fires again");
            }
            if (TriggerSchedules.tooDense(cron, nowUtc) == null) {
                return new Plan(cron, "on its own schedule", null);
            }
            String changed = "its auto refresh ran on the schedule '" + cron + "', which fires closer than 15 minutes "
                    + "apart";
            // 같은 시·날·달·요일 안에서 15분마다 — 밤에 서지 않던 일정이 밤에 서지 않도록.
            String[] fields = cron.split(" ");
            String quarter = "0 */15 " + String.join(" ", fields[2], fields[3], fields[4], fields[5]);
            if (TriggerSchedules.valid(quarter) && TriggerSchedules.next(quarter, nowUtc) != null
                    && TriggerSchedules.tooDense(quarter, nowUtc) == null) {
                return new Plan(quarter, "every 15 minutes in the same hours and days", changed);
            }
            Rounded quarterHour = rounded(15 * 60);
            return new Plan(quarterHour.cron(), quarterHour.words(), changed);
        }
        int seconds = schedule.intervalSec() == null || schedule.intervalSec() <= 0 ? 15 * 60 : schedule.intervalSec();
        Rounded up = rounded(seconds);
        return new Plan(up.cron(), up.words(), up.periodSec() == seconds ? null : "its auto refresh ran " + every(seconds));
    }

    /** @param periodSec 이웃한 두 시각의 간격 — 달마다처럼 일정하지 않으면 -1 */
    private record Rounded(String cron, String words, long periodSec) {
    }

    private static Rounded rounded(int seconds) {
        long minutes = Math.max(15, (seconds + 59) / 60);
        for (int step : MINUTE_STEPS) {
            if (minutes <= step) {
                return new Rounded("0 */" + step + " * * * *", every(step * 60), step * 60L);
            }
        }
        if (minutes <= 60) {
            return new Rounded("0 0 * * * *", every(3600), 3600);
        }
        long hours = (minutes + 59) / 60;
        for (int step : HOUR_STEPS) {
            if (hours <= step) {
                return new Rounded("0 0 */" + step + " * * *", every(step * 3600), step * 3600L);
            }
        }
        String[] at = DAILY_AT.split(":");
        String time = "0 " + Integer.parseInt(at[1]) + " " + Integer.parseInt(at[0]);
        if (hours <= 24) {
            return new Rounded(time + " * * *", "every day at " + DAILY_AT, 86_400);
        }
        if (hours <= 24 * 7) {
            return new Rounded(time + " * * MON", "every Monday at " + DAILY_AT, 7 * 86_400L);
        }
        return new Rounded(time + " 1 * *", "on the 1st of every month at " + DAILY_AT, -1);
    }

    static String every(int seconds) {
        if (seconds % 86_400 == 0) {
            return count(seconds / 86_400, "day");
        }
        if (seconds % 3600 == 0) {
            return count(seconds / 3600, "hour");
        }
        if (seconds % 60 == 0) {
            return count(seconds / 60, "minute");
        }
        return count(seconds, "second");
    }

    private static String count(int n, String unit) {
        return n == 1 ? "every " + unit : "every " + n + " " + unit + "s";
    }

    // 트리거 턴이 읽는 첫 말 — 앱과 그 Data Endpoint 를 이름으로만 든다. 무엇을 할지는 skill 의 본문이 말한다.
    static String message(String appId, String appName, List<String> endpointIds, List<String> watched) {
        String text = "Refresh the app \"" + cut(appName, 200) + "\" with the skill " + SKILL + ": call each "
                + "Data Endpoint below as its owner with snapshot \"scheduled\", and change nothing else.\n"
                + APP_LINE + appId + "\n"
                + ENDPOINTS_LINE + String.join(", ", endpointIds);
        return watched.isEmpty() ? text : text + "\n" + WATCHED_LINE + String.join(", ", watched);
    }

    /** 첫 말의 {@code App:} 줄이 가리키는 앱 — 없으면 null. */
    static String appOf(String message) {
        if (message == null) {
            return null;
        }
        for (String line : message.split("\n")) {
            String stripped = line.strip();
            if (stripped.startsWith(APP_LINE) && stripped.length() > APP_LINE.length()) {
                return stripped.substring(APP_LINE.length()).strip();
            }
        }
        return null;
    }

    static boolean namesApp(String message, String appId) {
        return appId.equals(appOf(message));
    }

    private static String notCarried(String reason) {
        return "its auto refresh was not carried, so nothing refreshes the app on a schedule: " + reason;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
