package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.words.Words;

/**
 * 사람이 고른 화면 선호의 저장·조회. 사람마다 자기 줄만 읽고 쓴다 — 키는 호출한 사람의 {@link PersonKey} 하나뿐이다. 값은 quvi-data 가
 * 같은 설정을 두는 자리에 둔다: 언어·밝기·기본 Effort 는 계정 줄에, 나머지는 채팅 화면 설정 줄에 quvi-data 의 키 이름으로. 그래서
 * web_quvi 에서 고른 것을 여기서, 여기서 고른 것을 web_quvi 에서 본다.
 *
 * <p>불변식: 저장하는 키는 {@link #VALUES} 에 있는 것뿐이고 값은 그 키의 허용 집합 안이다. 읽을 때도 허용 밖의 값은 "고르지 않음"으로
 * 본다.
 */
@Service
public class UserSettingService implements AccountDeletions {

    /** quvi-data 의 제품 시간대 — 사람이 시간대를 고르지 않았으면 날짜를 여기서 센다. */
    public static final ZoneId PRODUCT_ZONE = ZoneId.of("Asia/Seoul");

    public static final String LANGUAGE = "language";
    public static final String THEME = "theme";
    public static final String TIME_DISPLAY = "timeDisplay";
    public static final String CLOCK = "clock";
    public static final String TIME_ZONE = "timeZone";
    public static final String CHAT_SIDE = "chatSide";
    public static final String RESULT_PLACE = "resultPlace";
    public static final String FOLLOW_UPS = "followUps";
    public static final String EFFORT = "effort";
    /** 새 대화를 돌릴 오케스트레이터의 기본(AGH-C16 5행) — native|claude|codex. */
    public static final String ORCHESTRATOR = "orchestrator";
    public static final String ANSWER_SQL_FOLDED = "answerSqlFolded";
    public static final String CHAT_PANE_WIDTH = "chatPaneWidth";
    public static final String DB_COLUMN_LABELS = "dbColumnLabels";
    /** 기본 채팅을 쓰는가 — 고르지 않았으면 쓰지 않는다. */
    public static final String DEFAULT_CHAT = "defaultChat";
    /** 로그인하면 열리는 앱을 어떤 모양으로 여는가 — 고르지 않았으면 배포의 기본({@link StartAppViewSetting})이다. */
    public static final String START_APP_VIEW = "startAppView";
    /** 아무것도 울리지 않는 시간 — {@link QuietHours} 가 읽는다. 대화에서만 정한다. 고르지 않았으면 제한이 없다. */
    public static final String QUIET_HOURS = "quietHours";
    /** 자리를 비우는 날들 — {@link AwayDays} 가 읽는다. 대화에서만 정한다. */
    public static final String AWAY = "away";
    /** 사이드바에 서는 최근 연 앱의 수 — 0 이면 세우지 않는다. 고르지 않았으면 화면을 그리는 쪽의 기본이다. */
    public static final String RECENT_APPS = "recentApps";
    /** 보이스가 언제 듣는가 — held 는 사람이 누르는 동안만, always 는 늘. 고르지 않았으면 화면이 늘 듣는다. */
    /** 보이스를 부르는 단축키, 또는 off — 고르지 않았으면 배포의 것({@link VoiceKeySetting})이다. */
    public static final String VOICE_KEY = "voiceKey";
    /** 보이스가 꺼져 있는 동안 로고가 화면에 서는가 — shown·hidden. */
    public static final String VOICE_LOGO = "voiceLogo";
    /** 보이스가 앱을 처음부터 짚어 가는 동안 마이크 — closed·open. */
    public static final String VOICE_WHILE_PRESENTING = "voiceWhilePresenting";
    /** 보이스가 이 사람에게 말하는 목소리의 이름 — 고르지 않았으면 배포의 것({@link VoiceNameSetting})이다. */
    public static final String VOICE_NAME = "voiceName";
    /** 보이스의 말투 — 고르지 않았으면 부른 앱의 것이고, 그것도 없으면 plain 이다. */
    public static final String VOICE_TONE = "voiceTone";
    /** 보이스가 에이전트에게 일을 맡기면서 그렇다고 말하는가 — said·silent. 고르지 않았으면 배포의 것({@link VoiceWaitingSetting})이다. */
    public static final String VOICE_TAKING_ON = "voiceTakingOn";
    /** 맡긴 일이 이만큼(초) 걸리면 아직이라고 말한다, 또는 off. */
    public static final String VOICE_STILL_AFTER = "voiceStillAfter";
    /** 그 뒤로 이만큼(초)마다 다시 말한다, 또는 off. */
    public static final String VOICE_STILL_EVERY = "voiceStillEvery";
    /** 계정의 기본 LLM 모델(등록한 모델의 id) — 새 대화가 이것으로 연다. 쓰는 문은 모델 목록의 면 하나다(열린 모델인지 거기서 가린다). */
    public static final String LLM_MODEL = "llmModel";
    public static final String DEFAULT_THEME = "light";
    public static final String DEFAULT_TIME_DISPLAY = "absolute";
    public static final String DEFAULT_CLOCK = "24h";
    public static final String DEFAULT_CHAT_SIDE = "left";
    public static final String DEFAULT_RESULT_PLACE = "workspace";
    public static final String DEFAULT_FOLLOW_UPS = "on";
    public static final String DEFAULT_DEFAULT_CHAT = "on";
    public static final String DEFAULT_VOICE_LOGO = "shown";
    public static final String DEFAULT_VOICE_WHILE_PRESENTING = "closed";
    static final Set<String> LANGUAGES = Set.copyOf(Words.LANGUAGES);
    /** 팔레트 → 그 밝기. 밝기는 quvi-data 와 함께 쓰는 계정 칸에, 팔레트의 이름은 quring 의 설정 줄에 둔다. */
    private static final Map<String, String> PALETTES = Map.of("solarized-light", "light", "solarized-dark", "dark",
            "dracula", "dark", "nord", "dark");
    static final Set<String> THEMES = Set.of("light", "dark", "solarized-light", "solarized-dark", "dracula", "nord");
    static final String PALETTE_STORED = "ui_palette";
    static final Set<String> TIME_DISPLAYS = Set.of("absolute", "relative");
    static final Set<String> CLOCKS = Set.of("24h", "12h");
    static final Set<String> CHAT_SIDES = Set.of("left", "right");
    static final Set<String> RESULT_PLACES = Set.of("workspace", "chat");
    static final Set<String> SWITCHES = Set.of("on", "off");
    static final Set<String> START_APP_VIEWS = Set.of("normal", "fill", "fullscreen");
    static final Set<String> EFFORTS = Set.of("none", "low", "medium", "high");
    static final Set<String> RECENT_APP_COUNTS = Set.of("0", "3", "5", "8");
    static final Set<String> VOICE_LOGOS = Set.of("shown", "hidden");
    // 차이가 재어지는 것만 둔다. 모델에게 주는 말은 화면의 voice/tones.ts 다.
    static final Set<String> VOICE_TONES = Set.of("plain", "calm", "bright", "fast");
    static final Set<String> VOICE_WHILE_PRESENTINGS = Set.of("closed", "open");
    static final Set<String> ORCHESTRATORS = Set.of("native", "claude", "codex");
    /** 고를 수 있는 값이 정해진 키의 값들, 정해지지 않은 키(시간대·모델)는 빈 목록 — 화면 밖의 읽는 쪽이 칸의 선택지로 쓴다. */
    public static List<String> choicesOf(String key) {
        Set<String> values = switch (key) {
            case LANGUAGE -> LANGUAGES;
            case THEME -> THEMES;
            case TIME_DISPLAY -> TIME_DISPLAYS;
            case CLOCK -> CLOCKS;
            case CHAT_SIDE -> CHAT_SIDES;
            case RESULT_PLACE -> RESULT_PLACES;
            case FOLLOW_UPS, DEFAULT_CHAT -> SWITCHES;
            case ORCHESTRATOR -> ORCHESTRATORS;
            case RECENT_APPS -> RECENT_APP_COUNTS;
            case VOICE_LOGO -> VOICE_LOGOS;
            case VOICE_WHILE_PRESENTING -> VOICE_WHILE_PRESENTINGS;
            case VOICE_NAME -> Voices.BY_NAME.keySet();
            case VOICE_TONE -> VOICE_TONES;
            case VOICE_TAKING_ON -> VoiceWaitingSetting.TAKING_ON;
            case START_APP_VIEW -> START_APP_VIEWS;
            case EFFORT -> EFFORTS;
            default -> Set.of();
        };
        return values.stream().sorted().toList();
    }

    /** 고를 수 있는 목소리마다 어떻게 들리는지 — "Kore: woman, firm; …". */
    public static String voicesInWords() {
        return Voices.BY_NAME.entrySet().stream().map(v -> v.getKey() + ": " + v.getValue()).collect(Collectors.joining("; "));
    }

    // 참·거짓 설정도 글자로 둔다 — 줄은 키·값 글자 하나다. wire 의 JSON boolean 은 면이 옮긴다.
    static final Set<String> BOOLEANS = Set.of("true", "false");
    static final Set<String> BOOLEAN_KEYS = Set.of(ANSWER_SQL_FOLDED, DB_COLUMN_LABELS);
    // 대화 칸의 폭 — 화면이 끌어 놓은 CSS 길이(정수 px) 그대로 `--chat-pane-width` 에 심는다. 상한·하한은 화면의 CSS 가 건다.
    private static final Pattern PIXELS = Pattern.compile("[1-9][0-9]{0,4}px");
    // web_quvi 는 끌어 놓은 폭을 계산된 그대로(소수 px) 적는다 — 읽을 때 정수 px 로 접는다.
    private static final Pattern FRACTIONAL_PIXELS = Pattern.compile("([1-9][0-9]{0,4})\\.([0-9]+)px");
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9-]{1,36}");

    // 허용 키를 코드가 고정한다 — 열어 두면 사람마다 줄이 끝없이 늘고 읽을 때마다 전부 읽는다. 시간대는 고정 집합이 아니라
    // 이 JVM 이 아는 지역 이름(Asia/Seoul)이다 — 오프셋 글자(+09:00)는 여름 시간을 따르지 못해 받지 않는다.
    static final Map<String, Predicate<String>> VALUES = Map.ofEntries(
            Map.entry(LANGUAGE, LANGUAGES::contains),
            Map.entry(THEME, THEMES::contains),
            Map.entry(TIME_DISPLAY, TIME_DISPLAYS::contains),
            Map.entry(CLOCK, CLOCKS::contains),
            Map.entry(TIME_ZONE, ZoneId.getAvailableZoneIds()::contains),
            Map.entry(CHAT_SIDE, CHAT_SIDES::contains),
            Map.entry(RESULT_PLACE, RESULT_PLACES::contains),
            Map.entry(FOLLOW_UPS, SWITCHES::contains),
            Map.entry(DEFAULT_CHAT, SWITCHES::contains),
            Map.entry(START_APP_VIEW, START_APP_VIEWS::contains),
            Map.entry(QUIET_HOURS, QuietHours::valid),
            Map.entry(AWAY, AwayDays::valid),
            Map.entry(RECENT_APPS, RECENT_APP_COUNTS::contains),
            Map.entry(VOICE_KEY, VoiceKeySetting::valid),
            Map.entry(VOICE_LOGO, VOICE_LOGOS::contains),
            Map.entry(VOICE_WHILE_PRESENTING, VOICE_WHILE_PRESENTINGS::contains),
            Map.entry(VOICE_NAME, Voices.BY_NAME::containsKey),
            Map.entry(VOICE_TONE, VOICE_TONES::contains),
            Map.entry(VOICE_TAKING_ON, VoiceWaitingSetting.TAKING_ON::contains),
            Map.entry(VOICE_STILL_AFTER, VoiceWaitingSetting::secondsOrOff),
            Map.entry(VOICE_STILL_EVERY, VoiceWaitingSetting::secondsOrOff),
            Map.entry(EFFORT, EFFORTS::contains),
            Map.entry(ORCHESTRATOR, ORCHESTRATORS::contains),
            Map.entry(ANSWER_SQL_FOLDED, BOOLEANS::contains),
            Map.entry(DB_COLUMN_LABELS, BOOLEANS::contains),
            Map.entry(CHAT_PANE_WIDTH, value -> PIXELS.matcher(value).matches()),
            Map.entry(LLM_MODEL, value -> MODEL_ID.matcher(value).matches()));

    // 채팅 화면 설정 줄에 두는 키 — quvi-data 의 키 이름이다. web_quvi 에 없는 설정도 같은 꼴(snake_case)로 둔다.
    // 트랩: 'theme' 은 여기 두지 않는다 — quvi-data 는 기동마다 그 키의 줄을 계정 줄로 옮기고 지운다.
    static final Map<String, String> STORED_KEYS = Map.ofEntries(
            Map.entry(CHAT_SIDE, "chat_side"),
            Map.entry(RESULT_PLACE, "result_place"),
            Map.entry(FOLLOW_UPS, "follow_ups"),
            Map.entry(DEFAULT_CHAT, "default_chat"),
            Map.entry(START_APP_VIEW, "start_app_view"),
            Map.entry(QUIET_HOURS, "quiet_hours"),
            Map.entry(AWAY, "away"),
            Map.entry(RECENT_APPS, "recent_apps"),
            Map.entry(VOICE_KEY, "voice_key"),
            Map.entry(VOICE_LOGO, "voice_logo"),
            Map.entry(VOICE_WHILE_PRESENTING, "voice_while_presenting"),
            Map.entry(VOICE_NAME, "voice_name"),
            Map.entry(VOICE_TONE, "voice_tone"),
            Map.entry(VOICE_TAKING_ON, "voice_taking_on"),
            Map.entry(VOICE_STILL_AFTER, "voice_still_after"),
            Map.entry(VOICE_STILL_EVERY, "voice_still_every"),
            Map.entry(CHAT_PANE_WIDTH, "chat_pane_width"),
            Map.entry(DB_COLUMN_LABELS, "db_column_labels"),
            Map.entry(ANSWER_SQL_FOLDED, "answer_sql_folded"),
            Map.entry(TIME_DISPLAY, "time_display"),
            Map.entry(CLOCK, "clock"),
            Map.entry(TIME_ZONE, "time_zone"),
            Map.entry(LLM_MODEL, "llm_model"),
            Map.entry(ORCHESTRATOR, "orchestrator"));
    // quvi-data 의 밝기 값은 WHITE·BLACK 이다.
    private static final Map<String, String> THEME_STORED = Map.of("light", "WHITE", "dark", "BLACK");
    private static final Map<String, String> THEME_READ = Map.of("WHITE", "light", "BLACK", "dark");

    private record AccountColumn(Function<QuringUserScreenChoice, String> read,
                                 BiConsumer<QuringUserScreenChoice, String> write,
                                 Function<String, String> toStored, Function<String, String> fromStored) {
    }

    private static final Map<String, AccountColumn> ACCOUNT_COLUMNS = Map.of(
            LANGUAGE, new AccountColumn(QuringUserScreenChoice::getUiLanguage, QuringUserScreenChoice::chooseLanguage,
                    Function.identity(), Function.identity()),
            THEME, new AccountColumn(QuringUserScreenChoice::getUiTheme, QuringUserScreenChoice::chooseTheme,
                    theme -> THEME_STORED.get(PALETTES.getOrDefault(theme, theme)), THEME_READ::get),
            EFFORT, new AccountColumn(QuringUserScreenChoice::getEffortPresetDefault,
                    QuringUserScreenChoice::chooseEffort, Function.identity(), Function.identity()));

    private final QuringUserSettingRepository repository;
    private final QuringUserScreenChoiceRepository accounts;
    private final TransactionTemplate tx;

    UserSettingService(QuringUserSettingRepository repository, QuringUserScreenChoiceRepository accounts,
                       PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.accounts = accounts;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 그 사람이 고른 값만 — 고르지 않은 키는 없다. */
    public Map<String, String> chosen(PersonKey person) {
        Map<String, String> chosen = new LinkedHashMap<>();
        tx.executeWithoutResult(status -> {
            accounts.findById(person.userId()).ifPresent(row -> ACCOUNT_COLUMNS.forEach((key, column) -> {
                String stored = column.read().apply(row);
                String value = stored == null ? null : column.fromStored().apply(stored);
                if (value != null && VALUES.get(key).test(value)) {
                    chosen.put(key, value);
                }
            }));
            Map<String, String> byStored = new LinkedHashMap<>();
            STORED_KEYS.forEach((key, stored) -> byStored.put(stored, key));
            for (QuringUserSetting row : repository.findByUserId(person.userId())) {
                if (PALETTE_STORED.equals(row.getSettingKey()) && row.getUserId().equals(person.userId())) {
                    // web_quvi 가 밝기만 바꿨으면 그 밝기가 이긴다 — 밝기가 어긋난 팔레트는 보지 않는다.
                    String scheme = PALETTES.get(row.getSettingValue());
                    if (scheme != null && scheme.equals(chosen.get(THEME))) {
                        chosen.put(THEME, row.getSettingValue());
                    }
                    continue;
                }
                String key = byStored.get(row.getSettingKey());
                String value = CHAT_PANE_WIDTH.equals(key) ? wholePixels(row.getSettingValue()) : row.getSettingValue();
                // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 줄도 찾힌다 — 그 사람의 줄만 본다.
                if (key != null && row.getUserId().equals(person.userId()) && VALUES.get(key).test(value)) {
                    chosen.put(key, value);
                }
            }
        });
        return chosen;
    }

    /** 그 사람이 고른 시간대, 고르지 않았으면 {@link #PRODUCT_ZONE} — 브라우저가 없는 부름이 날짜를 세는 곳이다. */
    public ZoneId zone(PersonKey person) {
        String chosen = chosen(person).get(TIME_ZONE);
        return chosen == null ? PRODUCT_ZONE : ZoneId.of(chosen);
    }

    /**
     * 허용 키·값을 모두 확인한 뒤에야 쓴다 — 하나라도 어긋나면 아무것도 저장하지 않는다. 값이 null 인 키는 고르지 않은 것으로
     * 되돌린다(줄을 지우거나 칸을 비운다) — 시간대를 브라우저에 다시 맡길 때 아무것도 남지 않게.
     *
     * @throws SettingRejectedException 허용 밖의 키 또는 값
     */
    public void save(PersonKey person, Map<String, String> changes) {
        for (Map.Entry<String, String> change : changes.entrySet()) {
            Predicate<String> allowed = VALUES.get(change.getKey());
            if (allowed == null) {
                throw new SettingRejectedException("unknown setting key");
            }
            if (change.getValue() != null && !allowed.test(change.getValue())) {
                throw new SettingRejectedException("value of " + change.getKey() + " is not allowed");
            }
        }
        changes.forEach((key, value) -> {
            AccountColumn column = ACCOUNT_COLUMNS.get(key);
            if (column != null) {
                tx.executeWithoutResult(status -> writeAccount(person, column, value));
                if (THEME.equals(key)) {
                    savePalette(person, PALETTES.containsKey(value == null ? "" : value) ? value : null);
                }
            } else if (value == null) {
                forget(person, STORED_KEYS.get(key));
            } else {
                upsert(person, STORED_KEYS.get(key), value);
            }
        });
    }

    private void savePalette(PersonKey person, String palette) {
        if (palette == null) {
            forget(person, PALETTE_STORED);
        } else {
            upsert(person, PALETTE_STORED, palette);
        }
    }

    private void forget(PersonKey person, String storedKey) {
        tx.executeWithoutResult(status -> repository.findByUserIdAndSettingKey(person.userId(), storedKey)
                .ifPresent(repository::delete));
    }

    // quvi-data 의 계정 삭제와 같은 것을 지운다 — 같은 id 의 새 계정이 옛 선호를 물려받지 않게.
    @Override
    public void accountDeleted(String userId) {
        tx.executeWithoutResult(status -> {
            repository.deleteByUserId(userId);
            accounts.findById(userId).ifPresent(row -> {
                ACCOUNT_COLUMNS.values().forEach(column -> column.write().accept(row, null));
                accounts.save(row);
            });
        });
    }

    // 계정 줄이 없는 사람(지워진 계정)의 선호는 둘 자리가 없다 — 쓰지 않는다.
    private void writeAccount(PersonKey person, AccountColumn column, String value) {
        Optional<QuringUserScreenChoice> row = accounts.findById(person.userId());
        row.ifPresent(r -> {
            column.write().accept(r, value == null ? null : column.toStored().apply(value));
            accounts.save(r);
        });
    }

    // 같은 값을 두 인스턴스(또는 web_quvi)가 동시에 처음 적으면 한쪽이 (사람, 키) 유일 제약에 진다 — 그때는 이미 그 줄이 있으니 한 번 더
    // 고치면 된다.
    private void upsert(PersonKey person, String storedKey, String value) {
        try {
            tx.executeWithoutResult(status -> write(person, storedKey, value));
        } catch (DataIntegrityViolationException e) {
            tx.executeWithoutResult(status -> write(person, storedKey, value));
        }
    }

    private void write(PersonKey person, String storedKey, String value) {
        LocalDateTime now = LocalDateTime.now(Clock.systemUTC());
        repository.findByUserIdAndSettingKey(person.userId(), storedKey)
                .ifPresentOrElse(existing -> {
                    existing.change(value, now);
                    repository.save(existing);
                }, () -> repository.save(QuringUserSetting.builder()
                        .userId(person.userId())
                        .settingKey(storedKey).settingValue(value).updatedAt(now).build()));
    }

    private static String wholePixels(String value) {
        Matcher fractional = FRACTIONAL_PIXELS.matcher(value);
        if (!fractional.matches()) {
            return value;
        }
        return Math.round(Double.parseDouble(fractional.group(1) + "." + fractional.group(2))) + "px";
    }
}
