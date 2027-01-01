package com.daquv.quviagent.push;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 사람의 휴대폰을 울린다. 알리는 것은 무엇이 왔는지의 종류와 그 대화의 주소뿐이다 — 제목도 말도 잠금 화면에 서지 않는다.
 */
public final class Phones {

    /** 앱이 그 말로 옮겨 보이는 종류. 앱이 모르는 종류는 "새 소식"으로 보인다 — 값을 더해도 옛 앱이 울린다. */
    public enum Kind {
        /** 답이나 승인을 기다린다. */
        WAITING("waiting"),
        /** 확인할 메시지가 왔다. */
        MESSAGE("message"),
        /** 답이 끝났다. */
        ANSWER("answer"),
        /** 에이전트가 불렀다. */
        CALL("call"),
        /** 사람이 시험했다 — 앱이 앞에 있어도 보인다. */
        TEST("test");

        private final String wire;

        Kind(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }

        static Optional<Kind> of(String wire) {
            return Arrays.stream(values()).filter(k -> k.wire.equals(wire)).findFirst();
        }
    }

    /** @param problem 울리지 못한 까닭(영어 문장). 울렸으면 null */
    public record Rung(String phone, String problem) {
        public boolean rang() {
            return problem == null;
        }
    }

    static final String SHOWN = "shown";
    static final String IN_FRONT = "front";
    static final String NOT_ALLOWED = "off";
    // 이보다 오래 소식이 없는 휴대폰은 답을 기다리지 않는다. 연결 확인의 가장 긴 간격보다 길다.
    private static final Duration LIKELY_LINKED = Duration.ofSeconds(2L * PhoneLinks.EVERY_MAX_S + 60);
    private static final String SETTINGS_OFF = "notifications of this app are off in that phone's own settings";

    private final PhoneStore store;
    private final PhoneLinks links;
    private final long answerMs;

    /** @param answerMs 휴대폰의 답을 기다리는 가장 긴 틈 */
    Phones(PhoneStore store, PhoneLinks links, long answerMs) {
        this.store = store;
        this.links = links;
        this.answerMs = answerMs;
    }

    /** 뒤에서 울린다. 떨어져 있는 휴대폰은 돌아왔을 때 울린다. */
    public void tell(String person, Kind kind, String path) {
        store.tell(person, kind, path);
        links.nudge();
    }

    /** 떨어져 있던 휴대폰에 늦게 보내기 전에, 그 일이 아직 알릴 것인지 묻는 곳. */
    public void onlyWhat(Predicate<PhoneStore.Notice> stands) {
        links.onlyWhat(stands);
    }

    /** 새 일을 적은 뒤에 부른다 — 이 인스턴스에 연결된 휴대폰이 곧바로 받는다. */
    public void nudge() {
        links.nudge();
    }

    /** 울리고 휴대폰들의 답을 잠시 기다린다. 등록한 휴대폰이 없으면 빈 목록이다. */
    public List<Rung> ring(String person, Kind kind, String path) {
        List<PhoneStore.Phone> phones = store.of(person);
        if (phones.isEmpty()) {
            return List.of();
        }
        PhoneStore.Notice notice = store.tell(person, kind, path);
        links.nudge();
        long until = System.nanoTime() + answerMs * 1_000_000;
        Map<String, String> answers = store.receiptsOf(notice.id());
        while (phones.stream().anyMatch(p -> p.canShow() && likely(p) && !answers.containsKey(p.id()))
                && System.nanoTime() < until) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            answers.putAll(store.receiptsOf(notice.id()));
        }
        return phones.stream().map(p -> new Rung(p.name() == null ? "phone" : p.name(), problem(p, kind, answers.get(p.id()))))
                .toList();
    }

    private static boolean likely(PhoneStore.Phone phone) {
        return phone.linkedAt() != null && phone.linkedAt().isAfter(Instant.now().minus(LIKELY_LINKED));
    }

    private static String problem(PhoneStore.Phone phone, Kind kind, String answer) {
        if (SHOWN.equals(answer)) {
            return null;
        }
        if (IN_FRONT.equals(answer)) {
            return "the app is open in front of them there, so its page tells them instead";
        }
        if (NOT_ALLOWED.equals(answer) || answer == null && !phone.canShow()) {
            return SETTINGS_OFF;
        }
        String later = kind == Kind.TEST ? "" : ". It rings when it is back, unless they have seen it by then";
        return phone.linkedAt() == null
                ? "it has not connected to this server yet; opening the app there connects it" + later
                : "it did not answer: it was last connected at " + phone.linkedAt().truncatedTo(ChronoUnit.SECONDS)
                        + ". It may be off or without a network, the app may have been stopped, or the phone's battery saving "
                        + "holds it back" + later;
    }
}
