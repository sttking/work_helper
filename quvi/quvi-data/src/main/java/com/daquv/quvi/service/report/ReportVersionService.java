package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 보고서의 Report Version — 저장할 때마다 그 보고서의 정의를 한 장씩 남기는 선형 이력. 보고서마다 따로다.
 *
 * <p>Report Version 하나는 <b>정의</b>(본문·dataset·flat 칸)다. data 는 남기지 않는다 — 숫자는 갱신이 언제나 지금
 * 권한으로 다시 채우는 것이고, 불러온 화면은 옛 정의에 마지막 저장 data 를 붙여 보인다(수정 되돌리기와 같은 규칙).
 * 제목도 정의가 아니다 — 제목 편집은 바로 저장되는 별도 동작이라 Report Version 을 만들지 않고, 그때의 제목이
 * 목록 표시용으로만 붙는다.
 *
 * <p>되살리기는 여기 없다. 화면이 읽어 가서 화면 상태로 불러오고, 저장해야 남는다 — 그 저장이 다시 새 Report
 * Version 이 된다. 서버가 제자리에서 되살리면 저장 전 화면이 읽던 draft·칩 자리와 어긋난다.
 *
 * <p><b>칸 본문은 내용주소로 한 번만 산다</b> — 목록의 각 항목은 칸마다 본문의 sha256 만 들고, 본문은 보고서 안에서
 * 해시 하나에 한 벌이다. 저장 대부분은 칸 하나(칩 SQL 이면 datasetsJson, 수정이면 본문)만 바꾸므로 나머지 칸이
 * 매번 다시 쌓이지 않는다. 본문({@code templateSource})은 한 겹 더 들어가 <b>파일마다</b> 한 벌이다 — 본문은 파일 묶음
 * JSON 이고 수정 한 번은 보통 파일 한둘만 바꾼다. 쪼갠 것을 다시 합친 글이 원문과 글자까지 같을 때만 쪼개고,
 * 아니면(옛 단일 HTML, 다른 직렬화로 저장된 묶음) 통째로 둔다 — 불러온 본문은 저장된 그 글이어야 한다.
 * 내용주소의 범위를 보고서 하나로 묶은 것은 지우기 때문이다 — 보고서를 가로지르면 본문을
 * 지울 때마다 다른 보고서의 참조를 세야 한다. 목록 밖으로 밀려난 항목의 본문은
 * 남은 항목이 안 가리킬 때만 지운다.
 *
 * <p>text_store 에 둔다 — 걷어낼 때 enum 한 줄과 이 클래스, 엔드포인트만 지우면 된다. 목록을 읽고
 * 고쳐 쓰므로 같은 보고서가 동시에 두 번 저장되면 늦게 쓴 쪽이 목록에서 앞의 것을 덮는다(그 본문은 보고서를
 * 지울 때까지 남는다).
 *
 * <p>권한을 검사하지 않는다 — 호출자가 쓰기 게이트를 지난 보고서를 넘긴다.
 */
@Slf4j
@Service
public class ReportVersionService {

    static final String LOG_FIELD = "log";
    static final String BODY_FIELD = "body";
    /**
     * Report Version 으로 남기는 칸 — 화면이 불러가 저장 요청에 그대로 다시 싣는 것들이다. {@code formatFieldsJson}
     * 이 없는 것은 화면이 그 칸을 저장 요청에 싣지 않아서다 — 남겨도 불러올 자리가 없다.
     */
    static final List<String> FIELDS = List.of(
            "templateSource", "datasetsJson", "userQuestion", "sqlQuery", "columnMetadata");
    /**
     * 보고서 하나가 들고 있는 Report Version 수의 기본값. 같은 일을 하는 BI 제품들이 저장마다 남기는 판 수의
     * 기본값(Grafana 대시보드 20, Tableau 리비전 25)의 아래쪽이고, 둘 다 서버 설정으로 바꾸게 둔 것을 따라
     * {@code quvi.report.versions-to-keep} 로 바꾼다.
     */
    static final int DEFAULT_KEEP = 20;

    private static final TypeReference<List<Entry>> LOG_TYPE = new TypeReference<>() {};
    private static final TypeReference<LinkedHashMap<String, String>> FILES_TYPE = new TypeReference<>() {};
    /** 본문을 쪼개고 합치는 직렬화 — 본문을 쓰는 쪽(CanvasVirtualFs)과 같은 것이어야 합친 글이 원문과 같다. */
    private static final ObjectMapper FILES_MAPPER = JsonMappers.DEFAULT;

    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;
    private final int keep;

    public ReportVersionService(TextStoreService textStoreService, ObjectMapper objectMapper,
                                @Value("${quvi.report.versions-to-keep:${quvi.custom-report.versions-to-keep:" + DEFAULT_KEEP + "}}") int keep) {
        this.textStoreService = textStoreService;
        this.objectMapper = objectMapper;
        this.keep = keep > 0 ? keep : DEFAULT_KEEP;
    }

    public enum Trigger {
        /** 화면·MCP 의 저장. 처음 저장도 여기다. */
        SAVE,
        /**
         * Report Version 이 모르는 길로 생긴 모습 — 이 기능 전에 저장된 것, 가져오기·복사로 만든 첫 모습. 처음 덮어쓰기
         * 직전에 남긴다. 누가 만들었는지 모른다.
         */
        UNTRACKED
    }

    /**
     * @param byOwner 소유자가 저장했나 — 거짓이면 운영자의 대리 저장이다. {@link Trigger#UNTRACKED} 면 null(모른다)
     * @param title   그때의 제목. 불러와도 되살아나지 않는다
     */
    public record VersionHead(long id, LocalDateTime at, Trigger trigger, Boolean byOwner, String title) {}

    /** 화면이 불러가는 정의 — 저장 요청과 같은 이름의 칸이다. */
    public record Definition(String templateSource, String datasetsJson, String userQuestion,
                             String sqlQuery, String columnMetadata, Long bookmarkId) {}

    /**
     * 목록에 저장되는 한 항목 — {@code bodies} 는 칸 이름 → 본문 sha256(빈 칸은 키가 없다), {@code files} 는 쪼갠
     * 본문의 경로 → 파일 sha256(원문 순서). 본문을 쪼갰으면 {@code bodies} 에 {@code templateSource} 가 없다.
     */
    record Entry(long id, LocalDateTime at, Trigger trigger, Boolean byOwner, String title, Long bookmarkId,
                 Map<String, String> bodies, Map<String, String> files) {

        VersionHead head() {
            return new VersionHead(id, at, trigger, byOwner, title);
        }

        boolean sameDefinition(Entry other) {
            return Objects.equals(bodies, other.bodies) && Objects.equals(files, other.files)
                    && Objects.equals(bookmarkId, other.bookmarkId);
        }

        Set<String> hashes() {
            Set<String> out = new HashSet<>(bodies.values());
            if (files != null) {
                out.addAll(files.values());
            }
            return out;
        }
    }

    /** 최근 것이 앞이다. */
    @Transactional(readOnly = true)
    public List<VersionHead> log(Long reportId) {
        return readLog(reportId).stream()
                .sorted(Comparator.comparingLong(Entry::id).reversed())
                .map(Entry::head)
                .toList();
    }

    @Transactional(readOnly = true)
    public Definition read(Long reportId, long versionId) {
        Entry entry = readLog(reportId).stream()
                .filter(e -> e.id() == versionId)
                .findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "그 Report Version 이 없습니다: " + versionId));
        Map<String, String> bodies = textStoreService.readBatch(TextStoreEntityType.CUSTOM_REPORT_VERSION,
                entry.hashes().stream().map(hash -> bodyKey(reportId, hash)).toList(), BODY_FIELD);
        Map<String, String> f = new LinkedHashMap<>();
        entry.bodies().forEach((field, hash) -> f.put(field, body(bodies, reportId, versionId, hash)));
        if (entry.files() != null) {
            LinkedHashMap<String, String> files = new LinkedHashMap<>();
            entry.files().forEach((path, hash) -> files.put(path, body(bodies, reportId, versionId, hash)));
            f.put("templateSource", toJson(FILES_MAPPER, files));
        }
        return new Definition(f.get("templateSource"), f.get("datasetsJson"), f.get("userQuestion"),
                f.get("sqlQuery"), f.get("columnMetadata"), entry.bookmarkId());
    }

    /**
     * 덮어쓰기 <b>직전</b> — 이 보고서에 Report Version 이 하나도 없으면 지금 모습을 먼저 남긴다. 그래야 기능
     * 전에 저장된 보고서도 첫 저장 뒤에 그 전으로 돌아갈 수 있다. 있으면 아무것도 하지 않는다: 마지막 것이 곧
     * 마지막 저장이고, 그 사이에 칩 삭제가 바꾼 중간 모습은 남길 것이 아니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void beforeOverwrite(Report report) {
        String id = String.valueOf(report.getReportId());
        if (textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_VERSION, id, LOG_FIELD)) {
            return;
        }
        append(report, Trigger.UNTRACKED, null, storedFields(report));
    }

    /**
     * 쓰기 <b>뒤</b> — 방금 쓴 칸을 새 Report Version 으로 남긴다. 마지막 것과 정의가 같으면 남기지 않는다(제목만
     * 바꾼 저장, 아무것도 안 바꾼 저장).
     *
     * @param written 방금 text_store 에 쓴 {@link #FIELDS} 의 값 그대로 — 다시 읽지 않으려고 받는다. 쓴 값과
     *                다르면 Report Version 이 저장본과 어긋난다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VersionHead> afterWrite(Report report, Trigger trigger, boolean byOwner,
                                            Map<String, String> written) {
        return append(report, trigger, byOwner, written);
    }

    /** 보고서를 지울 때. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void purge(Long reportId) {
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId));
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.CUSTOM_REPORT_VERSION, reportId + ":");
    }

    private Optional<VersionHead> append(Report report, Trigger trigger, Boolean byOwner,
                                         Map<String, String> fields) {
        Long reportId = report.getReportId();
        Map<String, String> bodies = new LinkedHashMap<>();
        Map<String, String> files = null;
        Map<String, String> texts = new LinkedHashMap<>();
        for (String field : FIELDS) {
            String text = fields.get(field);
            // text_store 는 빈 문자열을 행 없이 둔다 — 다시 읽으면 null 이라 같은 것으로 센다.
            if (text == null || text.isEmpty()) {
                continue;
            }
            Optional<LinkedHashMap<String, String>> split = "templateSource".equals(field)
                    ? splitFiles(text) : Optional.empty();
            if (split.isPresent()) {
                files = new LinkedHashMap<>();
                for (Map.Entry<String, String> file : split.get().entrySet()) {
                    String hash = Hashes.sha256Hex(file.getValue());
                    files.put(file.getKey(), hash);
                    texts.put(hash, file.getValue());
                }
                continue;
            }
            String hash = Hashes.sha256Hex(text);
            bodies.put(field, hash);
            texts.put(hash, text);
        }

        List<Entry> entries;
        try {
            entries = new ArrayList<>(parseLog(reportId));
        } catch (JsonProcessingException e) {
            // 저장 트랜잭션 안이다 — Report Version 을 못 남긴다고 보고서 저장까지 롤백하지 않는다. 목록은 새로 시작하지
            // 않고 그대로 둔다: 롤링 배포 중 새 판이 쓴 Trigger 를 옛 판이 모르는 것일 수 있고, 덮으면 그 이력이 사라진다.
            log.warn("Report Version 목록을 읽지 못해 이번 저장은 Report Version 을 남기지 않는다 (reportId={})",
                    reportId, e);
            return Optional.empty();
        }
        entries.sort(Comparator.comparingLong(Entry::id));
        Optional<Entry> last = entries.isEmpty() ? Optional.empty() : Optional.of(entries.get(entries.size() - 1));
        Entry entry = new Entry(last.map(e -> e.id() + 1).orElse(1L), LocalDateTime.now().withNano(0), trigger,
                byOwner, report.getTitle(), report.getBookmarkId(), bodies, files);
        if (last.isPresent() && last.get().sameDefinition(entry)) {
            return Optional.empty();
        }
        Set<String> stored = referenced(entries);
        entries.add(entry);
        List<Entry> dropped = entries.size() > keep
                ? new ArrayList<>(entries.subList(0, entries.size() - keep)) : List.of();
        entries.removeAll(dropped);

        Map<String, String> newBodies = new LinkedHashMap<>();
        texts.forEach((hash, text) -> {
            if (!stored.contains(hash)) {
                newBodies.put(bodyKey(reportId, hash), text);
            }
        });
        if (!newBodies.isEmpty()) {
            textStoreService.writeBatch(TextStoreEntityType.CUSTOM_REPORT_VERSION, BODY_FIELD, newBodies);
        }
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId), LOG_FIELD,
                toJson(entries));
        if (!dropped.isEmpty()) {
            Set<String> orphaned = referenced(dropped);
            orphaned.removeAll(referenced(entries));
            if (!orphaned.isEmpty()) {
                textStoreService.deleteByEntityIds(TextStoreEntityType.CUSTOM_REPORT_VERSION,
                        orphaned.stream().map(hash -> bodyKey(reportId, hash)).toList());
            }
        }
        return Optional.of(entry.head());
    }

    /** 저장된 지금의 칸 — 쓰기 전에 그때 모습을 남길 때만 읽는다. */
    private Map<String, String> storedFields(Report report) {
        String id = String.valueOf(report.getReportId());
        return textStoreService.readBatchMultiField(TextStoreEntityType.CUSTOM_REPORT, List.of(id), FIELDS)
                .getOrDefault(id, Collections.emptyMap());
    }

    private static Set<String> referenced(List<Entry> entries) {
        Set<String> hashes = new HashSet<>();
        entries.forEach(e -> hashes.addAll(e.hashes()));
        return hashes;
    }

    /**
     * 본문을 파일로 쪼갠다 — 다시 합친 글이 원문과 같을 때만. 빈 파일이 있으면 쪼개지 않는다: text_store 는 빈
     * 글을 행 없이 두어, 다시 읽으면 "본문이 없다" 와 구별되지 않는다.
     */
    static Optional<LinkedHashMap<String, String>> splitFiles(String templateSource) {
        if (!templateSource.startsWith("{")) {
            return Optional.empty();
        }
        LinkedHashMap<String, String> files;
        try {
            files = FILES_MAPPER.readValue(templateSource, FILES_TYPE);
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
        if (files.isEmpty() || files.values().stream().anyMatch(v -> v == null || v.isEmpty())) {
            return Optional.empty();
        }
        try {
            return templateSource.equals(FILES_MAPPER.writeValueAsString(files)) ? Optional.of(files) : Optional.empty();
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    private static String body(Map<String, String> bodies, Long reportId, long versionId, String hash) {
        String body = bodies.get(bodyKey(reportId, hash));
        if (body == null) {
            throw new IllegalStateException("Report Version 의 본문이 없습니다: " + reportId + "/" + versionId);
        }
        return body;
    }

    /** 본문 칸의 entity_id. field_name 은 30자라 해시를 못 싣는다 — 목록 칸과 같은 타입 안에서 접두로 가른다. */
    static String bodyKey(Long reportId, String hash) {
        return reportId + ":" + hash;
    }

    private List<Entry> readLog(Long reportId) {
        try {
            return parseLog(reportId);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Report Version 목록을 읽지 못했습니다: " + reportId, e);
        }
    }

    private List<Entry> parseLog(Long reportId) throws JsonProcessingException {
        String json = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_VERSION,
                String.valueOf(reportId), LOG_FIELD);
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return objectMapper.readValue(json, LOG_TYPE);
    }

    private String toJson(Object value) {
        return toJson(objectMapper, value);
    }

    private static String toJson(ObjectMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Report Version 을 쓰지 못했습니다", e);
        }
    }
}
