package com.daquv.quvi.migration.boot;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 행과 수명이 같은 짧은 값을 text_store 에서 그 행의 컬럼으로 한 번 옮긴다 — 계정의 Signup Code·링크 진입 허락, DB Source 의
 * Execute as subject, binding 의 Fallback Policy Name, Universe 설정 네 가지. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지
 * 않는다. 옛 text_store 행은 지우지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 해체 중인 Universe 의 값은
 * 옮기지 않는다(옮기면 주인 없는 설정 행이 생긴다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TextStoreOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "text-store-owned-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String SIGNUP_ORIGIN_FIELD = "signupCodeId";
    static final String LINK_ENTRY_FIELD = "allowed";
    static final String EXECUTE_AS_FIELD = "executeAs";
    static final String MASK_POLICY_FALLBACK_FIELD = "name";
    static final String BRANCH_AUTO_CLOSE_FIELD = "body";
    static final String STARTER_QUESTION_DRAW_FIELD = "body";
    static final String ASSIGNMENT_FIELD = "condition";

    // 새 컬럼의 크기 — DBMS 에 따라 byte 로 센다.
    private static final int ROLE_TEMPLATE_MAX_BYTES = 500;
    private static final int MASK_POLICY_NAME_MAX_BYTES = 200;
    private static final int WEB_SEARCH_BACKEND_MAX_BYTES = 50;
    private static final int WEB_SEARCH_NAME_MAX_BYTES = 255;
    private static final int ASSIGNMENT_MAX_BYTES = 4000;

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final UserRepository userRepository;
    private final DbSourceRepository dbSourceRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final PlatformTransactionManager transactionManager;

    // 끝 표시는 서면 지워지지 않는다 — 한 번 본 뒤에는 다시 묻지 않는다.
    private volatile boolean markerSeen;

    /**
     * 이 연결의 Execute as 설정이 아직 옛 자리에만 있을 수 있는가 — 끝 표시가 서기 전이고 옛 행이 있을 때다. 읽는 쪽은 이때 컬럼의
     * 빈 값을 "꺼짐" 으로 읽지 말고 실행을 거부해야 한다. 변환이 실패한 기동, 웹 서버가 뜬 뒤 변환이 끝나기까지의 구간이 여기 든다.
     */
    public boolean executeAsStillInOldPlace(Long connectionId) {
        if (markerSeen) {
            return false;
        }
        if (startupCorrections.done(MARKER_ID)) {
            markerSeen = true;
            return false;
        }
        return textStoreService.exists(TextStoreEntityType.DB_CONNECTION, String.valueOf(connectionId), EXECUTE_AS_FIELD);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        Progress progress = new Progress(new TransactionTemplate(transactionManager));
        progress.step("signupOrigins", this::signupOrigins);
        progress.step("linkEntries", this::linkEntries);
        // 연결마다 따로 — 한 연결의 행을 읽지 못해도 나머지 연결의 Execute as subject 는 옮겨진다. 못 옮긴 연결은 읽는 쪽이
        // 실행을 거부하고(executeAsStillInOldPlace), 다음 기동이 다시 시도한다.
        Map<String, String> executeAsStored = progress.read("executeAs 목록",
                () -> stored(TextStoreEntityType.DB_CONNECTION, EXECUTE_AS_FIELD), Map.of());
        for (Map.Entry<String, String> e : executeAsStored.entrySet()) {
            progress.step("executeAs connId=" + e.getKey(), () -> executeAs(e.getKey(), e.getValue()));
        }
        progress.step("maskPolicyFallbacks", this::maskPolicyFallbacks);
        progress.step("universeSettings", this::universeSettings);
        if (progress.complete) {
            progress.step("끝 표시", () -> {
                startupCorrections.markDone(MARKER_ID);
                return 0;
            });
        }
        if (!progress.complete) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 이미 옮긴 값은 비어 있는 칸만 채우므로 다시 돌아도 같다.
            log.error("[TextStoreOwnedColumns] 일부를 옮기지 못함 — 옮긴 {}개는 남기고 다음 기동이 나머지를 다시 시도한다", progress.moved);
            return;
        }
        log.info("[TextStoreOwnedColumns] text_store 값 {}개를 소유 행의 컬럼으로 옮김", progress.moved);
    }

    /** 단계마다 자기 트랜잭션이다 — 한 단계의 실패가 다른 단계에서 옮긴 값을 되돌리지 않는다. */
    private static final class Progress {
        private final TransactionTemplate tx;
        private int moved;
        private boolean complete = true;

        Progress(TransactionTemplate tx) {
            this.tx = tx;
        }

        <T> T read(String name, Supplier<T> work, T fallback) {
            try {
                return tx.execute(status -> work.get());
            } catch (RuntimeException e) {
                complete = false;
                log.error("[TextStoreOwnedColumns] {} 를 읽지 못함", name, e);
                return fallback;
            }
        }

        void step(String name, Supplier<Integer> work) {
            try {
                Integer n = tx.execute(status -> work.get());
                moved += n == null ? 0 : n;
            } catch (RuntimeException e) {
                complete = false;
                log.error("[TextStoreOwnedColumns] {} 를 옮기지 못함", name, e);
            }
        }
    }

    private int signupOrigins() {
        int moved = 0;
        for (Map.Entry<String, String> e : stored(TextStoreEntityType.SIGNUP_ORIGIN, SIGNUP_ORIGIN_FIELD).entrySet()) {
            Long codeId = parseLong(e.getValue());
            if (codeId == null) continue;
            moved += userRepository.findLive(e.getKey())
                    .filter(user -> user.getSignupCodeId() == null)
                    .map(user -> {
                        user.adoptFormerSignupCode(codeId);
                        return 1;
                    }).orElse(0);
        }
        return moved;
    }

    // 행이 있으면 허락이었다 — 본문은 보지 않는다.
    private int linkEntries() {
        int moved = 0;
        for (String userId : stored(TextStoreEntityType.USER_LINK_ENTRY, LINK_ENTRY_FIELD).keySet()) {
            moved += userRepository.findLive(userId)
                    .filter(user -> !user.isLinkEntryAllowed())
                    .map(user -> {
                        user.adoptFormerLinkEntry();
                        return 1;
                    }).orElse(0);
        }
        return moved;
    }

    /**
     * 읽을 수 없던 설정은 "켜짐, 서식 없음" 으로 옮긴다 — 읽는 쪽이 그 모습을 읽을 수 없는 설정으로 보고 실행을 거부한다.
     * 꺼짐으로 옮기면 켜졌다고 믿는 연결의 실행이 연결 계정의 넓은 권한으로 조용히 나간다.
     */
    private int executeAs(String connectionKey, String json) {
        Long connectionId = parseLong(connectionKey);
        if (connectionId == null) return 0;
        ExecuteAsSettingDto setting = parseExecuteAs(connectionId, json);
        if (setting != null && !setting.isEnabled()) return 0;
        return dbSourceRepository.findById(connectionId)
                .filter(row -> !Boolean.TRUE.equals(row.getExecuteAsEnabled()) && row.getExecuteAsRoleTemplate() == null)
                .map(row -> {
                    if (setting == null) {
                        row.applyExecuteAs(true, null, false);
                    } else {
                        row.applyExecuteAs(true, setting.roleTemplate().strip(), setting.isLowercase());
                    }
                    return 1;
                }).orElse(0);
    }

    /** @return 읽을 수 없으면 null — 켜진 설정의 서식이 비었거나 컬럼에 들어가지 않는 것도 읽을 수 없는 것이다 */
    private static ExecuteAsSettingDto parseExecuteAs(Long connectionId, String json) {
        try {
            ExecuteAsSettingDto setting = JsonMappers.DEFAULT.readValue(json, ExecuteAsSettingDto.class);
            if (!setting.isEnabled()) {
                return setting;
            }
            String template = setting.roleTemplate();
            if (template != null && !template.isBlank() && fits(template.strip(), ROLE_TEMPLATE_MAX_BYTES)) {
                return setting;
            }
        } catch (Exception ignored) {
            // 아래에서 함께 처리한다.
        }
        log.warn("[TextStoreOwnedColumns] connId={} 의 Execute as subject 설정을 읽을 수 없어 실행을 거부하는 모습으로 옮긴다",
                connectionId);
        return null;
    }

    private int maskPolicyFallbacks() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : stored(TextStoreEntityType.MASK_POLICY_FALLBACK, MASK_POLICY_FALLBACK_FIELD).entrySet()) {
            Long bindingId = parseLong(e.getKey());
            String name = strippedOrNull(e.getValue());
            if (bindingId == null || name == null) continue;
            if (!fits(name, MASK_POLICY_NAME_MAX_BYTES)) {
                log.warn("[TextStoreOwnedColumns] universeSourceId={} 의 Fallback Policy Name 이 컬럼보다 길어 옮기지 않는다", bindingId);
                continue;
            }
            moved += universeSourceRepository.findById(bindingId)
                    .filter(binding -> binding.getMaskPolicyFallbackName() == null)
                    .map(binding -> {
                        binding.nameMaskPolicyFallback(name);
                        return 1;
                    }).orElse(0);
        }
        return moved;
    }

    private int universeSettings() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : stored(TextStoreEntityType.BRANCH_AUTO_CLOSE, BRANCH_AUTO_CLOSE_FIELD).entrySet()) {
            Integer days = intAt(e.getValue(), "idleDays");
            if (days == null || days < 1) continue;
            moved += fill(e.getKey(), row -> row.getBranchAutoCloseDays() == null, row -> row.setBranchAutoCloseDays(days));
        }
        for (Map.Entry<String, String> e
                : stored(TextStoreEntityType.STARTER_QUESTION_DRAW, STARTER_QUESTION_DRAW_FIELD).entrySet()) {
            Integer count = intAt(e.getValue(), "count");
            if (count == null || count < 1) continue;
            int capped = Math.min(count, StarterQuestion.MAX_GOLD_DRAW);
            moved += fill(e.getKey(), row -> row.getStarterQuestionDrawCount() == null,
                    row -> row.setStarterQuestionDrawCount(capped));
        }
        moved += webSearch("backend", WEB_SEARCH_BACKEND_MAX_BYTES,
                row -> row.getWebSearchBackend() == null, UniverseConfig::setWebSearchBackend);
        moved += webSearch("model", WEB_SEARCH_NAME_MAX_BYTES,
                row -> row.getWebSearchModel() == null, UniverseConfig::setWebSearchModel);
        moved += webSearch("mcpTool", WEB_SEARCH_NAME_MAX_BYTES,
                row -> row.getWebSearchMcpTool() == null, UniverseConfig::setWebSearchMcpTool);
        for (Map.Entry<String, String> e : stored(TextStoreEntityType.UNIVERSE_ASSIGNMENT, ASSIGNMENT_FIELD).entrySet()) {
            String condition = strippedOrNull(e.getValue());
            if (condition == null) continue;
            if (!fits(condition, ASSIGNMENT_MAX_BYTES)) {
                // 조건이 사라지면 그 Universe 로 옮겨지던 사람이 종전 자리에 남는다 — 운영자가 다시 써야 한다.
                log.error("[TextStoreOwnedColumns] universeId={} 의 Assignment Condition 이 {} byte 를 넘어 옮기지 못했다"
                        + " — 다시 저장해야 한다", e.getKey(), ASSIGNMENT_MAX_BYTES);
                continue;
            }
            moved += fill(e.getKey(), row -> row.getAssignmentCondition() == null, row -> row.setAssignmentCondition(condition));
        }
        return moved;
    }

    private int webSearch(String field, int maxBytes, Predicate<UniverseConfig> empty,
                          BiConsumer<UniverseConfig, String> set) {
        int moved = 0;
        for (Map.Entry<String, String> e : stored(TextStoreEntityType.WEB_SEARCH, field).entrySet()) {
            String value = strippedOrNull(e.getValue());
            if (value == null) continue;
            if (!fits(value, maxBytes)) {
                log.warn("[TextStoreOwnedColumns] universeId={} 의 웹 검색 {} 값이 컬럼보다 길어 옮기지 않는다", e.getKey(), field);
                continue;
            }
            moved += fill(e.getKey(), empty, row -> set.accept(row, value));
        }
        return moved;
    }

    private int fill(String universeKey, Predicate<UniverseConfig> empty, Consumer<UniverseConfig> set) {
        Long universeId = parseLong(universeKey);
        if (universeId == null || universeId == UniverseConfig.DEPLOYMENT_ROW_ID
                || universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isEmpty()) {
            return 0;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        if (!empty.test(row)) {
            return 0;
        }
        set.accept(row);
        universeConfigRepository.save(row);
        return 1;
    }

    private Map<String, String> stored(TextStoreEntityType kind, String field) {
        return textStoreService.readAllByField(kind, field);
    }

    private static Integer intAt(String json, String key) {
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(json).path(key);
            return node.isInt() ? node.asInt() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parseLong(String s) {
        try {
            return s == null ? null : Long.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String strippedOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static boolean fits(String s, int maxBytes) {
        return s.getBytes(StandardCharsets.UTF_8).length <= maxBytes;
    }
}
