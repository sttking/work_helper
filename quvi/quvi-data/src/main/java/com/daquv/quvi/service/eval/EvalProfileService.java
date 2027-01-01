package com.daquv.quvi.service.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.eval.EvalProfileDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.access.PlaceholderFiller;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Eval Profile — Eval 가 Eval Case 를 돌릴 때 실행한 사람의 것 대신 싣는 이름 붙은 Request Attribute 한 벌.
 * Universe 마다 두고 Eval Case 는 이름으로 가리킨다.
 *
 * <p>값이 있는 곳은 여기뿐이다 — Eval Case·결과·run 조건에는 이름만 산다. 사람의 요청이 이 값을 실을 자리는
 * 없고 읽는 곳은 테스트 실행 경로뿐이다. 실서비스로 새면 고른 값으로 남의 행을 읽는 길이 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalProfileService {

    public static final int MAX_ATTRIBUTES = 50;
    public static final int MAX_VALUES = 200;
    public static final int MAX_VALUE_LENGTH = 1000;

    // text_store.field_name 과 Eval Case 의 eval_profile 이 VARCHAR(30) 이고, sheet 열·화면 선택이 이름으로 맞춘다.
    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,30}");
    // Access Rule placeholder 의 토큰 모양과 같다 — 이 밖의 이름은 어느 {{변수}} 에도 붙을 수 없다.
    public static final Pattern ATTRIBUTE_NAME = Pattern.compile(RequestAttributes.NAME);
    private static final String BODY_KEY = "attributes";
    private static final ObjectMapper JSON = JsonMappers.DEFAULT;
    private static final TypeReference<Map<String, Object>> BODY = new TypeReference<>() {};

    private final TextStoreService textStoreService;
    private final EvalCaseRepository evalCaseRepository;
    private final LayerVersionRepository layerVersionRepository;

    /** 이름 순. 못 읽는 행은 건너뛴다 — 그 이름을 가리킨 Eval Case 는 실행 전에 거부된다. */
    @Transactional(readOnly = true)
    public List<EvalProfileDto> list(Long universeId) {
        List<EvalProfileDto> out = new ArrayList<>();
        readAll(universeId).forEach((name, attributes) -> out.add(new EvalProfileDto(name, attributes)));
        return out;
    }

    @Transactional(readOnly = true)
    public Set<String> names(Long universeId) {
        return readAll(universeId).keySet();
    }

    /** 같은 이름이 있으면 덮어쓴다. 이름 변경은 없다 — Eval Case 쪽 참조가 어긋날 길을 두지 않는다. */
    @Transactional
    public EvalProfileDto save(Long universeId, String name, Map<String, Object> attributes) {
        String profile = requireName(name);
        Map<String, Object> normalized = normalizeAttributes(attributes);
        String json;
        try {
            json = JSON.writeValueAsString(Map.of(BODY_KEY, normalized));
        } catch (Exception e) {
            throw invalid("Eval Profile 을 저장할 수 없습니다: " + e.getMessage());
        }
        textStoreService.write(TextStoreEntityType.EVAL_PROFILE, String.valueOf(universeId), profile, json);
        return new EvalProfileDto(profile, normalized);
    }

    /**
     * 살아 있는 version(main·branch)의 Eval Case 가 가리키면 지우지 않는다. 지나간 version 의 사본은 다시 돌지
     * 않으므로 막지 않는다 — 막으면 한 번 쓴 Profile 은 영영 못 지운다.
     */
    @Transactional
    public void delete(Long universeId, String name) {
        String profile = requireName(name);
        long inUse = referencingCases(universeId, profile);
        if (inUse > 0) {
            throw invalid("Eval Profile '" + profile + "' 을(를) Eval Case " + inUse
                    + "개가 가리키고 있습니다. 그 Eval Case 의 Eval Profile 을 먼저 바꾸세요.");
        }
        textStoreService.deleteByField(TextStoreEntityType.EVAL_PROFILE, String.valueOf(universeId), profile);
    }

    @Transactional(readOnly = true)
    public Map<String, RequestAttributes> load(Long universeId) {
        Map<String, RequestAttributes> out = new LinkedHashMap<>();
        readAll(universeId).forEach((name, attributes) -> out.put(name, RequestAttributes.of(attributes)));
        return out;
    }

    /**
     * Eval Case 가 적을 이름으로 다듬는다.
     *
     * @return 비었으면 {@code ""}(가리키지 않음), {@code null} 이면 {@code null}(손대지 않음)
     * @throws BusinessException 등록되지 않은 이름
     */
    public static String normalizeCaseProfile(Set<String> registered, String raw) {
        if (raw == null) return null;
        String name = raw.trim();
        if (name.isEmpty()) return "";
        if (!registered.contains(name)) {
            throw invalid("등록되지 않은 Eval Profile 입니다: " + name);
        }
        return name;
    }

    /**
     * 등록 여부를 묻지 않고 다듬은 이름 — 파일이나 옛 자리에서 온 값이다. 비었거나 이름 규칙에 맞지 않으면 null 이다: 그런 이름의
     * Profile 은 있을 수 없고, Eval Case 행의 컬럼에도 들어가지 않는다.
     */
    public static String caseProfileOrNull(String raw) {
        String name = raw == null ? "" : raw.trim();
        return NAME.matcher(name).matches() ? name : null;
    }

    /** 실행 시점의 결정. {@code attributes} 가 null 이면 실행한 사람의 Request Attribute 로 돈다. */
    public record Resolved(String name, RequestAttributes attributes) {
        public static final Resolved NONE = new Resolved(null, null);
    }

    /** @throws BusinessException Eval Case 가 가리킨 Profile 이 없을 때 — 실행을 시작하지 않는다 */
    public static Resolved resolve(Map<String, RequestAttributes> profiles, String caseProfile) {
        if (caseProfile == null || caseProfile.isBlank()) return Resolved.NONE;
        String name = caseProfile.trim();
        RequestAttributes attributes = profiles.get(name);
        if (attributes == null) {
            throw invalid("Eval Case 가 가리키는 Eval Profile 이 없습니다: " + name);
        }
        return new Resolved(name, attributes);
    }

    private Map<String, Map<String, Object>> readAll(Long universeId) {
        if (universeId == null) {
            throw invalid("universeId 가 필요합니다.");
        }
        Map<String, String> rows = textStoreService.readByFieldPrefix(
                TextStoreEntityType.EVAL_PROFILE, String.valueOf(universeId), "");
        Map<String, Map<String, Object>> out = new TreeMap<>();
        rows.forEach((name, json) -> {
            try {
                Object attributes = JSON.readValue(json, BODY).get(BODY_KEY);
                if (attributes instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) map;
                    out.put(name, typed);
                    return;
                }
            } catch (Exception e) {
                // 값은 로그에 남기지 않는다 — 권한값이다.
                log.warn("Eval Profile '{}' 본문을 읽지 못해 건너뜀 (universeId={}): {}",
                        name, universeId, e.getClass().getSimpleName());
                return;
            }
            log.warn("Eval Profile '{}' 본문에 attributes 가 없어 건너뜀 (universeId={})", name, universeId);
        });
        return out;
    }

    /**
     * 저장 모양으로 — 값 하나는 문자열, 여럿은 문자열 목록, {@code null} 은 빈 목록. 이름 비교는 Request Attribute 와 같이
     * 표기를 무시하므로 접히는 두 이름은 저장 시점에 거부한다 — 실행 시점에는 둘 다 버려져 조용히 fail-closed 가 된다.
     */
    static Map<String, Object> normalizeAttributes(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            throw invalid("Eval Profile 에 Request Attribute 가 하나도 없습니다.");
        }
        if (raw.size() > MAX_ATTRIBUTES) {
            throw invalid("Eval Profile 에는 Request Attribute 를 " + MAX_ATTRIBUTES + "개까지 넣을 수 있습니다.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String name = entry.getKey() == null ? "" : entry.getKey().trim();
            if (!ATTRIBUTE_NAME.matcher(name).matches()) {
                throw invalid("Request Attribute 이름은 글자·숫자와 _ . : - 만 쓸 수 있습니다: " + entry.getKey());
            }
            if (!keys.add(RequestAttributes.normalize(name))) {
                throw invalid("Request Attribute 이름이 표기만 다르게 겹칩니다: " + name);
            }
            out.put(name, normalizeValue(name, entry.getValue()));
        }
        return out;
    }

    private static Object normalizeValue(String name, Object value) {
        if (value == null) return List.of();
        if (value instanceof Collection<?> collection) {
            if (collection.size() > MAX_VALUES) {
                throw invalid("Request Attribute 하나에 값은 " + MAX_VALUES + "개까지 넣을 수 있습니다: " + name);
            }
            List<String> list = new ArrayList<>(collection.size());
            for (Object element : collection) {
                list.add(scalar(name, element));
            }
            return list;
        }
        return scalar(name, value);
    }

    private static String scalar(String name, Object value) {
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw invalid("Request Attribute 값은 문자열·숫자 또는 그 목록이어야 합니다: " + name);
        }
        String text = value.toString();
        if (text.length() > MAX_VALUE_LENGTH) {
            throw invalid("Request Attribute 값은 " + MAX_VALUE_LENGTH + "자까지 넣을 수 있습니다: " + name);
        }
        // 실행 때 채우지 못하고 남아 fail-closed 로 끝날 값이다 — 저장할 때 알린다.
        if (!PlaceholderFiller.safe(text)) {
            throw invalid("Request Attribute 값에 역슬래시나 제어문자는 쓸 수 없습니다: " + name);
        }
        return text;
    }

    /** 그 Profile 을 가리키는 살아 있는 version(main·Branch)의 Eval Case 수 — 0 이 아니면 {@link #delete} 가 거절한다. */
    @Transactional(readOnly = true)
    public long referencingCases(Long universeId, String profile) {
        long count = 0;
        for (LayerVersion version : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            if (version.getStatus() != LayerVersionStatus.ACTIVE && version.getStatus() != LayerVersionStatus.PR_OPEN) {
                continue;
            }
            count += evalCaseRepository.countByVersionIdAndEvalProfile(version.getVersionId(), profile);
        }
        return count;
    }

    private static String requireName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (!NAME.matcher(name).matches()) {
            throw invalid("Eval Profile 이름은 영문·숫자와 _ 로 30자 이내여야 합니다: " + raw);
        }
        return name;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, message);
    }
}
