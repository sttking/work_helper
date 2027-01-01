package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.apps.ReportConversions.DataSurface;
import com.daquv.quviagent.apps.ReportConversions.Refused;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 앱의 공유가 데려가는 Data Endpoint — 주인이 자기 앱을 공유하거나 거두면 앱이 읽는 주인의 Data Endpoint 도 같은 폭으로 따라간다(QAP-I12).
 *
 * <p>여는 것은 부를 수 있는 폭뿐이다 — 부르는 사람은 제 권한으로 읽는다(MSF-IR2). Data Endpoint 는 그 주인만 공유하므로 데이터 서버를 주인의 문으로
 * 부르고, Group 으로 여는 것과 운영자가 남의 앱을 여는 것은 정해지지 않아 열지 않고 알리기만 한다. Group 으로 좁히면 이 앱이 연 몫은 거둔다.
 *
 * <p>계약: 두 메서드 모두 던지지 않는다 — Data Endpoint 를 못 열어도 앱의 공유는 선 채로 남고, 못 연 것이 답에 나온다.
 */
@Service
public class AppDataShares {

    private static final Logger log = LoggerFactory.getLogger(AppDataShares.class);

    static final String UPDATE_ENDPOINT = "UpdateDataEndpoint";
    private static final int MAX_QUESTION = 60;

    private static final String NO_GROUP_NEXT = "Sharing the app did not open these to its Groups. Tell the user, and offer to "
            + "share each one of theirs with the people by name through UpdateDataEndpoint (`share`). Do it only when the user "
            + "agrees.";

    private static final String PERSONAL = "PERSONAL";
    private static final String USERS = "USERS";
    private static final String UNIVERSE = "UNIVERSE";

    /** Data Endpoint 하나의 공유가 바뀔 것 — {@code users} 는 {@code visibility} 가 USERS 일 때만 차 있다. */
    public record Step(String id, String question, boolean writes, CardValue now, String visibility, List<String> users,
                       boolean widens) {

        /** 카드가 부르는 이름. */
        public String label() {
            String named = question.isEmpty() ? id : question + " (" + id + ")";
            return writes ? Words.say("card.data.writingEndpoint", "name", named)
                    : Words.say("card.data.endpoint", "name", named);
        }

        /** 바뀐 뒤의 폭. */
        public CardValue to() {
            return described(visibility, users);
        }
    }

    /** 함께 열지 않는 까닭 — 카드에는 그 사람의 말로, 에이전트의 답에는 영어로 선다. {@code more} 가 있으면 이어 적는다. */
    public record Why(String key, Object[] values, Why more) {

        public static Why of(String key, Object... values) {
            return new Why(key, values, null);
        }

        String said() {
            return Words.say(key, values) + (more == null ? "" : "; " + more.said());
        }

        String english() {
            return Words.english(key, values) + (more == null ? "" : "; " + more.english());
        }
    }

    /**
     * @param steps     바꿀 것
     * @param notShared 앱이 읽지만 함께 열지 않는 것 — id 와 까닭. 빈 id 는 앱의 Data Endpoint 모두다
     * @param next      함께 열지 않은 것이 있을 때 에이전트가 할 일. 없으면 null
     */
    public record Plan(List<Step> steps, Map<String, Why> notShared, String next) {

        static final Plan NOTHING = new Plan(List.of(), Map.of(), null);

        /** 확인 카드에 설, 함께 열리지 않는 것에 대한 한 줄. 없으면 null. */
        public String warning() {
            return notShared.isEmpty() ? null : Words.say("card.data.notAllFollow", "reasons", String.join(" / ",
                    notShared.entrySet().stream().map(e -> (e.getKey().isEmpty() ? Words.say("card.data.its") : e.getKey())
                            + ": " + e.getValue().said()).toList()));
        }

        /** 확인 카드에 설, 함께 바뀌는 것에 대한 글. 없으면 null. */
        public String effect() {
            return steps.stream().noneMatch(Step::widens) ? null : Words.say("card.data.openWithIt");
        }
    }

    /** 쓴 뒤의 답 — 비어 있는 칸은 싣지 않는다. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Outcome(List<String> dataEndpointsShared, List<String> dataEndpointsNarrowed,
                          List<String> dataEndpointsNotShared, String next) {
    }

    private final AppStore store;
    private final AppManifests manifests;
    private final AppSharing sharing;

    AppDataShares(AppStore store, AppManifests manifests, AppSharing sharing) {
        this.store = store;
        this.manifests = manifests;
        this.sharing = sharing;
    }

    /**
     * 이미 있는 앱의 공유를 이 폭으로 바꿀 때 — 앱의 공유를 쓰기 전에 부른다(지금 폭을 읽는다). 공유할 수 없는 앱이면 비어 있고 거절은
     * 공유가 한다.
     */
    public Plan plan(String person, String appId, String visibility, List<String> users, List<String> groups,
                     ToolGate gate) {
        try {
            AppSharing.Sharing before = sharing.sharingOf(person, appId).orElse(null);
            if (before == null) {
                return Plan.NOTHING;
            }
            AppVisibility wanted = AppVisibility.parse(visibility).orElse(null);
            if (wanted == null) {
                return Plan.NOTHING;
            }
            return plan(person, before, wanted, users, groups, bundle(before.app().bundleHash()), gate);
        } catch (RuntimeException e) {
            log.warn("the Data Endpoints of app {} could not be read: {}", appId, e.toString());
            return unread();
        }
    }

    /** 저장이 앱을 이 폭으로 열 때 — 저장하기 전에 부른다. 폭을 말하지 않은 저장은 공유가 아니므로 알리기만 한다. */
    Plan plan(String person, AppSaves.Plan save, ToolGate gate) {
        try {
            AppSharing.Sharing before = save.replaces() ? sharing.sharingOf(person, save.id()).orElse(null) : null;
            Bundled bundled = new Bundled(save.readsDataEndpoints(), save.moved());
            if (save.setsVisibility()) {
                return plan(person, before, AppVisibility.valueOf(save.visibility()), save.sharedWith(),
                        save.sharedWithGroupNames(), bundled, gate);
            }
            if (before == null || before.app().visibility() == AppVisibility.PERSONAL) {
                return Plan.NOTHING;
            }
            Plan same = plan(person, before, before.app().visibility(), before.userIds(),
                    before.groupIds().stream().map(String::valueOf).toList(), bundled, gate);
            if (same.steps().isEmpty()) {
                return same;
            }
            Map<String, Why> notShared = new LinkedHashMap<>(same.notShared());
            same.steps().forEach(s -> notShared.put(s.id(), Why.of("card.data.why.saveKeepsRange")));
            return new Plan(List.of(), notShared, "Tell the user these are not open to everyone who reads the app. To open "
                    + "them, share the app again at the range it has; that names them on the card.");
        } catch (RuntimeException e) {
            log.warn("the Data Endpoints of app {} could not be read: {}", save.id(), e.toString());
            return unread();
        }
    }

    /** 앱의 공유가 된 뒤에 부른다 — 하나가 거절돼도 나머지는 연다. */
    public Outcome apply(Plan plan, ToolGate gate) {
        List<String> shared = new ArrayList<>();
        List<String> narrowed = new ArrayList<>();
        Map<String, String> notShared = new LinkedHashMap<>();
        plan.notShared().forEach((id, why) -> notShared.put(id.isEmpty() ? Words.english("card.data.its") : id,
                why.english()));
        boolean refused = false;
        for (Step step : plan.steps()) {
            try {
                List<String> leftOut = write(step, DataSurface.over(gate));
                (step.widens() ? shared : narrowed).add(step.id());
                if (!leftOut.isEmpty()) {
                    refused = true;
                    notShared.put(step.id(), "not to " + String.join(", ", leftOut) + ", who do not stand in its Universe");
                }
            } catch (RuntimeException e) {
                refused = true;
                notShared.put(step.id(), step.widens() ? reason(e) : "it keeps the sharing it had: " + reason(e));
            }
        }
        String next = plan.next() != null || !refused ? plan.next()
                : "The app's sharing is saved. Tell the user which Data Endpoints did not follow it, and why.";
        return new Outcome(shared, narrowed, lines(notShared), next);
    }

    // 데이터 서버는 그 Universe 에 서지 않은 계정이 하나라도 있으면 호출 전체를 거절하고 그 계정을 말한다 — 말한 계정을 빼고 한 번 더 부른다.
    private static List<String> write(Step step, DataSurface surface) {
        try {
            surface.call(UPDATE_ENDPOINT, arguments(step.id(), step.visibility(), step.users()));
            return List.of();
        } catch (Refused e) {
            Set<String> named = Set.copyOf(Arrays.stream(Objects.toString(e.getMessage(), "").split("[\\s,\"]+"))
                    .filter(word -> !word.isEmpty()).distinct().toList());
            List<String> outside = step.users().stream().filter(named::contains).toList();
            if (outside.isEmpty() || outside.size() == step.users().size()) {
                throw e;
            }
            surface.call(UPDATE_ENDPOINT, arguments(step.id(), step.visibility(),
                    step.users().stream().filter(u -> !outside.contains(u)).toList()));
            return outside;
        }
    }

    private static Map<String, Object> arguments(String id, String visibility, List<String> users) {
        Map<String, Object> share = new LinkedHashMap<>();
        share.put("visibility", visibility);
        if (USERS.equals(visibility)) {
            share.put("users", users);
        }
        return Map.of("endpointId", id, "share", share);
    }

    /** 앱이 읽는 것과, 보고서를 옮겨 만든 앱인지. */
    private record Bundled(List<String> dataEndpoints, boolean moved) {
    }

    private Bundled bundle(String hash) {
        Map<String, String> files = store.bundleFiles(hash).orElse(Map.of());
        return new Bundled(manifests.of(hash).map(m -> DraftScan.dataEndpoints(files, m)).orElse(List.of()),
                files.containsKey(ReportBundles.DATASETS_FILE));
    }

    /** @param before 지금의 공유 — 새로 만드는 앱이면 null */
    private Plan plan(String person, AppSharing.Sharing before, AppVisibility asked, List<String> users,
                      List<String> groups, Bundled app, ToolGate gate) {
        if (app.dataEndpoints().isEmpty()) {
            return Plan.NOTHING;
        }
        Set<String> readers = new LinkedHashSet<>();
        if (asked == AppVisibility.USERS && users != null) {
            users.stream().filter(Objects::nonNull).map(String::strip)
                    .filter(u -> !u.isEmpty() && !u.equals(person)).forEach(readers::add);
        }
        boolean empty = asked == AppVisibility.USERS && readers.isEmpty()
                || asked == AppVisibility.GROUPS && (groups == null || groups.isEmpty());
        AppVisibility wanted = empty ? AppVisibility.PERSONAL : asked;
        AppVisibility was = before == null ? AppVisibility.PERSONAL : before.app().visibility();
        if (before != null && !person.equals(before.app().ownerUserId())) {
            return told(app.dataEndpoints(), Why.of("card.data.why.onlyOwner"), "The app's sharing did not reach these. "
                    + "Tell the user that only the owner of each Data Endpoint can change who calls it, by sharing the app "
                    + "themselves or through UpdateDataEndpoint.");
        }
        boolean toGroups = wanted == AppVisibility.GROUPS;
        // Group 으로는 열지 못하지만, 이 앱이 앞서 연 몫이 있으면 아래에서 거둔다.
        if (toGroups && was != AppVisibility.ALL && was != AppVisibility.USERS) {
            return told(app.dataEndpoints(), noGroup(null), NO_GROUP_NEXT);
        }
        if (wanted == AppVisibility.PERSONAL && was == AppVisibility.PERSONAL) {
            return Plan.NOTHING;
        }
        if (gate == null || gate.turnsOff(UPDATE_ENDPOINT)) {
            Why off = Why.of("card.data.why.notAvailable");
            return told(app.dataEndpoints(), toGroups ? noGroup(off) : off, toGroups ? NO_GROUP_NEXT : null);
        }
        Map<String, JsonNode> mine = new HashMap<>();
        try {
            for (JsonNode e : ReportConversions.unwrap(DataSurface.over(gate).call(ReportConversions.LIST_ENDPOINTS, Map.of()))
                    .path("endpoints")) {
                if (!e.has("owner")) {
                    mine.put(e.path("endpointId").asText(), e);
                    if (e.path("tool").hasNonNull("name")) {
                        mine.put(e.path("tool").path("name").asText(), e);
                    }
                }
            }
        } catch (Refused e) {
            Why unread = Why.of("card.data.why.unread", "reason", reason(e));
            return told(app.dataEndpoints(), toGroups ? noGroup(unread) : unread, "The app's sharing is "
                    + "separate and is saved. Tell the user that its Data Endpoints did not follow it, and why.");
        }
        Set<String> elsewhere = was == AppVisibility.PERSONAL ? Set.of() : readByOtherShared(person, before.app().id());
        Map<String, Step> steps = new LinkedHashMap<>();
        Map<String, Why> notShared = new LinkedHashMap<>();
        for (String ref : app.dataEndpoints()) {
            JsonNode endpoint = mine.get(ref);
            if (endpoint == null) {
                if (wanted != AppVisibility.PERSONAL) {
                    notShared.put(ref, Why.of("card.data.why.notYours"));
                }
                continue;
            }
            String id = endpoint.path("endpointId").asText();
            step(endpoint, id, was, before, wanted, readers, elsewhere.contains(id) || elsewhere.contains(ref)).ifPresent(s -> {
                // 옮긴 보고서의 문서가 품은 쓰기를 누가 실행하는지는 정해지지 않았다(QAP-C14 6행).
                if (s.writes() && s.widens() && app.moved()) {
                    notShared.put(id, Why.of("card.data.why.movedWrite"));
                } else {
                    steps.put(id, s);
                }
            });
        }
        if (toGroups) {
            return new Plan(List.copyOf(steps.values()), told(app.dataEndpoints(), noGroup(null), null).notShared(),
                    NO_GROUP_NEXT);
        }
        return new Plan(List.copyOf(steps.values()), notShared, notShared.isEmpty() ? null
                : "Tell the user which Data Endpoints the app reads were not shared with it, and why.");
    }

    // 넓힐 때는 손으로 해 둔 공유에 얹고, 거둘 때는 이 앱이 열어 준 몫만 뺀다.
    private static Optional<Step> step(JsonNode endpoint, String id, AppVisibility was, AppSharing.Sharing before,
                                       AppVisibility wanted, Set<String> readers, boolean elsewhere) {
        String now = endpoint.path("share").path("visibility").asText(PERSONAL);
        Set<String> current = new LinkedHashSet<>();
        endpoint.path("share").path("users").forEach(u -> current.add(u.asText()));
        String visibility;
        Set<String> users = new LinkedHashSet<>();
        if (wanted == AppVisibility.ALL) {
            visibility = UNIVERSE;
        } else if (UNIVERSE.equals(now) && (was != AppVisibility.ALL || elsewhere)) {
            visibility = UNIVERSE;
        } else {
            users.addAll(current);
            if (was == AppVisibility.USERS && !elsewhere) {
                before.userIds().forEach(users::remove);
            }
            users.addAll(readers);
            visibility = users.isEmpty() ? PERSONAL : USERS;
        }
        if (visibility.equals(now) && users.equals(UNIVERSE.equals(visibility) ? Set.of() : current)) {
            return Optional.empty();
        }
        boolean widens = !UNIVERSE.equals(now) && (UNIVERSE.equals(visibility) || !current.containsAll(users));
        return Optional.of(new Step(id, clipped(endpoint.path("question").asText("")), endpoint.has("write"),
                described(now, current), visibility, List.copyOf(users), widens));
    }

    private Set<String> readByOtherShared(String owner, String appId) {
        Set<String> out = new LinkedHashSet<>();
        store.liveApps().stream()
                .filter(a -> owner.equals(a.ownerUserId()) && !a.id().equals(appId) && a.visibility() != AppVisibility.PERSONAL)
                .forEach(a -> out.addAll(bundle(a.bundleHash()).dataEndpoints()));
        return out;
    }

    private static Why noGroup(Why more) {
        return new Why("card.data.why.noGroup", new Object[0], more);
    }

    private static Plan told(List<String> ids, Why why, String next) {
        Map<String, Why> notShared = new LinkedHashMap<>();
        ids.forEach(id -> notShared.put(id, why));
        return new Plan(List.of(), notShared, next);
    }

    private static Plan unread() {
        return new Plan(List.of(), Map.of("", Why.of("card.data.why.allUnread")),
                "Tell the user that the sharing of the app's Data Endpoints did not change.");
    }

    private static CardValue described(String visibility, Collection<String> users) {
        return switch (visibility) {
            case UNIVERSE -> CardValue.word("data.universe");
            case USERS -> CardValue.of(users);
            default -> CardValue.word("data.onlyYou");
        };
    }

    private static List<String> lines(Map<String, String> notShared) {
        return notShared.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).toList();
    }

    private static String clipped(String question) {
        String one = question.replaceAll("[\\p{Cntrl}\\p{Cf}\\s]+", " ").strip();
        return one.length() > MAX_QUESTION ? one.substring(0, MAX_QUESTION) + "…" : one;
    }

    private static String reason(RuntimeException e) {
        return e instanceof Refused && e.getMessage() != null ? e.getMessage() : "the data server could not be asked";
    }
}
