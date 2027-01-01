package com.daquv.quviagent.settings;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.limit.LimitKind;
import com.daquv.quviagent.limit.LimitVersions;

/**
 * 이 배포가 사람들의 PC 파일과 그 밖의 PC 의 것에 두는 정책(PCF-C5, PCU-C1) — 고른 적이 없으면 파일의 기능은 꺼짐이고 나머지는 켜짐이다. 막을 자리의 뜻은 여기서 따지지 않는다: 자리의 판정은 PC 의 것이라
 * 적힌 대로 앱에 보낸다.
 */
@Service
public class PcFileSettings {

    static final String ON = "pcFiles.on";
    static final String HELD_ONLY = "pcFiles.heldOnly";
    static final String MAX_BYTES = "pcFiles.maxBytes";
    static final String STANDING = "pcFiles.grantStanding";
    static final String SUBFOLDERS = "pcFiles.grantSubfolders";
    static final String STANDING_ALLOWED = "pcFiles.standingAllowed";
    static final String STANDING_DAYS = "pcFiles.standingDays";
    static final String RUN_UNREADABLE = "pcFiles.runUnreadable";
    static final String READING_ONLY = "pcFiles.readingOnly";
    static final String HIDE_WINDOW_NAMES = "pcFiles.hideWindowNames";
    static final String CLICKING = "pcUse.mouseClicks";
    static final String KEEP_BLOCKED = "pcUse.keepBlockedOffScreen";

    static final String SHELL_ASK = "pcUse.shell.ask";
    static final String SHELL_ASK_HELD = "pcUse.shell.askHeld";
    static final String SHELL_KEEPS_BLOCKED = "pcUse.shell.keepsBlocked";

    /**
     * 허용한 명령줄에서 어떤 명령을 먼저 묻는가(PCU-C5). 묻는 곳은 앱이고, 사람이 허용하며 고른다.
     *
     * @param way  처음 고른 채로 뜨는 것 — {@link #WAYS} 의 하나
     * @param held 사람이 그보다 덜 묻게 고르지 못하는가
     * @param keepsBlocked 사람이 막은 자리에 명령도 닿지 못하게 앱이 막는가(PCU-C7)
     */
    public record ShellAsks(String way, boolean held, boolean keepsBlocked) {
        public static final List<String> WAYS = List.of("risky", "never", "always");
        static final ShellAsks FIRST = new ShellAsks("risky", false, true);
    }

    /** 이 배포가 더하기만 하는 목록 — 저장하는 열쇠는 이름과 번호다. */
    public enum Added {
        /** 막을 자리 — 경로, PC 의 변수가 든 경로, 이름 무늬. */
        BLOCKED("pcFiles.blocked."),
        /** 파일 이름에 있으면 묻는 말. */
        WORD("pcFiles.word."),
        /** 민감하다고 볼 보호 라벨의 이름. */
        LABEL("pcFiles.label."),
        /** 글에 있으면 묻는 번호의 꼴 — {@code #} 는 숫자 하나, 나머지는 그대로다. */
        FORM("pcFiles.form."),
        /** 에이전트가 보고 쓰는 창 — 하나라도 있으면 여기 걸리는 창뿐이다. 프로그램의 파일 이름이거나 창 제목에 있는 말이다(PCU-C6). */
        ALLOWED_WINDOW("pcUse.allowedWindow."),
        /** 에이전트에게 닫힌 창 — 위의 것보다 먼저다. */
        BLOCKED_WINDOW("pcUse.blockedWindow.");

        private final List<String> keys;

        Added(String prefix) {
            this.keys = IntStream.range(0, MAX_PLACES).mapToObj(i -> prefix + i).toList();
        }
    }

    /** 한 목록의 수 — 목록들은 호출마다 실려 가고, 호출의 인자는 64 KB 까지다. */
    public static final int MAX_PLACES = 50;
    static final int MAX_PLACE_BYTES = 255;
    static final int MAX_MARK_BYTES = 100;
    static final int MAX_DAYS = 3650;

    /**
     * @param heldOnly 운영 체제가 파일 도우미를 막은 자리 밖에 묶어 둘 수 있는 PC 에서만
     * @param maxBytes 가장 큰 파일. 정하지 않았으면 null
     * @param blocked  배포가 더한 막을 자리
     * @param readingOnly PC 의 파일을 바꾸지 않는가
     * @param hideWindowNames 앱의 창에 뜬 파일·폴더 이름을 허용 전에는 에이전트에게 주지 않는가(PCF-I20)
     * @param closed 배포가 닫은 PC 의 것 — 파일의 스위치와 따로다(PCU-C1)
     * @param shell 명령줄의 어떤 명령을 묻는가(PCU-C5)
     * @param hands  허용된 화면과 마우스 안에서 배포가 좁힌 것(PCU-C6)
     */
    public record Policy(boolean on, boolean heldOnly, Long maxBytes, List<String> blocked, Grant grant, Look look, boolean readingOnly,
                         boolean hideWindowNames, Set<PcThing> closed, ShellAsks shell, Hands hands) {

        public Policy(boolean on, boolean heldOnly, Long maxBytes, List<String> blocked) {
            this(on, heldOnly, maxBytes, blocked, Grant.FIRST, Look.FIRST, false, false, Set.of(), ShellAsks.FIRST, Hands.FIRST);
        }

        public boolean open(PcThing thing) {
            return !closed.contains(thing);
        }

        public List<String> added(Added list) {
            return switch (list) {
                case BLOCKED -> blocked;
                case WORD -> look.words();
                case LABEL -> look.labels();
                case FORM -> look.forms();
                case ALLOWED_WINDOW -> hands.allowed();
                case BLOCKED_WINDOW -> hands.blocked();
            };
        }
    }

    /**
     * 허용의 창이 처음 보이는 값과, 배포가 허락하는 것(PCF-I19).
     *
     * @param standing     처음 값이 계속 허용인가 — 아니면 이 대화 동안
     * @param standingDays 계속 허용이 가는 날수. 거둘 때까지면 null
     */
    public record Grant(boolean standing, boolean subfolders, boolean standingAllowed, Integer standingDays) {
        static final Grant FIRST = new Grant(false, true, true, null);
    }

    /**
     * 연 파일을 PC 에서 살피는 데 배포가 더한 것(PCF-I6).
     *
     * @param runUnreadable 글을 읽을 수 없는 파일을 묻지 않고 읽는가
     */
    public record Look(List<String> words, List<String> labels, List<String> forms, boolean runUnreadable) {
        static final Look FIRST = new Look(List.of(), List.of(), List.of(), false);
    }

    /**
     * 에이전트가 PC 를 쓰는 데 배포가 좁힌 것(PCU-C6).
     *
     * @param clicking 마우스로 누르고 끄는가 — 닫으면 움직이고 굴리기만 한다
     * @param keepBlocked 막은 폴더를 보이는 창을 누르지도 치지도 찍지도 않는가(PCU-I13)
     */
    public record Hands(boolean clicking, boolean keepBlocked, List<String> allowed, List<String> blocked) {
        static final Hands FIRST = new Hands(true, true, List.of(), List.of());
    }

    /**
     * 바꿀 것 — null 인 칸은 그대로 둔다.
     *
     * @param maxBytes     0 이면 상한을 없앤다
     * @param standingDays 0 이면 거둘 때까지
     * @param things       PC 의 것마다 여는가. 없는 것은 그대로 둔다
     * @param shellAsk     {@link ShellAsks#WAYS} 의 하나
     * @param clicking     마우스로 누르고 끄는가
     * @param keepBlocked  막은 폴더를 보이는 창을 닫아 두는가
     */
    public record Patch(Boolean on, Boolean heldOnly, Long maxBytes, Boolean standing, Boolean subfolders, Boolean standingAllowed,
                        Integer standingDays, Boolean runUnreadable, Boolean readingOnly, Boolean hideWindowNames, Map<PcThing, Boolean> things,
                        String shellAsk, Boolean shellAskHeld, Boolean shellKeepsBlocked, Boolean clicking, Boolean keepBlocked) {

        public Patch(Boolean on, Boolean heldOnly, Long maxBytes, Boolean standing, Boolean subfolders, Boolean standingAllowed,
                     Integer standingDays, Boolean runUnreadable, Boolean readingOnly, Boolean hideWindowNames, Map<PcThing, Boolean> things) {
            this(on, heldOnly, maxBytes, standing, subfolders, standingAllowed, standingDays, runUnreadable, readingOnly, hideWindowNames,
                    things, null, null, null, null, null);
        }

        public Patch(Boolean on, Boolean heldOnly, Long maxBytes) {
            this(on, heldOnly, maxBytes, null, null, null, null, null, null, null, Map.of());
        }
    }

    private final DeploymentSettingRepository settings;
    private final LimitVersions limits;

    PcFileSettings(DeploymentSettingRepository settings, LimitVersions limits) {
        this.settings = settings;
        this.limits = limits;
    }

    @Transactional(readOnly = true)
    public Policy get() {
        List<String> keys = new ArrayList<>(List.of(ON, HELD_ONLY, MAX_BYTES, STANDING, SUBFOLDERS, STANDING_ALLOWED, STANDING_DAYS,
                RUN_UNREADABLE, READING_ONLY, HIDE_WINDOW_NAMES, SHELL_ASK, SHELL_ASK_HELD, SHELL_KEEPS_BLOCKED, CLICKING, KEEP_BLOCKED));
        for (PcThing thing : PcThing.values()) {
            keys.add(thing.key());
        }
        for (Added list : Added.values()) {
            keys.addAll(list.keys);
        }
        Map<String, String> rows = settings.findBySettingKeyIn(keys).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        String max = rows.get(MAX_BYTES);
        String days = rows.get(STANDING_DAYS);
        Grant grant = new Grant(flag(rows, STANDING, Grant.FIRST.standing()), flag(rows, SUBFOLDERS, Grant.FIRST.subfolders()),
                flag(rows, STANDING_ALLOWED, Grant.FIRST.standingAllowed()), days == null ? null : Integer.valueOf(days));
        Look look = new Look(listed(rows, Added.WORD), listed(rows, Added.LABEL), listed(rows, Added.FORM),
                flag(rows, RUN_UNREADABLE, Look.FIRST.runUnreadable()));
        return new Policy(flag(rows, ON, false), flag(rows, HELD_ONLY, false), max == null ? null : Long.valueOf(max),
                listed(rows, Added.BLOCKED), grant, look, flag(rows, READING_ONLY, false), flag(rows, HIDE_WINDOW_NAMES, false),
                Arrays.stream(PcThing.values()).filter(t -> !flag(rows, t.key(), true)).collect(Collectors.toUnmodifiableSet()),
                new ShellAsks(rows.getOrDefault(SHELL_ASK, ShellAsks.FIRST.way()), flag(rows, SHELL_ASK_HELD, ShellAsks.FIRST.held()),
                        flag(rows, SHELL_KEEPS_BLOCKED, ShellAsks.FIRST.keepsBlocked())),
                new Hands(flag(rows, CLICKING, true), flag(rows, KEEP_BLOCKED, true), listed(rows, Added.ALLOWED_WINDOW), listed(rows, Added.BLOCKED_WINDOW)));
    }

    private static boolean flag(Map<String, String> rows, String key, boolean first) {
        String set = rows.get(key);
        return set == null ? first : Boolean.parseBoolean(set);
    }

    private static List<String> listed(Map<String, String> rows, Added list) {
        return list.keys.stream().map(rows::get).filter(Objects::nonNull).toList();
    }

    /** @throws SettingRejectedException 상한이나 날수가 틀렸거나, 허락하지 않는 계속 허용을 처음 값으로 둘 때 */
    @Transactional
    public Policy change(String actor, Patch patch) {
        if (patch.maxBytes() != null && patch.maxBytes() < 0) {
            throw new SettingRejectedException("the largest file must be 0 (no limit of its own) or more");
        }
        if (patch.standingDays() != null && (patch.standingDays() < 0 || patch.standingDays() > MAX_DAYS)) {
            throw new SettingRejectedException("a standing grant lasts 0 (until it is withdrawn) to " + MAX_DAYS + " days");
        }
        Grant now = get().grant();
        boolean standing = patch.standing() == null ? now.standing() : patch.standing();
        boolean allowed = patch.standingAllowed() == null ? now.standingAllowed() : patch.standingAllowed();
        if (standing && !allowed) {
            throw new SettingRejectedException("a grant cannot start as standing where standing grants are not allowed");
        }
        if (patch.shellAsk() != null && !ShellAsks.WAYS.contains(patch.shellAsk())) {
            throw new SettingRejectedException("which commands are asked about is one of " + String.join(", ", ShellAsks.WAYS));
        }
        return limited(actor, () -> {
            put(ON, patch.on(), actor);
            put(HELD_ONLY, patch.heldOnly(), actor);
            put(STANDING, patch.standing(), actor);
            put(SUBFOLDERS, patch.subfolders(), actor);
            put(STANDING_ALLOWED, patch.standingAllowed(), actor);
            put(RUN_UNREADABLE, patch.runUnreadable(), actor);
            put(READING_ONLY, patch.readingOnly(), actor);
            put(HIDE_WINDOW_NAMES, patch.hideWindowNames(), actor);
            patch.things().forEach((thing, open) -> put(thing.key(), open, actor));
            if (patch.shellAsk() != null) {
                put(SHELL_ASK, patch.shellAsk(), actor);
            }
            put(SHELL_ASK_HELD, patch.shellAskHeld(), actor);
            put(SHELL_KEEPS_BLOCKED, patch.shellKeepsBlocked(), actor);
            put(CLICKING, patch.clicking(), actor);
            put(KEEP_BLOCKED, patch.keepBlocked(), actor);
            putOrDrop(MAX_BYTES, patch.maxBytes(), actor);
            putOrDrop(STANDING_DAYS, patch.standingDays(), actor);
        });
    }

    /** @throws SettingRejectedException 적을 수 없는 것이거나, 그 목록이 다 찼을 때 */
    @Transactional
    public Policy add(String actor, Added list, String value) {
        String wanted = entry(list, value);
        Policy now = get();
        if (now.added(list).contains(wanted)) {
            return now;
        }
        String free = list.keys.stream().filter(k -> row(k) == null).findFirst()
                .orElseThrow(() -> new SettingRejectedException("a deployment adds at most " + MAX_PLACES + " of these"));
        return limited(actor, () -> put(free, wanted, actor));
    }

    /** 배포의 목록에서 뺀다 — 제품이나 사람의 목록에 있는 것은 그대로다. */
    @Transactional
    public Policy remove(String actor, Added list, String value) {
        String wanted = entry(list, value);
        return limited(actor, () -> settings.findBySettingKeyIn(list.keys).stream().filter(r -> wanted.equals(r.getSettingValue()))
                .forEach(r -> settings.deleteById(r.getSettingKey())));
    }

    /** 목록에 적을 수 있는 모양 — 앞뒤 빈칸을 걷은 한 줄. */
    public static String entry(Added list, String raw) {
        String value = raw == null ? "" : raw.strip();
        int most = list == Added.BLOCKED ? MAX_PLACE_BYTES : MAX_MARK_BYTES;
        if (value.isEmpty() || value.chars().anyMatch(Character::isISOControl)
                || value.getBytes(StandardCharsets.UTF_8).length > most) {
            throw new SettingRejectedException("it is one line of at most " + most + " bytes");
        }
        if (list == Added.FORM && value.indexOf('#') < 0) {
            throw new SettingRejectedException("the form of a number has a # for each digit, as in ###-##-#####");
        }
        return value;
    }

    private Policy limited(String actor, Runnable write) {
        limits.change(LimitKind.PC_FILES, LimitKind.DEPLOYMENT, actor, this::get, () -> {
            write.run();
            return null;
        });
        return get();
    }

    private DeploymentSetting row(String key) {
        return settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
    }

    private void drop(String key) {
        if (row(key) != null) {
            settings.deleteById(key);
        }
    }

    private void put(String key, Boolean value, String actor) {
        if (value != null) {
            put(key, String.valueOf(value), actor);
        }
    }

    private void putOrDrop(String key, Number value, String actor) {
        if (value != null && value.longValue() == 0) {
            drop(key);
        } else if (value != null) {
            put(key, String.valueOf(value), actor);
        }
    }

    private void put(String key, String value, String actor) {
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = row(key);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at).build());
        } else {
            row.change(value, actor, at);
            settings.save(row);
        }
    }
}
