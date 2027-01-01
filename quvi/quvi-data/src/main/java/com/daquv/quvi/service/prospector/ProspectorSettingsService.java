package com.daquv.quvi.service.prospector;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Mode;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Resolved;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Schedule;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.ProspectorWatermark;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ProspectorWatermarkRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Prospector 설정과 진행의 저장소 — Universe 기본값과 훑은 자리는 Universe 설정 행의 컬럼, Universe Admin 의 자기 turn 항목은 그
 * 사람의 계정 행 컬럼, 사람마다 읽은 자리는 자기 table 의 행이다.
 *
 * <p>겹치기는 항목마다 따로다 — 채운 항목만 기본값을 덮는다. Universe Admin 역할이 없는 사람의 항목은 있어도 읽지 않는다:
 * 그 사람은 Suggestion 을 보지 못하므로 설정할 이유가 없고, 역할을 거둔 뒤 남은 항목이 계속 걸리면 안 된다.
 */
@Slf4j
@Service
public class ProspectorSettingsService implements UserDeletionParticipant {

    // 옛 항목 칸 — 기동 변환이 계정 행 컬럼으로 옮긴다. 옮기지 못하고 남은 칸은 계정을 지울 때 함께 지운다.
    static final String FIELD_OVERLAY = "overlay";
    // 칸(VARCHAR(4000))은 byte 로 잰다 — 바이트 길이 의미의 DBMS 에서 한글 모델 이름은 한 글자에 3바이트다.
    public static final int MAX_DEFAULT_JSON_BYTES = 4000;
    public static final int MAX_OVERLAY_JSON_BYTES = 4000;
    // UniverseDefault 의 켬 — settings 칸에는 싣지 않는다.
    private static final String ENABLED_KEY = "enabled";

    private final TextStoreService textStoreService;
    private final UserRepository userRepository;
    private final UserRoleService userRoleService;
    private final UniverseRepository universeRepository;
    private final UniverseConfigRepository universeConfigRepository;
    private final ProspectorWatermarkRepository watermarkRepository;
    // 서버 기본 zone 이어야 한다 — enabledAt 은 디스패처가 LocalDateTime.now() 로 잡은 now 와 견줘지는 경계라, UTC 로 바꾸면
    // 그 시차만큼 켜기 전 turn 을 읽거나 켠 뒤 turn 을 건너뛴다.
    private final Clock clock;

    @Autowired
    public ProspectorSettingsService(TextStoreService textStoreService, UserRepository userRepository,
                                     UserRoleService userRoleService, UniverseRepository universeRepository,
                                     UniverseConfigRepository universeConfigRepository,
                                     ProspectorWatermarkRepository watermarkRepository) {
        this(textStoreService, userRepository, userRoleService, universeRepository, universeConfigRepository,
                watermarkRepository, Clock.systemDefaultZone());
    }

    ProspectorSettingsService(TextStoreService textStoreService, UserRepository userRepository,
                              UserRoleService userRoleService, UniverseRepository universeRepository,
                              UniverseConfigRepository universeConfigRepository,
                              ProspectorWatermarkRepository watermarkRepository, Clock clock) {
        this.textStoreService = textStoreService;
        this.userRepository = userRepository;
        this.userRoleService = userRoleService;
        this.universeRepository = universeRepository;
        this.universeConfigRepository = universeConfigRepository;
        this.watermarkRepository = watermarkRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public UniverseDefault readDefault(Long universeId) {
        if (universeId == null) return UniverseDefault.OFF;
        UniverseDefault stored = universeConfigRepository.findById(universeId)
                .map(ProspectorSettingsService::defaultOf).orElse(null);
        return stored == null ? UniverseDefault.OFF : withDefaults(stored);
    }

    /** 켜진 Universe 들 — 디스패처가 훑는다. */
    @Transactional(readOnly = true)
    public Map<Long, UniverseDefault> enabledUniverses() {
        Map<Long, UniverseDefault> out = new LinkedHashMap<>();
        for (UniverseConfig row : universeConfigRepository.findByProspectorEnabled(true)) {
            UniverseDefault d = defaultOf(row);
            if (d != null && d.enabled()) out.put(row.getUniverseId(), withDefaults(d));
        }
        return out;
    }

    /**
     * 기본값을 통째로 쓴다. 꺼짐에서 켬으로 바뀌는 순간을 {@code enabledAt} 으로 남긴다 — 그 전에 끝난 turn 은 읽지 않는다.
     * 다시 켜면 훑은 자리도 그 순간으로 돌아간다.
     */
    @Transactional
    public UniverseDefault saveDefault(Long universeId, UniverseDefault incoming) {
        if (universeId == null || incoming == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Prospector 기본값이 비었습니다.");
        }
        UniverseDefault before = readDefault(universeId);
        Set<ReadScope> scope = requireScope(incoming.scope());
        Schedule schedule = requireSchedule(incoming.schedule());
        Set<Suggestion.Kind> kinds = requireKinds(incoming.kinds());
        List<String> choices = cleanChoices(incoming.modelChoices());
        String modelName = Strings.stripToNull(incoming.modelName());
        boolean turningOn = incoming.enabled() && (!before.enabled() || before.enabledAt() == null);
        LocalDateTime enabledAt = turningOn ? LocalDateTime.now(clock) : before.enabledAt();
        UniverseDefault saved = new UniverseDefault(incoming.enabled(), scope, schedule, modelName, choices, kinds,
                enabledAt);
        String json = defaultJson(saved);
        universeConfigRepository.editRow(universeId, row -> {
            row.setProspectorEnabled(saved.enabled());
            row.setProspectorSettings(json);
            if (turningOn) {
                row.setProspectorCursorAt(null);
            }
        });
        return saved;
    }

    @Transactional(readOnly = true)
    public Overlay readOverlay(String userId) {
        if (userId == null) return Overlay.EMPTY;
        return userRepository.findLive(userId).map(ProspectorSettingsService::overlayOf).orElse(Overlay.EMPTY);
    }

    /**
     * 자기 turn 의 항목을 쓴다. 빈 항목은 기본값을 따른다는 뜻이고, 전부 비면 칸을 지운다. 모델은 그 Universe 의 기본값이 연
     * 목록 안에서만 고른다. 끈 것을 다시 켜면 켜진 Universe 마다 읽은 자리를 그 순간으로 민다 — 끈 동안 끝난 turn 은 읽지 않는다.
     */
    @Transactional
    public Overlay saveOverlay(String userId, Long universeId, Overlay incoming) {
        if (userId == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        Overlay in = incoming == null ? Overlay.EMPTY : incoming;
        String modelName = Strings.stripToNull(in.modelName());
        if (modelName != null && !readDefault(universeId).modelChoices().contains(modelName)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Universe Admin 이 Prospector 에 연 모델 목록에 없는 모델입니다: " + modelName);
        }
        Overlay cleaned = new Overlay(
                in.off(),
                in.scope() == null || in.scope().isEmpty() ? null : requireScope(in.scope()),
                in.schedule() == null || in.schedule().mode() == null ? null : requireSchedule(in.schedule()),
                modelName,
                in.kinds() == null || in.kinds().isEmpty() ? null : requireKinds(in.kinds()));
        String json = cleaned.isEmpty() ? null : overlayJson(cleaned);
        User user = userRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_AUTHENTICATED));
        boolean turningOn = Boolean.TRUE.equals(overlayOf(user).off()) && !Boolean.TRUE.equals(cleaned.off())
                && holdsUniverseAdmin(user);
        user.replaceProspectorOverlay(json);
        userRepository.save(user);
        if (turningOn) {
            // 디스패처는 끈 사람의 turn 을 본 sweep 에서만 읽은 자리를 민다 — 마지막 그 sweep 뒤에 끝난 turn 이 켜자마자 읽히지 않게.
            LocalDateTime now = LocalDateTime.now(clock);
            for (UniverseConfig row : universeConfigRepository.findByProspectorEnabled(true)) {
                LocalDateTime current = watermark(row.getUniverseId(), userId);
                if (current == null || current.isBefore(now)) writeWatermark(row.getUniverseId(), userId, now);
            }
        }
        return json == null ? Overlay.EMPTY : cleaned;
    }

    /** 이 사람의 turn 에 걸리는 값. 기본값이 꺼졌으면 항목과 무관하게 꺼짐이다. */
    @Transactional(readOnly = true)
    public Resolved resolve(String userId, UniverseDefault universeDefault) {
        User user = userId == null ? null : userRepository.findLive(userId).orElse(null);
        Overlay overlay = user != null && holdsUniverseAdmin(user) ? overlayOf(user) : Overlay.EMPTY;
        return layer(universeDefault, overlay);
    }

    /** 겹치기 그 자체 — 항목마다 채운 쪽이 이긴다. */
    public static Resolved layer(UniverseDefault d, Overlay o) {
        if (d == null || !d.enabled() || (o != null && Boolean.TRUE.equals(o.off()))) {
            return Resolved.off();
        }
        Overlay overlay = o == null ? Overlay.EMPTY : o;
        String model = overlay.modelName() != null && d.modelChoices() != null
                && d.modelChoices().contains(overlay.modelName()) ? overlay.modelName() : d.modelName();
        return new Resolved(true,
                overlay.scope() != null ? overlay.scope() : d.scope(),
                overlay.schedule() != null ? overlay.schedule() : d.schedule(),
                model,
                overlay.kinds() != null ? overlay.kinds() : d.kinds());
    }

    /** Universe Admin 의 일을 하는 사람인가 — System Admin 도 그 일을 한다. */
    @Transactional(readOnly = true)
    public boolean holdsUniverseAdmin(String userId) {
        if (userId == null) return false;
        User user = userRepository.findLive(userId).orElse(null);
        return user != null && holdsUniverseAdmin(user);
    }

    private boolean holdsUniverseAdmin(User user) {
        Set<QuviRole> roles = userRoleService.rolesOf(user);
        return roles.contains(QuviRole.UNIVERSE_ADMIN) || roles.contains(QuviRole.SYSTEM_ADMIN);
    }

    // ── 진행 ──────────────────────────────────────────────────────────────────

    /** 이 사람의 이 Universe turn 을 어디까지 읽었나. 없으면 null. */
    @Transactional(readOnly = true)
    public LocalDateTime watermark(Long universeId, String userId) {
        // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 정확히 이 사람의 것만 쓴다.
        return watermarkRepository.findByUniverseIdAndUserId(universeId, userId)
                .filter(w -> w.getUserId().equals(userId)).map(ProspectorWatermark::getReadAt).orElse(null);
    }

    // 쓰는 쪽은 Prospector lease 를 쥔 디스패처와 자기 Prospector 를 다시 켜는 저장뿐이다. 둘이 같은 행을 처음 INSERT 하며
    // 겨루면 한쪽이 기본키에서 실패한다 — 디스패처는 다음 tick 에 다시 쓰고, 켜는 저장은 다시 하면 된다.
    @Transactional
    public void writeWatermark(Long universeId, String userId, LocalDateTime at) {
        if (watermarkRepository.move(universeId, userId, at) == 0) {
            watermarkRepository.insert(universeId, userId, at);
        }
    }

    /** 이 Universe 에서 훑기를 시작할 자리 — 그 뒤에 범위에 든 turn 만 본다. 없으면 null. */
    @Transactional(readOnly = true)
    public LocalDateTime cursor(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getProspectorCursorAt).orElse(null);
    }

    @Transactional
    public void writeCursor(Long universeId, LocalDateTime at) {
        universeConfigRepository.editRow(universeId, row -> row.setProspectorCursorAt(at));
    }

    /** 해체 요약 — 저장한 Universe 기본값이 있는가. 기본값과 훑은 자리는 Universe 설정 행과 함께 간다. */
    @Transactional(readOnly = true)
    public boolean hasUniverseEntry(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getProspectorSettings).isPresent();
    }

    /** 해체 요약 — {@link #deleteUniverse} 가 지울 그 Universe 의 읽은 자리 수(사람마다 하나). */
    @Transactional(readOnly = true)
    public long watermarkCount(Long universeId) {
        return watermarkRepository.countByUniverseId(universeId);
    }

    /** 해체 — 옛 칸과 그 Universe 의 읽은 자리를 지운다. 기본값은 Universe 설정 행과 함께 간다. 사람의 항목은 사람의 것이라 남는다. */
    @Transactional
    public void deleteUniverse(Long universeId) {
        textStoreService.deleteByEntity(TextStoreEntityType.PROSPECTOR, String.valueOf(universeId));
        watermarkRepository.clearUniverse(universeId);
        // 기동 보정이 아직 옮기지 못한 배포의 옛 읽은 자리 칸("{universeId}:{userId}").
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.PROSPECTOR, universeId + ":");
    }

    // ── 검사 ──────────────────────────────────────────────────────────────────

    static Set<ReadScope> requireScope(Set<ReadScope> scope) {
        if (scope == null || scope.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "읽을 범위를 하나 이상 고르세요.");
        }
        if (scope.contains(ReadScope.ALL) && scope.size() > 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'모든 turn' 은 다른 범위와 함께 고를 수 없습니다.");
        }
        return EnumSet.copyOf(scope);
    }

    static Schedule requireSchedule(Schedule schedule) {
        if (schedule == null || schedule.mode() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "주기를 고르세요.");
        }
        if (schedule.mode() == Mode.AT_TIME) {
            if (schedule.time() == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "시각은 HH:mm 입니다: " + schedule.at());
            }
            return new Schedule(schedule.mode(), schedule.time().toString());
        }
        return new Schedule(schedule.mode(), null);
    }

    static Set<Suggestion.Kind> requireKinds(Set<Suggestion.Kind> kinds) {
        if (kinds == null || kinds.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Suggestion 종류를 하나 이상 고르세요.");
        }
        return EnumSet.copyOf(kinds);
    }

    private static List<String> cleanChoices(List<String> choices) {
        if (choices == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String c : choices) {
            String v = Strings.stripToNull(c);
            if (v != null) out.add(v);
        }
        return new ArrayList<>(out);
    }

    // 옛 칸이나 손으로 고친 칸이 빈 항목을 들고 있어도 읽기가 서지 않게 기본값으로 채운다.
    private static UniverseDefault withDefaults(UniverseDefault d) {
        UniverseDefault off = UniverseDefault.OFF;
        return new UniverseDefault(d.enabled(),
                d.scope() == null || d.scope().isEmpty() ? off.scope() : d.scope(),
                d.schedule() == null || d.schedule().mode() == null ? off.schedule() : d.schedule(),
                Strings.stripToNull(d.modelName()),
                d.modelChoices() == null ? List.of() : d.modelChoices(),
                d.kinds() == null || d.kinds().isEmpty() ? off.kinds() : d.kinds(),
                d.enabledAt());
    }

    /** Universe 설정 행의 {@code prospector_settings} 칸에 쓸 모양 — 칸에 들지 않으면 거절한다. */
    public static String defaultJson(UniverseDefault d) {
        String json = settingsJson(d);
        if (Utf8Text.exceedsBytes(json, MAX_DEFAULT_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Prospector 기본값이 너무 깁니다. 고를 수 있는 모델 목록을 줄여 주세요.");
        }
        return json;
    }

    /** Universe 설정 행의 {@code prospector_settings} 칸의 모양 그대로 — 켬은 따로 컬럼이라 싣지 않는다. 길이는 재지 않는다. */
    public static String settingsJson(UniverseDefault d) {
        try {
            // enabledAt(LocalDateTime) 때문에 JavaTimeModule 이 든 mapper 여야 한다 — DEFAULT 면 켬 저장이 실패한다.
            ObjectNode node = JsonMappers.DATE_AS_STRING.valueToTree(d);
            node.remove(ENABLED_KEY);
            return JsonMappers.DATE_AS_STRING.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException("Prospector 기본값을 쓰지 못했다: " + e.getMessage(), e);
        }
    }

    /** 계정 행의 {@code prospector_overlay} 칸에 쓸 모양 — 칸에 들지 않으면 거절한다. */
    public static String overlayJson(Overlay o) {
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("Prospector 항목을 쓰지 못했다: " + e.getMessage(), e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_OVERLAY_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Prospector 항목이 너무 깁니다. 더 짧은 이름의 모델을 골라 주세요.");
        }
        return json;
    }

    private static Overlay overlayOf(User user) {
        Overlay stored = parse(user.getProspectorOverlay(), Overlay.class, overlayId(user.getUserId()), FIELD_OVERLAY);
        return stored == null ? Overlay.EMPTY : stored;
    }

    // 켬은 컬럼에서 읽는다 — 옛 칸을 그대로 옮긴 행의 JSON 에 켬이 남아 있어도 디스패처가 고른 것과 읽은 것이 갈리지 않는다.
    private static UniverseDefault defaultOf(UniverseConfig row) {
        String id = String.valueOf(row.getUniverseId());
        UniverseDefault d = parse(row.getProspectorSettings(), UniverseDefault.class, id, "default");
        if (d == null) return null;
        return new UniverseDefault(Boolean.TRUE.equals(row.getProspectorEnabled()), d.scope(), d.schedule(), d.modelName(), d.modelChoices(), d.kinds(),
                d.enabledAt());
    }

    // 못 읽은 칸은 없는 칸으로 읽는다 — 꺼짐이 기본이라 잘못 읽은 값으로 도는 쪽이 못 도는 쪽보다 비싸다.
    private static <T> T parse(String json, Class<T> type, String entityId, String field) {
        if (json == null || json.isBlank()) return null;
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, type);
        } catch (Exception e) {
            log.warn("Prospector 설정을 읽지 못했다 (없는 것으로 본다): entityId={}, field={}, {}", entityId, field,
                    e.getMessage());
            return null;
        }
    }

    /**
     * 계정을 지울 때 — Universe 마다의 읽은 자리. 정확한 id 로 지운다(접두로 지우면 남의 것이 걸린다). 겹치기는 계정 행과 함께
     * 비워진다.
     */
    @Override
    public void purgeForUserDeletion(String userId) {
        userRepository.findLive(userId).ifPresent(user -> {
            user.replaceProspectorOverlay(null);
            userRepository.save(user);
        });
        // 기동 변환이 옮기지 못하고 남긴 옛 겹치기 칸.
        textStoreService.deleteByEntity(TextStoreEntityType.PROSPECTOR, overlayId(userId));
        watermarkRepository.findByUserId(userId).stream()
                .filter(w -> w.getUserId().equals(userId))
                .forEach(w -> watermarkRepository.clear(w.getUniverseId(), w.getUserId()));
        // 기동 보정이 아직 옮기지 못한 배포의 옛 읽은 자리 칸.
        List<String> watermarks = universeRepository.findAll().stream()
                .map(u -> watermarkId(u.getUniverseId(), userId)).toList();
        if (!watermarks.isEmpty()) {
            textStoreService.deleteByEntityIds(TextStoreEntityType.PROSPECTOR, watermarks);
        }
    }

    static String overlayId(String userId) {
        return "u:" + userId;
    }

    static String watermarkId(Long universeId, String userId) {
        return universeId + ":" + userId;
    }
}
