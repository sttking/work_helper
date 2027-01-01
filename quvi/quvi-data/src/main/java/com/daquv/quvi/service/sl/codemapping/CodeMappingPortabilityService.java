package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.DescriptionTextLimits;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Code Mapping 의 JSON 표면 — 좌표는 version 하나다. 가져오기는 branch 에만 쓴다.
 *
 * <p>SL export/import 도 이 두 메서드로 {@code codeMappings} 를 싣고 읽는다 — 화면의 JSON 과 SL payload 의
 * 그 key 가 한 모양이어야 한쪽에서 내보낸 것을 다른 쪽이 읽는다.
 *
 * <p>계약: 삭제는 {@code deleteMissing} 을 켰을 때만 일어난다. 껐을 때는 추가·수정만 한다 —
 * "JSON 에 없다"를 삭제로 읽으면 부분 파일 한 벌이 그 branch 의 사전을 지운다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingPortabilityService {

    public static final String PAYLOAD_KEY = "codeMappings";

    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final CodeMappingCrudService codeMappingCrudService;
    private final CodeAutoValueStore codeAutoValueStore;
    private final LayerVersionRepository layerVersionRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 수기값만 싣는다 — auto 수집값은 대상 환경에서 {@code collectionQuery} 로 다시 만들어지는
     * 파생값이라 옮길 이유가 없고, 큰 사전에서는 수만 행이라 payload 만 부풀린다.
     *
     * <p>{@code autoValueCount} 는 import 가 읽지 않는 안내값이다 — 없으면 옮긴 직후 코드가 비어 있는
     * 게 사고인지 정상인지 가릴 근거가 JSON 안에 남지 않는다.
     *
     * <p>산출물은 {@code codeMappings} 한 키뿐이다. 출처 Universe·version 을 적지 않는다 — import 는 요청자의
     * 좌표로만 판단하므로, 적어두면 JSON 안의 숫자만 권위 있어 보이는 상태가 된다. 담당자
     * ({@code collectionOperatorUserId})도 싣지 않는다: 내보낸 배포의 계정이 들여오는 배포에서 같은
     * 사람이라는 보장이 없다.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> export(Long versionId) {
        requireVersionId(versionId);

        List<Map<String, Object>> mappings = new ArrayList<>();
        for (CodeMapping mapping : codeMappingRepository.findByVersionIdOrderByColumnHint(versionId)) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("columnHint", mapping.getColumnHint());
            cm.put("description", mapping.getDescription());
            cm.put("collectionQuery", mapping.getCollectionQuery());
            cm.put("combinedColumns", mapping.getCombinedColumns());
            cm.put("schedule", mapping.getSchedule());

            List<Map<String, Object>> values = new ArrayList<>();
            for (CodeValue cv : codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId())) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("name", cv.getName());
                v.put("codeValue", cv.getCodeValue());
                values.add(v);
            }
            cm.put("manualValues", values);
            cm.put("autoValueCount", codeAutoValueStore.autoValueCount(mapping));
            mappings.add(cm);
        }

        return Map.of(PAYLOAD_KEY, mappings);
    }

    /**
     * @param versionId      쓸 수 있는 branch — 살아 있는 branch(ACTIVE) 가 아니면 거부된다.
     * @param importerUserId 새로 만든 매핑과 collection query 가 바뀐 매핑의 수집 담당자가 된다. null 허용 — 그러면
     *                       collection query 를 새로 쓰는 항목은 warning 을 남기고 건너뛴다.
     * @param deleteMissing  true 면 payload 에 없는 mapping 을 코드값까지 지운다.
     * @return {@code added}/{@code updated}/{@code deleted}/{@code requested}/{@code warnings}, 그리고
     *         {@code keptAbsent} — payload 에 없지만 {@code deleteMissing} 이 꺼져 남은 mapping 의 Column Hint
     */
    @Transactional
    public Map<String, Object> importJson(Long versionId, Map<String, Object> payload,
                                          boolean deleteMissing, String importerUserId) {
        requireVersionId(versionId);
        versionWriteGuard.rejectIfNotWritable(versionId);
        Long universeId = layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));

        String importer = Strings.stripToNull(importerUserId);
        List<Map<String, Object>> rows = readMappings(payload);
        List<String> warnings = new ArrayList<>();
        Set<String> payloadHints = new LinkedHashSet<>();
        // "JSON 에 있다"는 이 import 가 찾거나 만든 행의 id 로 판단한다 — hint 문자열을 다시 비교하면 조회(DB
        // collation: 대소문자 무시·뒤 공백 무시일 수 있다)와 Java equals 가 갈라져, 방금 덮어쓴 mapping 을 지운다.
        Set<Long> payloadMappingIds = new HashSet<>();
        int added = 0;
        int updated = 0;
        int deleted = 0;

        for (int i = 0; i < rows.size(); i++) {
            Object column = rows.get(i);
            Map<String, Object> row = column instanceof Map ? castRow(column) : null;
            String columnHint = row == null ? null : Strings.stripToNull(asString(row.get("columnHint")));
            if (columnHint == null) {
                warnings.add((i + 1) + "번째 항목: columnHint 가 비어 있어 건너뜁니다 "
                        + "(키 이름이 다른 JSON 인지 확인하세요).");
                continue;
            }
            if (!payloadHints.add(columnHint)) {
                // 건너뛴다(CM-J4) — 차례로 덮으면 머리는 뒤 항목, 수기 값은 그 키를 실은 앞 항목에서 와 두 항목이 섞인다(CM-J6).
                warnings.add((i + 1) + "번째 항목: columnHint '" + columnHint
                        + "' 가 JSON 안에서 중복되어 건너뜁니다 — 첫 항목만 반영했습니다.");
                continue;
            }

            String incomingDescription = asString(row.get("description"));
            String incomingQuery = asString(row.get("collectionQuery"));
            if (DescriptionTextLimits.exceeds(incomingDescription) || DescriptionTextLimits.exceeds(incomingQuery)) {
                warnings.add((i + 1) + "번째 항목: columnHint '" + columnHint + "' 의 설명 또는 수집 쿼리가 UTF-8 "
                        + DescriptionTextLimits.MAX_BYTES + "바이트를 넘어 건너뜁니다.");
                // 건너뛴 것은 "JSON 에 없다"가 아니다 — 지우면 그 Column Hint 의 기존 mapping 이 수기 값까지 사라진다.
                codeMappingRepository.findByVersionIdAndColumnHint(versionId, columnHint)
                        .ifPresent(existing -> payloadMappingIds.add(existing.getId()));
                continue;
            }

            Optional<CodeMapping> existingOpt =
                    codeMappingRepository.findByVersionIdAndColumnHint(versionId, columnHint);
            boolean sameQuery = existingOpt.isPresent()
                    && Objects.equals(CodeAutoValueStore.normalizedQuery(existingOpt.get().getCollectionQuery()),
                            CodeAutoValueStore.normalizedQuery(incomingQuery));
            if (!sameQuery && CodeAutoValueStore.normalizedQuery(incomingQuery) != null && importer == null) {
                // 수집 쿼리는 Operator 없이 존재하지 않는다 — 들여오는 사람이 없는 호출은 그 문장을 세울 사람이 없다.
                warnings.add((i + 1) + "번째 항목: columnHint '" + columnHint + "' 의 수집 쿼리를 맡을 Operator 가 없어"
                        + " 건너뜁니다 (들여오는 사람이 확인되지 않는 호출입니다).");
                // 길이로 건너뛴 항목과 같다 — 지우면 그 Column Hint 의 기존 mapping 이 수기 값까지 사라진다.
                existingOpt.ifPresent(existing -> payloadMappingIds.add(existing.getId()));
                continue;
            }
            if (existingOpt.isPresent()) {
                CodeMapping existing = existingOpt.get();
                // update() 가 아니라 replaceDefinition() 으로 덮는다 — update() 의 null-skip 은 "부분 수정" 을 받는
                // CRUD 계약이라, 여기에 쓰면 JSON 에서 지운 설명·수집쿼리가 대상에 영영 남는다.
                existing.replaceDefinition(incomingDescription, incomingQuery,
                        combinedColumnsOf(row, columnHint, warnings), scheduleOrDefault(row.get("schedule")));
                // 담당자는 payload 에서 오지 않는다 — 들여오는 사람이 그 문장을 이 배포에 세우는 사람이다.
                // 문장이 그대로면 담당자도 그대로다(비어 있어도): 담당자는 수집 값의 key 라 바꾸면 그 mapping 의 auto 값이 사라진다.
                if (!sameQuery && importer != null) {
                    existing.assignOperator(importer);
                }
                codeMappingRepository.save(existing);
                payloadMappingIds.add(existing.getId());
                replaceManualValues(existing.getId(), columnHint, row, warnings);
                updated++;
            } else {
                CodeMapping created = codeMappingRepository.saveAndFlush(CodeMapping.builder()
                        .columnHint(columnHint)
                        .description(incomingDescription)
                        .collectionQuery(incomingQuery)
                        .combinedColumns(combinedColumnsOf(row, columnHint, warnings))
                        .schedule(scheduleOrDefault(row.get("schedule")))
                        .collectionOperatorUserId(importer)
                        .universeId(universeId)
                        .versionId(versionId)
                        .build());
                payloadMappingIds.add(created.getId());
                replaceManualValues(created.getId(), columnHint, row, warnings);
                added++;
            }
        }

        List<String> keptAbsent = new ArrayList<>();
        for (CodeMapping leftover : codeMappingRepository.findByVersionIdOrderByColumnHint(versionId)) {
            if (payloadMappingIds.contains(leftover.getId())) continue;
            if (!deleteMissing) {
                keptAbsent.add(leftover.getColumnHint());
                continue;
            }
            // 자식 정리·캐시 무효화를 아는 CRUD 경로에 위임한다 — 규칙이 두 벌이 되면 한쪽이
            // 고아 code_value 를 남긴다.
            codeMappingCrudService.deleteMapping(leftover.getId());
            deleted++;
        }

        log.info("Code mapping JSON import: versionId={}, 요청={}, 추가={}, 갱신={}, 삭제={}, deleteMissing={}",
                versionId, rows.size(), added, updated, deleted, deleteMissing);

        // 삭제는 CRUD 경로가 자기 몫을 이미 발행했지만, 추가·수정은 여기서만 발행된다 —
        // 이벤트가 겹쳐도 AFTER_COMMIT 무효화라 중복은 무해하다.
        if (added > 0 || updated > 0) {
            eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requested", rows.size());
        summary.put("added", added);
        summary.put("updated", updated);
        summary.put("deleted", deleted);
        summary.put("keptAbsent", keptAbsent);
        summary.put("warnings", warnings);
        return summary;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readMappings(Map<String, Object> payload) {
        if (payload == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "JSON 본문이 비어 있습니다.");
        }
        Object raw = payload.get(PAYLOAD_KEY);
        if (raw == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "JSON 에 codeMappings 배열이 없습니다. 실제 키: " + payload.keySet());
        }
        if (!(raw instanceof List<?> list)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "codeMappings 는 배열이어야 합니다.");
        }
        return (List<Map<String, Object>>) list;
    }

    // 읽을 수 없는 조합 컬럼은 그 칸만 비우고 들여온다 — 한 항목 때문에 import 전체를 거부하지 않는다.
    private static String combinedColumnsOf(Map<String, Object> row, String columnHint, List<String> warnings) {
        try {
            return CombinedColumns.normalize(asString(row.get("combinedColumns")));
        } catch (BusinessException e) {
            warnings.add("'" + columnHint + "': " + e.getMessage() + " 조합 컬럼을 비우고 들여옵니다.");
            return null;
        }
    }

    /**
     * 수기값 교체 — {@code manualValues} 키가 <b>있을 때만</b> 그 mapping 의 수기 행을 갈아끼운다.
     *
     * <p>수집 값은 건드리지 않는다 — version 들이 함께 쓰는 것이고, 같은 이름이면 수기 값이 읽을 때 가린다.
     *
     * <p>정규화는 {@link CodeValueValidator#normalize} 를 그대로 쓴다 — 여기서만 빠지면 복붙으로 딸려온
     * zero-width/NBSP 가 남아 저장은 성공하고 조회만 0행이 된다.
     *
     * <p>한 행이라도 걸리면 전량 거부하는 수기 등록과 달리 행 단위로 건너뛴다: 이 경로는 수기 값 목록을 JSON 에
     * 통째로 맞추므로 고쳐서 다시 올려도 앞서 들어간 행이 쌓이지 않는다. 거르는 것 자체는 방어다 —
     * name/codeValue 는 NOT NULL 이라 빈 행을 persist 하면 import 트랜잭션 전체가 롤백된다.
     */
    private void replaceManualValues(Long codeMappingId, String columnHint,
                                     Map<String, Object> row, List<String> warnings) {
        List<?> rawValues = row.get("manualValues") instanceof List<?> list ? list : null;
        if (rawValues == null) return;

        List<CodeValue> incoming = new ArrayList<>(rawValues.size());
        // 구분자 문자를 고르지 않으려고 쌍 자체를 키로 쓴다 — List 의 equals 가 그 일을 한다.
        Set<List<String>> seenPairs = new LinkedHashSet<>();
        Map<String, String> firstCodeValueByName = new LinkedHashMap<>();
        int skipped = 0;

        for (Object column : rawValues) {
            Map<String, Object> mv = column instanceof Map ? castRow(column) : null;
            String name = CodeValueValidator.normalize(mv == null ? null : asString(mv.get("name")));
            String codeValue = CodeValueValidator.normalize(mv == null ? null : asString(mv.get("codeValue")));

            if (name.isEmpty() || codeValue.isEmpty()
                    || CodeValueValidator.exceedsColumnWidth(name)
                    || CodeValueValidator.exceedsColumnWidth(codeValue)) {
                skipped++;
                continue;
            }
            if (!seenPairs.add(List.of(name, codeValue))) {
                skipped++;
                continue;
            }
            String first = firstCodeValueByName.putIfAbsent(name, codeValue);
            if (first != null) {
                // 수기 등록은 이것을 거부하지만 JSON 은 이미 그렇게 운영 중인 사전의 사본일 수 있다 —
                // 옮기다 말없이 잃는 것보다 실어 보내고 알리는 쪽이 낫다.
                warnings.add("'" + columnHint + "': 코드명 \"" + name + "\" 이 여러 코드값("
                        + first + ", " + codeValue + ")을 갖습니다 — 조회가 IN 으로 벌어집니다.");
            }
            incoming.add(CodeValue.builder()
                    .codeMappingId(codeMappingId)
                    .name(name)
                    .codeValue(codeValue)
                    .source(CodeAutoValueStore.MANUAL)
                    .build());
        }

        ManualValueSync.sync(codeValueRepository, codeMappingId, incoming);

        if (skipped > 0) {
            warnings.add("'" + columnHint + "': 비었거나 " + CodeValueValidator.widthLabel()
                    + "를 넘거나 중복인 코드값 " + skipped + "건을 건너뛰었습니다.");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castRow(Object column) {
        return (Map<String, Object>) column;
    }

    private static void requireVersionId(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "versionId는 필수입니다. 호출자가 명시 전달해야 합니다.");
        }
    }

    private static String asString(Object raw) {
        return raw instanceof String s ? s : null;
    }

    /** CRUD 생성 경로와 같은 판정·기본값 — 빠뜨린 JSON 이 {@code schedule=null} 인 행을, 틀린 cron 이 돌지 않는 행을 만들지 않게. */
    private static String scheduleOrDefault(Object raw) {
        String schedule = Strings.stripToNull(asString(raw));
        CollectionSchedule.requireValid(schedule);
        return CollectionSchedule.normalize(schedule);
    }
}
