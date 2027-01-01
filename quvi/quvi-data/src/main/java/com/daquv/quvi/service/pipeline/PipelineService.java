package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Aggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ArchiveKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ConstantTable;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Explode;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.OrderItem;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RulePage;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamFile;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamHttp;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.pipeline.PipelineNotification;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.entity.PipelineQuarantine;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.PipelineRunStream;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.pipeline.PipelineDefinitionStore.ShapeChanges;
import com.daquv.quvi.service.pipeline.PipelineRunner.RunSpec;
import com.daquv.quvi.service.report.ReportRefreshSchedule;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sql.Exemption;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.PageBounds;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Pipelines 화면과 operator tool 의 setting area 가 함께 지나는 core 길(DP-C1). 역할(System Admin)은 부르는 쪽이 가린다.
 * System Admin 의 저장이 곧 승인이다 — 저장한 정의가 바로 돈다(DP-I1).
 */
@Service
@RequiredArgsConstructor
public class PipelineService {

    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9_]*$");
    private static final String SOURCE_KIND_NEEDED = "원천 종류(HTTP·DB·FILE·TABLE)를 정하세요.";
    private static final int RECENT_RUNS = 20;
    // 격리된 행 탭(pipeline-pane.js QUARANTINE_READ)이 이 수에 닿으면 처음 그만큼만 보인다고 한다 — 바꾸면 함께 바꾼다.
    private static final int QUARANTINE_PAGE = 500;
    private static final int MAX_PAGE_SIZE = 200;
    static final String CHANGED_SINCE_SHOWN = "카드를 띄운 뒤 이 Pipeline 의 정의가 바뀌어 저장하지 않았습니다 — 카드를 다시 띄워 "
            + "지금 정의를 보고 누르세요.";
    private static final Pattern VALUE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> WRITTEN_VALUE_VARIABLES = Set.of("date", "start", "end");

    private static final Set<String> RESERVED = Set.of(PipelineLoader.RUN_ID_COLUMN, PipelineLoader.VALID_FROM,
            PipelineLoader.VALID_TO);

    private final PipelineRepository pipelines;
    private final PipelineRunRepository runs;
    private final PipelineRunStreamRepository runStreams;
    private final PipelineQuarantineRepository quarantines;
    private final PipelineObjectRepository objects;
    private final DbSourceRepository dbSources;
    private final DbSourceService dbSourceService;
    private final PipelineDefinitionStore store;
    private final PipelineCursorStore cursors;
    private final PipelineRunner runner;
    private final PipelineTargetConnection targets;
    private final TargetTableReader tableReader;
    private final PhysicalSqlGateway gateway;
    private final CheckpointVersionService versions;
    private final PipelinePreview previewer;
    private final UserRoleService roles;
    private final SettingService settings;
    private final NotificationGate notifications;
    private final ObjectMapper json;

    private NamedLock namedLock;
    private AuditLogService audit;

    @Autowired
    void setNamedLock(NamedLock namedLock) {
        this.namedLock = namedLock;
    }

    @Autowired
    void setAudit(AuditLogService audit) {
        this.audit = audit;
    }

    private PipelineFileStore files;

    @Autowired
    void setFiles(PipelineFileStore files) {
        this.files = files;
    }

    // 올릴 수 있는 파일 하나의 크기 — 올린 바이트와 풀어 읽은 글 모두에 건다.
    @Value("${quvi.pipeline.file-max-bytes:104857600}")
    private long fileMaxBytes = 104_857_600L;
    // 정의에 적을 수 있는 값 표의 줄 수 — 정의는 카드에 통째로 보이고 사람이 읽고 승인한다.
    static final int CONSTANT_MAX_ROWS = 5000;

    // ===== 읽기 =====

    @Transactional(readOnly = true)
    public List<PipelineView> list() {
        List<Pipeline> all = pipelines.findAllByOrderByNameAsc();
        if (all.isEmpty()) return List.of();
        Map<Long, PipelineRun> latest = runs.findLatestOf(all.stream().map(Pipeline::getPipelineId).toList(),
                        PipelineRunState.SKIPPED).stream()
                .collect(Collectors.toMap(PipelineRun::getPipelineId, Function.identity(), (a, b) -> a));
        Map<Long, String> labels = dbSourceService.labelsByConnectionId();
        Map<Long, String> names = all.stream().collect(Collectors.toMap(Pipeline::getPipelineId, Pipeline::getName));
        List<PipelineView> out = new ArrayList<>();
        for (Pipeline p : all) {
            out.add(view(p, latest.get(p.getPipelineId()), labels, names, store.read(p.getPipelineId()), null, null,
                    null));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public PipelineView get(Long id) {
        Pipeline p = find(id);
        List<PipelineRun> recent = runs.findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(id,
                PageRequest.of(0, RECENT_RUNS));
        Map<Long, List<PipelineRunStream>> byRun = streamsOf(recent);
        Map<Long, String> labels = dbSourceService.labelsByConnectionId();
        List<PipelineObject> made = objects.findByPipelineId(id);
        PipelineDefinition def = store.read(id);
        List<PipelineView.StreamView> streams = new ArrayList<>();
        for (Stream s : def.streamsOrEmpty()) {
            streams.add(streamView(p, s, made));
        }
        List<PipelineView.RunView> runViews = recent.stream()
                .map(r -> runView(r, byRun.getOrDefault(r.getPipelineRunId(), List.of()))).toList();
        PipelineRun last = recent.stream().filter(r -> r.getState() != PipelineRunState.SKIPPED).findFirst()
                .orElse(null);
        Map<Long, String> names = new LinkedHashMap<>();
        if (p.getUpstreamPipelineId() != null) {
            pipelines.findById(p.getUpstreamPipelineId()).ifPresent(u -> names.put(u.getPipelineId(), u.getName()));
        }
        return view(p, last, labels, names, def, runViews, made.stream().map(o -> objectView(o, labels)).toList(),
                streams);
    }

    /** 실행 목록 — 최근 것부터, 상태와 기간(시작 시각, KST 날짜 [from, to])으로 거른다. 비운 것은 거르지 않는다. */
    @Transactional(readOnly = true)
    public PipelineView.RunPage runs(Long id, PipelineRunState state, LocalDate from, LocalDate to, int page, int size) {
        find(id);
        int pageSize = Math.max(1, Math.min(MAX_PAGE_SIZE, size));
        Specification<PipelineRun> spec = (root, q, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(root.get("pipelineId"), id));
            if (state != null) where.add(cb.equal(root.get("state"), state));
            if (from != null) where.add(cb.greaterThanOrEqualTo(root.get("startedAt"), from.atStartOfDay()));
            if (to != null) where.add(cb.lessThan(root.get("startedAt"), to.plusDays(1).atStartOfDay()));
            return cb.and(where.toArray(new Predicate[0]));
        };
        Page<PipelineRun> rows = runs.findAll(spec, PageBounds.of(Math.max(0, page), pageSize,
                Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("pipelineRunId"))));
        Map<Long, List<PipelineRunStream>> byRun = streamsOf(rows.getContent());
        return new PipelineView.RunPage(rows.getContent().stream()
                .map(r -> runView(r, byRun.getOrDefault(r.getPipelineRunId(), List.of()))).toList(),
                rows.getTotalElements(), Math.max(0, page), pageSize);
    }

    @Transactional(readOnly = true)
    public PipelineView.RunView run(Long id, Long runId) {
        PipelineRun r = runOf(id, runId);
        return runView(r, runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(runId));
    }

    /**
     * 모든 Pipeline Object — 여는 것이 대상 DB Source 를 읽는 일이다: 목록의 것마다 있음/없음·행 수를 적는다(DP-I4). DB Source 하나를
     * 읽지 못하면 그 DB Source 의 표시는 그대로 둔다.
     */
    @Transactional
    public List<PipelineView.ObjectView> objects() {
        List<PipelineObject> all = objects.findAllByOrderByDbSourceIdAscSchemaNameAscObjectNameAsc();
        Map<Long, List<PipelineObject>> bySource = all.stream()
                .collect(Collectors.groupingBy(PipelineObject::getDbSourceId, LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<Long, List<PipelineObject>> e : bySource.entrySet()) check(e.getKey(), e.getValue());
        Map<Long, String> labels = dbSourceService.labelsByConnectionId();
        return all.stream().map(o -> objectView(o, labels)).toList();
    }

    private record Seen(boolean present, Long rows) {
    }

    private void check(Long dbSourceId, List<PipelineObject> listed) {
        DbSource source = dbSources.findById(dbSourceId).orElse(null);
        TargetDialect dialect = source == null ? null : TargetDialect.of(source.getDbType()).orElse(null);
        if (dialect == null) return;
        Map<Long, Seen> seen;
        try {
            seen = targets.inTarget(source, Exemption.because("테이블을 읽지 않는 문장 — 목록의 것이 있는지만 WHERE 1 = 0 과 "
                    + "메타데이터로 묻는다. 행을 하나도 읽지 않는다."), conn -> {
                PipelineLoader loader = new PipelineLoader(dialect, conn,
                        new PipelineObjectRegistry(objects, dbSourceId, null, "", null));
                Map<Long, Seen> out = new LinkedHashMap<>();
                for (PipelineObject o : listed) {
                    boolean present = o.getKind() == PipelineObjectKind.SCHEMA ? loader.schemaExists(o.getSchemaName())
                            : loader.exists(o.getSchemaName(), o.getObjectName());
                    out.put(o.getPipelineObjectId(), new Seen(present, null));
                }
                return out;
            });
            // 행 수는 표를 훑는 읽기라 위 입구가 아니라 Query Guard 판정을 받고 나간다.
            String viewer = AuthContext.getCurrentUserIdOrNull();
            for (PipelineObject o : listed) {
                Seen x = seen.get(o.getPipelineObjectId());
                if (o.getKind() == PipelineObjectKind.TABLE && x != null && x.present()) {
                    seen.put(o.getPipelineObjectId(), new Seen(true,
                            tableReader.rows(source, dialect, o.getSchemaName(), o.getObjectName(), viewer)));
                }
            }
        } catch (RuntimeException e) {
            // 읽기가 실패하면 표시를 바꾸지 않는다(DP-I4).
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (PipelineObject o : listed) {
            Seen x = seen.get(o.getPipelineObjectId());
            if (x == null) continue;
            o.setPresent(x.present());
            o.setRowCount(x.rows());
            o.setCheckedAt(now);
        }
        objects.saveAll(listed);
    }

    /** 실행 하나의 격리한 레코드 — 싣지 않거나 암호화해 싣는 칸의 값은 가린다(DP-I16). {@code streamTable} 이 null 이면 모든 Stream. */
    @Transactional(readOnly = true)
    public List<PipelineView.QuarantineView> quarantined(Long id, Long runId, String streamTable) {
        boolean dbRows = find(id).getSourceKind() == PipelineSourceKind.DB;
        runOf(id, runId);
        List<PipelineQuarantine> rows = streamTable == null
                ? quarantines.findByPipelineRunIdOrderByPipelineQuarantineIdAsc(runId, PageRequest.of(0, QUARANTINE_PAGE))
                : quarantines.findByPipelineRunIdAndStreamTableOrderByPipelineQuarantineIdAsc(runId, streamTable,
                PageRequest.of(0, QUARANTINE_PAGE));
        Map<String, Stream> streams = store.read(id).streamsOrEmpty().stream()
                .collect(Collectors.toMap(Stream::table, Function.identity(), (a, b) -> a));
        List<PipelineView.QuarantineView> out = new ArrayList<>();
        for (PipelineQuarantine q : rows) {
            Stream s = streams.get(q.getStreamTable());
            String raw = store.readQuarantined(runId, q.getPipelineQuarantineId());
            out.add(new PipelineView.QuarantineView(q.getPipelineQuarantineId(), runId, q.getStreamTable(), q.getPageNo(),
                    q.getRecordNo(), q.getColumnName(), q.getReason(), masked(raw, s, id, dbRows)));
        }
        return out;
    }

    // 싣지 않거나 암호화해 싣는 칸, 그리고 아직 아무도 다루기를 정하지 않은 새 field 의 값을 가린다.
    private String masked(String raw, Stream s, Long pipelineId, boolean dbRows) {
        if (raw == null || s == null) return raw;
        List<String> paths = new ArrayList<>(store.readShape(pipelineId, s.table()).addedOrEmpty());
        paths.addAll(PipelinePreview.sensitivePaths(s, dbRows));
        return PipelinePreview.maskPaths(json, raw, paths);
    }

    // ===== 쓰기 — 부르는 쪽이 System Admin 을 가렸다 =====

    /**
     * 저장이 거절할 정의를 아무것도 쓰지 않고 거절한다 — 확인 카드를 세우기 전에 부른다. Operator 를 비우면 지금 사람이다.
     *
     * @return 저장이 실제로 쓸 모습(이름을 소문자로 맞춘 것) — 카드가 이것을 보인다
     */
    @Transactional(readOnly = true)
    public PipelineSaveRequest validate(PipelineSaveRequest req) {
        return validate(req, null);
    }

    /** @param id 고치는 Pipeline — 새것이면 null. 주지 않으면 자기 테이블·앞 Pipeline 을 남의 것으로 읽어 거절한다 */
    @Transactional(readOnly = true)
    public PipelineSaveRequest validate(PipelineSaveRequest req, Long id) {
        PipelineSaveRequest r = withFileFacts(withOperator(normalized(req), AuthContext.getCurrentUserIdOrNull()), id);
        check(r, id);
        return r;
    }

    /** 저장한 정의가 바로 든다 — 다음 실행부터 그 정의로 돈다(DP-I1). 저장마다 Resources Version 이 한 건 남는다. */
    @Transactional
    public PipelineView save(String userId, Long id, PipelineSaveRequest req) {
        return save(userId, id, req, null);
    }

    /**
     * @param shownRevision 저장하는 사람이 본 정의의 {@link Pipeline#getDefinitionRevision()} — 그 뒤 정의가 바뀌었으면 거절한다.
     *                      null 이면 견주지 않는다(화면은 정의 전체를 보내므로 본 것이 곧 저장된다)
     */
    @Transactional
    public PipelineView save(String userId, Long id, PipelineSaveRequest req, Long shownRevision) {
        PipelineSaveRequest r = withFileFacts(withOperator(normalized(req), userId), id);
        // 다른 Pipeline 과의 겹침·사슬 검사는 저장 둘이 함께 통과하지 못하게 울타리 안에서 한다 — 자기 행의 잠금은 남의 저장을 막지 않는다.
        if (namedLock != null) namedLock.fence(SchedulerLock.LOCK_PIPELINE_SAVE);
        Pipeline p = id == null ? new Pipeline() : pipelines.findForUpdate(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (shownRevision != null && shownRevision != p.getDefinitionRevision()) {
            refuse(CHANGED_SINCE_SHOWN);
        }
        check(r, id);
        PipelineDefinition stored = id == null ? null : store.read(id);
        if (r.sourceKey() == null && p.hasSourceKey()
                && SourceKeyDestination.movesKey(p.getSourceKind(), stored, r.sourceKind(), r.definition())) {
            refuse(SourceKeyDestination.RETYPE_KEY);
        }
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> before = id == null ? null : PipelineDocuments.versionState(p, stored);
        String previousKey = p.getSourceKey();
        boolean wasEnabled = p.isEnabled();
        PipelineSaveRequest doc = PipelineDocuments.document(r);
        PipelineDocuments.apply(p, doc);
        if (r.sourceKey() != null) p.setSourceKey(r.sourceKey().isEmpty() ? null : r.sourceKey());
        // 보내지 않은 켬/끔은 지금 그대로다 — 새 Pipeline 은 꺼진 채 저장된다.
        if (r.enabled() != null || id == null) p.setEnabled(Boolean.TRUE.equals(r.enabled()));
        if (p.isEnabled() && !wasEnabled) p.setEnabledAt(now);
        p.setSavedBy(userId);
        p.setSavedAt(now);
        p.setRevision(p.getRevision() + 1);
        p.setDefinitionRevision(p.getDefinitionRevision() + 1);
        Pipeline saved = pipelines.save(p);
        store.write(saved.getPipelineId(), doc.definition());
        adopt(userId, saved, doc.definition());
        versions.record(PipelineDocuments.versionItem(saved), before,
                PipelineDocuments.versionState(saved, doc.definition()),
                Objects.equals(previousKey, saved.getSourceKey()) ? Set.of() : Set.of("sourceKey"), null);
        return get(saved.getPipelineId());
    }

    // 표시한 Stream 의 테이블은 저장이 이 Pipeline 의 Pipeline Object 로 올린다 — 저장이 곧 그 테이블에 싣는 승인이다.
    private void adopt(String userId, Pipeline p, PipelineDefinition def) {
        for (Stream s : def.streamsOrEmpty()) {
            if (!s.adopts()) continue;
            new PipelineObjectRegistry(objects, p.getTargetDbSourceId(), p.getPipelineId(), p.getName(), s.table(),
                    what -> {
                        if (audit != null) {
                            audit.recordAs(userId, "pipeline.adopt", what, true, null, "pipeline=" + p.getPipelineId());
                        }
                    }).adoptTable(p.getTargetSchema(), s.table());
        }
    }

    @Transactional
    public PipelineView setEnabled(Long id, boolean enabled) {
        Pipeline p = pipelines.findForUpdate(id).orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        PipelineDefinition def = store.read(id);
        Map<String, Object> before = PipelineDocuments.versionState(p, def);
        if (enabled && !p.isEnabled()) p.setEnabledAt(LocalDateTime.now());
        p.setEnabled(enabled);
        p.setRevision(p.getRevision() + 1);
        p.setDefinitionRevision(p.getDefinitionRevision() + 1);
        pipelines.save(p);
        versions.record(PipelineDocuments.versionItem(p), before, PipelineDocuments.versionState(p, def));
        return get(id);
    }

    /**
     * Pipeline 을 지운다 — 실행·원본·격리·cursor 도 지우고, 만든 것은 목록에 남긴다(DP-I4). 다른 Pipeline 의 앞 Pipeline 이면
     * 지우지 않는다(DP-I17).
     */
    @Transactional
    public void delete(Long id) {
        Pipeline p = pipelines.findForUpdate(id).orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (p.getRunningRunId() != null) {
            refuse("실행이 기다리거나 도는 중인 Pipeline 은 지울 수 없습니다 — 끝난 뒤 지우세요.");
        }
        List<String> dependents = new ArrayList<>();
        for (Map.Entry<Long, Set<Long>> e : edges(id).entrySet()) {
            if (e.getValue().contains(id)) pipelines.findById(e.getKey()).ifPresent(d -> dependents.add(d.getName()));
        }
        if (!dependents.isEmpty()) {
            refuse("이 Pipeline 뒤에 도는 Pipeline 이 있어 지우지 않습니다: " + String.join(", ", dependents));
        }
        PipelineDefinition def = store.read(id);
        for (PipelineRun r : runs.findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(id)) {
            runner.dropRaw(r.getPipelineRunId());
        }
        runStreams.deleteByPipelineId(id);
        runs.deleteByPipelineId(id);
        cursors.deleteAll(id);
        objects.detach(id);
        store.delete(id);
        versions.record(PipelineDocuments.versionItem(p), PipelineDocuments.versionState(p, def), null);
        pipelines.delete(p);
    }

    public Long runNow(String userId, Long id) {
        find(id);
        return runner.start(id, RunSpec.of(PipelineRunTrigger.RUN_NOW, userId))
                .orElseThrow(PipelineService::alreadyRunning);
    }

    /** 지난 실행의 원본으로 다시 싣는다 — {@code stream} 을 주면 그 Stream 하나만(DP-C5). */
    public Long replay(String userId, Long id, Long runId, String stream) {
        Pipeline p = find(id);
        PipelineRun from = runOf(id, runId);
        if (!from.isRawKept() || from.getState().occupies()) {
            refuse("그 실행의 원본이 남아 있지 않아 replay 할 수 없습니다.");
        }
        requireStreams(p, stream, PipelineRunTrigger.REPLAY);
        // 받기가 끝까지 가지 못한 Stream 은 원본이 없거나 테이블의 일부라 누름에서 거절한다(DP-C5). 쪽 수로 가리지 않는다 —
        // 응답 규칙이 레코드 없이 끝낸 받기는 쪽이 없어도 끝까지 간 것이다.
        // 이번 replay 가 돌릴 Stream 을 runner 와 같이 고른다 — 여기를 지나친 Stream 은 실행을 FAILED 로 끝낸다.
        Set<String> complete = runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(runId).stream()
                .filter(PipelineRunStream::isRawComplete)
                .map(PipelineRunStream::getStreamTable)
                .collect(Collectors.toSet());
        List<String> partial = store.read(id).streamsOrEmpty().stream()
                .filter(s -> stream == null || stream.isBlank() || s.table().equals(stream))
                .filter(s -> PipelineRunner.refusalFor(PipelineRunTrigger.REPLAY, s) == null)
                .map(Stream::table)
                .filter(t -> !complete.contains(t))
                .toList();
        if (!partial.isEmpty()) {
            refuse("그 실행은 Stream " + String.join(", ", partial) + " 의 원본을 끝까지 받지 못해 replay 할 수 없습니다.");
        }
        return runner.start(id, new RunSpec(PipelineRunTrigger.REPLAY, userId, runId, blankToNull(stream), null, null,
                null)).orElseThrow(PipelineService::alreadyRunning);
    }

    public Long replay(String userId, Long id, Long runId) {
        return replay(userId, id, runId, null);
    }

    /** 실행 변수의 기간을 지난 기간으로 두고 한 번 돌린다 — 실행 날짜는 그 끝이다(DP-C5). */
    public Long backfill(String userId, Long id, LocalDate from, LocalDate to) {
        Pipeline p = find(id);
        if (from == null || to == null) refuse("backfill 할 기간의 처음과 끝을 주세요.");
        if (from.isAfter(to)) refuse("기간의 처음이 끝보다 늦습니다.");
        requireStreams(p, null, PipelineRunTrigger.BACKFILL);
        return runner.start(id, new RunSpec(PipelineRunTrigger.BACKFILL, userId, null, null, from, to, null))
                .orElseThrow(PipelineService::alreadyRunning);
    }

    /** incremental Stream 하나의 cursor 를 비우고 처음부터 받아 새 테이블로 바꿔 끼운다(DP-C5). */
    public Long reset(String userId, Long id, String stream) {
        Pipeline p = find(id);
        if (stream == null || stream.isBlank()) refuse("reset 할 Stream 을 고르세요.");
        requireStreams(p, stream, PipelineRunTrigger.RESET);
        return runner.start(id, new RunSpec(PipelineRunTrigger.RESET, userId, null, stream, null, null, null))
                .orElseThrow(PipelineService::alreadyRunning);
    }

    // 고른 Stream 이 그 누름으로 돌 수 없거나, 모든 Stream 이 돌 수 없으면 거절한다(DP-C5).
    private void requireStreams(Pipeline p, String stream, PipelineRunTrigger trigger) {
        List<Stream> all = store.read(p.getPipelineId()).streamsOrEmpty();
        if (stream != null && !stream.isBlank()) {
            Stream s = all.stream().filter(x -> x.table().equals(stream)).findFirst()
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Stream " + stream + " 이(가) 없습니다."));
            String refused = PipelineRunner.refusalFor(trigger, s);
            if (refused != null) refuse("Stream " + s.table() + ": " + refused);
            return;
        }
        if (all.stream().allMatch(s -> PipelineRunner.refusalFor(trigger, s) != null)) {
            refuse("이 Pipeline 의 Stream 은 모두 " + trigger + " 로 돌 수 없습니다: "
                    + PipelineRunner.refusalFor(trigger, all.get(0)));
        }
    }

    /**
     * Stream 하나의 가장 늦은 세대를 대상 자리로 바꿔 끼운다(DP-I12). 비켜 나는 테이블이 가장 늦은 세대가 되어, 다시 되돌리면
     * 원래대로다. cursor 와 정의는 그대로다. Pipeline 행을 잡은 채 하므로 그 사이 실행이 시작하지 못하고 기다린다.
     */
    @Transactional
    public PipelineView revert(Long id, String streamTable) {
        Pipeline p = pipelines.findForUpdate(id).orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (p.getRunningRunId() != null) {
            refuse("이 Pipeline 의 실행이 기다리거나 도는 중이라 되돌리지 않습니다 — 끝난 뒤 되돌리세요.");
        }
        Stream s = store.read(id).streamsOrEmpty().stream()
                .filter(x -> x.table().equals(streamTable)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (s.adopts()) {
            refuse("Stream " + s.table() + " 은(는) 기존 테이블에 그 자리에서 싣기에 세대를 두지 않아 되돌릴 것이 없습니다.");
        }
        DbSource target = dbSources.findById(p.getTargetDbSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "대상 DB Source 가 없습니다."));
        TargetDialect dialect = TargetDialect.of(target.getDbType())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "지원하지 않는 dialect 입니다."));
        PipelineObjectRegistry registry = new PipelineObjectRegistry(objects, target.getId(), id, p.getName(), s.table());
        try {
            targets.inTarget(target, Exemption.because("사람이 누른 쓰기 — System Admin 이 그 Stream 의 대상과 가장 늦은 세대를 "
                    + "이름 바꾸기로 맞바꾸는 것이다. 정의에는 판정할 계획이 없다."), conn -> {
                new PipelineLoader(dialect, conn, registry).revert(p.getTargetSchema(), PipelineStreams.family(s));
                return null;
            });
        } catch (PipelineRunFailure e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        } catch (RuntimeException e) {
            // 대상 DB driver·pool 의 원문은 정해진 문구와 오류 ID 로 바꾼다 — 원문은 그 ID 를 실은 ERROR 줄에 남는다.
            throw new BusinessException(ExceptionMessage.PIPELINE_REVERT_FAILED, e.getMessage(), e);
        }
        return get(id);
    }

    /** 목록의 것 하나를 대상에서 지운다(DP-I4). 스키마는 비었을 때만 지워진다. */
    public void dropObject(Long objectId) {
        PipelineObject o = objects.findById(objectId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        DbSource source = dbSources.findById(o.getDbSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "그 DB Source 가 없습니다."));
        TargetDialect dialect = TargetDialect.of(source.getDbType())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "지원하지 않는 dialect 입니다."));
        if (o.getKind() == PipelineObjectKind.TABLE && o.getPipelineId() != null) {
            pipelines.findById(o.getPipelineId()).filter(p -> p.getRunningRunId() != null).ifPresent(p -> {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "그 테이블을 싣는 실행이 기다리거나 도는 중입니다 — 끝난 뒤 지우세요.");
            });
        }
        PipelineObjectRegistry registry = new PipelineObjectRegistry(objects, source.getId(), o.getPipelineId(),
                o.getPipelineName(), o.getStreamTable());
        try {
            targets.inTarget(source, Exemption.because("사람이 승인한 쓰기 — System Admin 이 Pipeline Object 목록에서 골라 "
                    + "지우는 것이다. 정의에는 판정할 계획이 없다."), conn -> {
                PipelineLoader loader = new PipelineLoader(dialect, conn, registry);
                if (o.getKind() == PipelineObjectKind.SCHEMA) loader.dropSchema(o.getSchemaName());
                else loader.dropTable(o.getSchemaName(), o.getObjectName());
                return null;
            });
        } catch (PipelineRunFailure e) {
            // 제품이 쓴 거절(비지 않은 스키마)만 그 문장 그대로 낸다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        } catch (RuntimeException e) {
            // 그 밖은 대상 DB driver·pool·코드의 원문(스키마·테이블 이름, 내부 주소)이라 정해진 문구와 오류 ID 만 내고, 원문은 그
            // ID 를 실은 ERROR 줄에 남긴다.
            throw new BusinessException(ExceptionMessage.PIPELINE_OBJECT_DROP_FAILED, e.getMessage(), e);
        }
    }

    /** 마지막 읽기가 보지 못한 것을 목록에서 뺀다 — 데이터베이스는 바뀌지 않는다. 보이는 것은 빼지 않고 지운다(DP-I4). */
    @Transactional
    public void removeObject(Long objectId) {
        PipelineObject o = objects.findById(objectId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!Boolean.FALSE.equals(o.getPresent())) {
            refuse("마지막으로 읽었을 때 보인 것은 목록에서 빼지 않습니다 — 없음으로 보인 것만 뺍니다. 보이는 것은 지웁니다.");
        }
        objects.delete(o);
    }

    /**
     * 테이블 하나를 Pipeline Object 목록에서만 뺀다 — 테이블과 데이터는 데이터베이스에 그대로 남는다. 어느 Pipeline 의 저장된
     * Stream 이든 그 테이블을 싣는 동안은 놓아주지 않는다.
     */
    @Transactional
    public void releaseObject(Long objectId) {
        // 그 테이블을 싣는 Stream 을 저장 둘이 함께 더하지 못하게 저장과 같은 울타리 안에서 본다.
        if (namedLock != null) namedLock.fence(SchedulerLock.LOCK_PIPELINE_SAVE);
        PipelineObject o = objects.findById(objectId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (o.getKind() != PipelineObjectKind.TABLE) {
            refuse("스키마는 놓아주지 않습니다 — 놓아주는 것은 테이블입니다.");
        }
        if (Boolean.FALSE.equals(o.getPresent())) {
            refuse("마지막으로 읽었을 때 없던 테이블은 놓아주지 않고 목록에서 걷습니다.");
        }
        if (PipelineLoader.loadName(o.getObjectName())) {
            refuse("적재가 짓는 이름의 테이블(새 테이블·세대)은 놓아주지 않습니다 — 그 Stream 의 다음 적재가 그 이름을 씁니다. 지웁니다.");
        }
        List<String> loading = new ArrayList<>();
        for (Pipeline other : pipelines.findByTargetDbSourceId(o.getDbSourceId())) {
            if (!Objects.equals(PipelineObjectRegistry.norm(other.getTargetSchema()), o.getSchemaName())) continue;
            for (Stream s : store.read(other.getPipelineId()).streamsOrEmpty()) {
                if (PipelineStreams.family(s).contains(o.getObjectName())) {
                    loading.add("Pipeline " + other.getName() + " 의 Stream " + s.table());
                }
            }
        }
        if (!loading.isEmpty()) {
            refuse("이 테이블을 싣는 Stream 이 있어 놓아주지 않습니다: " + String.join(", ", loading)
                    + " — 그 Stream 을 정의에서 빼고 저장한 뒤 놓아주세요.");
        }
        objects.delete(o);
    }

    /** preview(DP-C4) — 원천 key 는 친 것, 없으면 그 Pipeline 에 저장된 것. 아무것도 싣거나 남기지 않는다. */
    public PipelinePreviewView preview(String userId, PipelinePreviewRequest req) {
        if (req == null || req.definition() == null) refuse("preview 할 정의가 없습니다.");
        PipelineSaveRequest r = normalized(req.definition());
        if (r.sourceKind() == null) refuse(SOURCE_KIND_NEEDED);
        r = withFileFacts(r, req.pipelineId());
        String key = r.sourceKey();
        if ((key == null || key.isEmpty()) && req.pipelineId() != null) {
            Pipeline p = find(req.pipelineId());
            // 저장된 key 는 저장할 때의 주소로만 간다 — 친 정의가 다른 곳을 부르면 key 를 다시 친다(DP-I9).
            if (p.hasSourceKey() && SourceKeyDestination.movesKey(p.getSourceKind(), store.read(p.getPipelineId()),
                    r.sourceKind(), r.definition())) {
                refuse(SourceKeyDestination.RETYPE_KEY);
            }
            key = p.hasSourceKey() ? p.openSourceKey() : null;
        }
        return previewer.preview(r, req.pipelineId(), lower(req.stream()), key, userId);
    }

    // ===== 저장이 거르는 것 (DP-C3) =====

    private DbSource check(PipelineSaveRequest r, Long id) {
        if (r.name() == null || r.name().isBlank()) refuse("이름이 비었습니다.");
        if (r.sourceKind() == null) refuse(SOURCE_KIND_NEEDED);
        if (r.targetDbSourceId() == null) refuse("대상 DB Source 를 정하세요.");
        DbSource target = dbSources.findById(r.targetDbSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "대상 DB Source 가 없습니다."));
        if (!Boolean.TRUE.equals(target.getWritesEnabled()) || target.transport() != DbTransport.JDBC) {
            refuse("대상 DB Source 가 쓰기를 허용하지 않습니다 — System Admin 이 그 DB Source 의 쓰기를 켭니다.");
        }
        TargetDialect dialect = TargetDialect.of(target.getDbType()).orElse(null);
        if (dialect == null) refuse(target.getDbType() + " 에는 Pipeline 이 싣지 않습니다.");
        PipelineDefinition def = r.definition();
        if (def == null || def.streamsOrEmpty().isEmpty()) refuse("Stream 이 하나도 없습니다.");
        if (r.targetSchema() != null) name("대상 스키마", r.targetSchema(), dialect.maxNameLength());
        int tableMax = dialect.maxNameLength() - PipelineLoader.FRESH_SUFFIX.length();
        Set<String> tables = new HashSet<>();
        boolean holdsSensitive = false;
        for (Stream s : def.streamsOrEmpty()) {
            holdsSensitive |= checkStream(s, dialect, tableMax, tables);
            checkExpressions(s, r.sourceKind() == PipelineSourceKind.DB);
        }
        switch (r.sourceKind()) {
            case HTTP -> {
                if (def.http() == null) refuse("HTTP 원천이 비었습니다.");
                for (Stream s : def.streamsOrEmpty()) checkHttp(PipelineStreams.http(def.http(), s));
            }
            case DB -> checkDb(def);
            case FILE -> {
                for (Stream s : def.streamsOrEmpty()) checkFile(id, s);
            }
            case TABLE -> {
                for (Stream s : def.streamsOrEmpty()) checkConstants(s);
            }
        }
        checkValuesFrom(def);
        try {
            RecordStepChecks.check(def, r.sourceKind() == PipelineSourceKind.DB);
        } catch (RecordStepChecks.Refused e) {
            refuse(e.getMessage());
        }
        for (Stream s : def.streamsOrEmpty()) checkValueSlices(def, r.sourceKind(), s);
        if (r.scheduleCron() != null && !ReportRefreshSchedule.isValidCron(r.scheduleCron())) {
            refuse("일정(cron)이 올바르지 않습니다: " + r.scheduleCron());
        }
        if (r.scheduleCron() != null && r.upstreamPipelineId() != null) {
            refuse("일정과 앞 Pipeline 을 함께 정할 수 없습니다 — 하나만 고르세요.");
        }
        checkOtherPipelines(id, target.getId(), r.targetSchema(), tables);
        if (holdsSensitive && !store.atRestKeyPresent()) {
            refuse("싣지 않거나 암호화해 싣는 칸이 있는데 이 배포에 at-rest 키가 없습니다 — at-rest 키를 먼저 넣습니다.");
        }
        checkUpstream(id, r.upstreamPipelineId());
        checkNotification(r);
        if (r.freshnessMinutes() != null && r.freshnessMinutes() < 1) refuse("신선도 기준은 1분 이상이어야 합니다.");
        if (r.operatorUserId() != null && !roles.rolesOfUserId(r.operatorUserId()).contains(QuviRole.SYSTEM_ADMIN)) {
            refuse("Operator '" + r.operatorUserId() + "' 은(는) System Admin 이 아닙니다 — Operator 는 System Admin 이어야 합니다.");
        }
        if (id != null) checkStillAdopted(store.read(id), def);
        checkTargetTables(def, target, dialect, r.targetSchema());
        return target;
    }

    // 이어받은 테이블을 표시 없는 Stream 이 싣게 되면 다음 실행이 그 테이블을 새 테이블로 바꿔 끼운다 — 원래 테이블은 세대로 밀렸다가
    // 지워지고, 새 테이블에는 그 테이블의 칸 type·index·권한·view 가 없다. 표시 하나를 떼는 것으로 그렇게 되지 않게 막는다.
    private static void checkStillAdopted(PipelineDefinition stored, PipelineDefinition def) {
        if (stored == null) return;
        Set<String> adopted = new HashSet<>();
        for (Stream s : stored.streamsOrEmpty()) {
            if (s.adopts()) adopted.add(s.table().toLowerCase(Locale.ROOT));
        }
        if (adopted.isEmpty()) return;
        for (Stream s : def.streamsOrEmpty()) {
            if (s.adopts()) continue;
            for (String t : PipelineStreams.family(s)) {
                if (adopted.contains(t.toLowerCase(Locale.ROOT))) {
                    refuse("Stream " + s.table() + ": 테이블 " + t + " 은(는) 기존 테이블에 적재(adoptTable)로 이어받은 테이블이라 "
                            + "표시 없이 실을 수 없습니다 — 표시를 떼면 다음 실행이 그 테이블을 새 테이블로 바꿔 끼우고 원래 테이블을 "
                            + "세대로 밀어 지웁니다. 그 테이블에서 손을 떼려면 Stream 을 정의에서 빼고 저장한 뒤 놓아주고, QUVI 가 만든 "
                            + "테이블에 실으려면 새 테이블 이름을 씁니다.");
                }
            }
        }
    }

    // 대상을 읽을 수 있으면 실행이 실패할 테이블을 저장 때 거절한다 — 읽지 못하면 거절하지 않는다: 실행이 같은 것을 다시 본다.
    private void checkTargetTables(PipelineDefinition def, DbSource target, TargetDialect dialect, String schema) {
        PipelineObjectRegistry listed = new PipelineObjectRegistry(objects, target.getId(), null, "", null);
        String refusal;
        try {
            refusal = targets.inTarget(target, Exemption.because("테이블을 읽지 않는 문장 — 저장하는 정의의 테이블이 있는지와 그 칸 "
                    + "이름만 WHERE 1 = 0 과 메타데이터로 묻는다. 행을 하나도 읽지 않는다."), conn -> {
                PipelineLoader loader = new PipelineLoader(dialect, conn, listed);
                for (Stream s : def.streamsOrEmpty()) {
                    if (!s.adopts()) {
                        for (String t : PipelineStreams.family(s)) {
                            if (loader.exists(schema, t) && !listed.isListed(schema, t)) {
                                return "Stream " + s.table() + ": 테이블 " + dialect.qualified(schema, t) + " 이(가) 이미 있고 "
                                        + "QUVI 가 만든 것이 아닙니다 — 그 테이블에 이어 싣으려면 Stream 에 '기존 테이블에 적재' 를 "
                                        + "표시합니다(adoptTable).";
                            }
                        }
                    } else if (s.policyOrStop() == SchemaChangePolicy.STOP && loader.exists(schema, s.table())) {
                        List<String> missing = loader.missingColumns(schema, s.table(),
                                PipelineLoader.physical(RecordTransformer.loaded(s.columnsOrEmpty())));
                        if (!missing.isEmpty()) {
                            return "Stream " + s.table() + ": " + PipelineLoader.missingColumnsReason(
                                    dialect.qualified(schema, s.table()), missing);
                        }
                    }
                }
                return null;
            });
        } catch (RuntimeException e) {
            return;
        }
        if (refusal != null) refuse(refusal);
    }

    // 앞 Pipeline 이 없거나, 이어 붙이면 사슬이 자기에게 돌아오면 거절한다(DP-I17).
    private void checkUpstream(Long id, Long upstream) {
        if (upstream == null) return;
        if (pipelines.findById(upstream).isEmpty()) refuse("앞 Pipeline " + upstream + " 이(가) 없습니다.");
        List<Long> chain = PipelineDocuments.cycle(id, upstream, edges(id));
        if (chain != null) {
            Map<Long, String> names = pipelines.findAllById(chain.stream().filter(Objects::nonNull).toList()).stream()
                    .collect(Collectors.toMap(Pipeline::getPipelineId, Pipeline::getName));
            refuse("앞 Pipeline 이 자기에게 돌아오는 사슬을 만듭니다: " + chain.stream()
                    .map(x -> x == null ? "(이 Pipeline)" : names.getOrDefault(x, String.valueOf(x)))
                    .collect(Collectors.joining(" → ")));
        }
    }

    /** Pipeline 마다 그 앞 Pipeline 들 — {@code except} 의 것은 빼고 부르는 쪽이 더한다. */
    private Map<Long, Set<Long>> edges(Long except) {
        Map<Long, Set<Long>> out = new HashMap<>();
        for (Pipeline other : pipelines.findAll()) {
            if (other.getPipelineId().equals(except) || other.getUpstreamPipelineId() == null) continue;
            out.put(other.getPipelineId(), Set.of(other.getUpstreamPipelineId()));
        }
        return out;
    }

    private void checkNotification(PipelineSaveRequest r) {
        PipelineNotification n = r.notification();
        if (n == null || !n.chosen()) return;
        if (n.afterFailures() != null && n.afterFailures() < 1) refuse("이어진 실패 수는 1 이상이어야 합니다.");
        if (n.universeId() == null || n.recipient() == null || n.recipient().isBlank()) {
            refuse("알림을 고르면 받는 곳의 Universe 와 받는 곳을 정해야 합니다.");
        }
        boolean known = notifications.recipients(n.universeId()).stream()
                .anyMatch(x -> x.getName() != null && x.getName().equalsIgnoreCase(n.recipient().strip()));
        if (!known) refuse("받는 곳 '" + n.recipient() + "' 은(는) 그 Universe 의 받는 곳이 아닙니다.");
        if (r.operatorUserId() != null && !Objects.equals(settings.universeIdOf(r.operatorUserId()), n.universeId())) {
            refuse("Operator '" + r.operatorUserId() + "' 이(가) 알림의 Universe 에 있지 않습니다.");
        }
    }

    // 배열(path)·칸 여러 개(unpivot)·글 하나(explode) 중 하나로 행을 만든다. 이름은 저장 때 소문자가 되니 칸 이름 견줌도 그렇게 한다.
    private static void checkChildShape(String who, Child c) {
        String at = who + ": 자식 테이블 '" + c.table() + "'";
        boolean array = c.path() != null && !c.path().isBlank();
        if (c.unpivot() != null && c.unpivot().isEmpty()) refuse(at + " 의 unpivot 에 칸이 하나도 없습니다.");
        int kinds = (array ? 1 : 0) + (!c.unpivotOrEmpty().isEmpty() ? 1 : 0) + (c.explode() != null ? 1 : 0);
        if (kinds == 0) refuse(at + " 의 행을 만들 곳이 없습니다 — 배열 경로(path), unpivot, explode 중 하나가 있어야 합니다.");
        if (kinds > 1) refuse(at + " 은(는) 배열 경로(path), unpivot, explode 중 하나만 둡니다.");
        Set<String> names = new HashSet<>();
        for (UnpivotItem i : c.unpivotOrEmpty()) {
            if (i == null || i.name() == null || i.name().isBlank() || i.path() == null || i.path().isBlank()) {
                refuse(at + " 의 unpivot 칸은 이름(name)과 경로(path)가 모두 있어야 합니다.");
            }
            if (!names.add(i.name())) refuse(at + " 의 unpivot 이름 '" + i.name() + "' 이(가) 겹칩니다.");
        }
        if (c.explode() != null) {
            if (c.explode().path() == null || c.explode().path().isBlank()) refuse(at + " 의 explode 경로(path)가 비었습니다.");
            if (c.explode().separator() == null || c.explode().separator().isEmpty()) {
                refuse(at + " 의 explode 구분자(separator)가 비었습니다.");
            }
        }
    }

    /** @return 싣지 않거나 암호화해 싣는 칸이 있는가 */
    private boolean checkStream(Stream s, TargetDialect dialect, int tableMax, Set<String> tables) {
        name("대상 테이블", s.table(), tableMax);
        String who = "Stream " + s.table();
        // 적재가 짓는 이름의 꼴이면 다른 Stream 의 적재가 그 테이블을 남은 것으로 알고 지우거나 비켜 둔 것으로 알고 가져간다.
        for (String t : PipelineStreams.family(s)) {
            if (PipelineLoader.loadName(t)) {
                refuse(who + ": 테이블 이름 '" + t + "' 은(는) QUVI 가 적재에 쓰는 이름의 꼴(_qpn·_qps·_qpo·_qg0–_qg9 로 끝남)입니다.");
            }
        }
        SyncMode mode = s.syncModeOrDefault();
        if (mode != SyncMode.FULL_REFRESH_OVERWRITE && !dialect.transactionalDml()) {
            refuse(who + ": 이 대상은 쓰기를 한 트랜잭션에 묶지 못해 full refresh overwrite 만 실을 수 있습니다.");
        }
        if (s.columnsOrEmpty().isEmpty()) refuse(who + ": 매핑에 칸이 하나도 없습니다.");
        if (RecordTransformer.loaded(s.columnsOrEmpty()).isEmpty()) refuse(who + ": 싣는 칸이 하나도 없습니다.");
        Map<String, Column> byName = new LinkedHashMap<>();
        boolean sensitive = checkColumns(who, s.columnsOrEmpty(), dialect, byName);
        Set<String> reserved = new HashSet<>(RESERVED);
        if (mode == SyncMode.FULL_REFRESH_APPEND) {
            name(who + " 의 날짜 칸", s.dateColumnOrDefault(), dialect.maxNameLength());
            reserved.add(s.dateColumnOrDefault());
        }
        for (String n : byName.keySet()) {
            if (reserved.contains(n) || n.startsWith(PipelineLoader.POSITION_PREFIX)) {
                refuse(who + ": 칸 이름 '" + n + "' 은(는) QUVI 가 적재에 쓰는 이름입니다.");
            }
        }
        if (s.adopts() && !s.childrenOrEmpty().isEmpty()) {
            refuse(who + ": 기존 테이블에 싣는 Stream 은 자식 테이블을 둘 수 없습니다 — 기존 테이블에는 그 자리에서 싣고, 자식 테이블은 "
                    + "부모와 한 번에 바꿔 끼워야 함께 바뀝니다.");
        }
        boolean needsKey = mode.keyed() || !s.childrenOrEmpty().isEmpty();
        if (needsKey && s.keyColumnsOrEmpty().isEmpty()) refuse(who + ": key 칸이 있어야 합니다.");
        if (mode.incremental() && !s.hasCursor()) refuse(who + ": incremental Stream 은 cursor 칸이 있어야 합니다.");
        List<String> keyAndCursor = new ArrayList<>(s.keyColumnsOrEmpty());
        if (s.hasCursor()) keyAndCursor.add(s.cursorColumn());
        for (String k : keyAndCursor) {
            Column c = byName.get(k);
            if (c == null) refuse(who + ": key·cursor 칸 '" + k + "' 이(가) 매핑에 없습니다.");
            if (c.handlingOrLoad() != ColumnHandling.LOAD) {
                refuse(who + ": key·cursor 칸 '" + k + "' 은(는) 그대로 실어야 합니다.");
            }
            if (c.overflowOrQuarantine() != NumberOverflow.QUARANTINE) {
                refuse(who + ": key·cursor 칸 '" + k + "' 은(는) 반올림하거나 NULL 로 두지 않습니다 — 서로 다른 레코드가 한 key 로 합쳐집니다.");
            }
        }
        if (s.quarantineMaxCount() != null && s.quarantineMaxCount() < 0) refuse(who + ": 격리 한도 건수는 0 이상입니다.");
        if (s.quarantineMaxPercent() != null && (s.quarantineMaxPercent() < 0 || s.quarantineMaxPercent() > 100)) {
            refuse(who + ": 격리 한도 비율은 0–100 입니다.");
        }
        if (s.rowDropLimitPercent() != null && (s.rowDropLimitPercent() < 0 || s.rowDropLimitPercent() > 100)) {
            refuse(who + ": 행 수 감소 한도는 0–100 입니다.");
        }
        for (Slicing slicing : s.slicings()) checkSlicing(who, slicing);
        if (!tables.add(s.table())) refuse("테이블 '" + s.table() + "' 을(를) 두 Stream 이 싣습니다.");
        sensitive |= checkChildren(who, s.childrenOrEmpty(), s.keyColumnsOrEmpty(), dialect, tableMax, tables);
        return sensitive;
    }

    // 칸 식과 행 조건은 고른 연산만 쓰고, 싣지 않거나 암호화해 싣는 칸이 읽는 field 를 읽지 않는다 — 읽으면 그 칸을 감춘 선택을
    // 식이 평문으로 되돌린다(DP-I16). 자식 칸의 식은 그 배열 원소를 읽으니 그 자식 테이블의 칸과 견준다. unpivot·explode 자식은
    // 부모 레코드를 읽으니 부모와 한 레코드로 견주고, 그 레코드의 field 는 칸의 식뿐 아니라 칸의 경로로도 다른 테이블이 싣지 못한다.
    private static void checkExpressions(Stream s, boolean db) {
        String who = "Stream " + s.table();
        List<ExpressionRead> reads = expressionReads(who, null, s.columnsOrEmpty(), db, true);
        if (s.hasRowFilter()) {
            try {
                for (String p : RecordExpression.parse(s.rowFilter(), db, false).paths()) reads.add(new ExpressionRead(null, p));
            } catch (RecordExpression.Invalid e) {
                refuse(who + ": 행 조건 — " + e.getMessage());
            }
        }
        List<ReadTable> record = new ArrayList<>();
        record.add(new ReadTable(who, null, s.columnsOrEmpty(), reads));
        checkChildExpressions(who, s.childrenOrEmpty(), record, db);
        hidden(record);
    }

    private static void checkChildExpressions(String who, List<Child> children, List<ReadTable> record, boolean db) {
        for (Child c : children) {
            String at = who + " 의 자식 테이블 " + c.table();
            List<ExpressionRead> reads = expressionReads(at, c, c.columnsOrEmpty(), db, false);
            if (c.hasRowFilter()) {
                try {
                    for (String p : RecordExpression.parse(c.rowFilter(), db, false).paths()) {
                        for (String back : ChildReads.expand(c, p)) reads.add(new ExpressionRead(null, back));
                    }
                } catch (RecordExpression.Invalid e) {
                    refuse(at + ": 행 조건 — " + e.getMessage());
                }
            }
            ReadTable table = new ReadTable(at, c, c.columnsOrEmpty(), reads);
            if (c.fansOut()) {
                record.add(table);
                checkChildExpressions(who, c.childrenOrEmpty(), record, db);
            } else {
                List<ReadTable> own = new ArrayList<>();
                own.add(table);
                checkChildExpressions(who, c.childrenOrEmpty(), own, db);
                hidden(own);
            }
        }
    }

    // 한 레코드를 읽는 테이블 하나 — {@code expressionReads} 는 그 칸 식·행 조건이 읽는 경로(부모 레코드의 경로로 되돌린 것)다.
    private record ReadTable(String label, Child child, List<Column> columns, List<ExpressionRead> expressionReads) {

        // 칸이 읽는 field 들(부모 레코드의 경로로 되돌린 것) — 경로로 읽든 식으로 읽든 같다.
        List<String> fieldsOf(Column c) {
            if (!c.computed()) return ChildReads.expand(child, c.pathOrName());
            return expressionReads.stream().filter(r -> r.by() == c).map(ExpressionRead::path).toList();
        }
    }

    // 식 하나가 읽는 경로 하나 — {@code by} 는 그 식을 둔 칸이고, 행 조건이면 null.
    private record ExpressionRead(Column by, String path) {
    }

    private static List<ExpressionRead> expressionReads(String who, Child child, List<Column> columns, boolean db,
                                                        boolean counts) {
        List<ExpressionRead> reads = new ArrayList<>();
        for (Column c : columns) {
            if (!c.computed()) continue;
            if (c.path() != null) refuse(who + ": 칸 '" + c.name() + "' 은(는) 경로와 식 중 하나만 둡니다.");
            try {
                for (String p : RecordExpression.parse(c.expression(), db, counts).paths()) {
                    for (String back : ChildReads.expand(child, p)) reads.add(new ExpressionRead(c, back));
                }
            } catch (RecordExpression.Invalid e) {
                refuse(who + ": 칸 '" + c.name() + "' 의 식 — " + e.getMessage());
            }
        }
        return reads;
    }

    private static void hidden(List<ReadTable> record) {
        for (ReadTable t : record) {
            for (Column c : t.columns()) {
                if (c.handlingOrLoad() == ColumnHandling.LOAD) continue;
                for (String guarded : t.fieldsOf(c)) {
                    String g = ChildReads.lower(guarded);
                    for (ReadTable reader : record) {
                        for (ExpressionRead read : reader.expressionReads()) {
                            // 감춘 칸의 식은 자기가 감추는 field 를 읽는다.
                            if (read.by() == c) continue;
                            if (overlaps(ChildReads.lower(read.path()), g)) {
                                refuse(reader.label() + ": 칸 식·행 조건이 읽는 field '" + read.path()
                                        + "' 은(는) 싣지 않거나 암호화해 싣는 칸 '" + c.name() + "' 의 field 라 읽을 수 없습니다.");
                            }
                        }
                        // 같은 테이블의 칸은 같은 field 를 싣지 않고 암호화해 함께 싣는 일이 있다 — 다른 테이블이 그 field 를 그대로 실으면
                        // 감춘 칸이 있는 뜻이 없다.
                        if (reader == t) continue;
                        for (Column other : reader.columns()) {
                            if (other.computed() || other.handlingOrLoad() != ColumnHandling.LOAD) continue;
                            for (String path : ChildReads.expand(reader.child(), other.pathOrName())) {
                                if (overlaps(ChildReads.lower(path), g)) {
                                    refuse(reader.label() + ": 칸 '" + other.name() + "' 이(가) 읽는 field '" + path
                                            + "' 은(는) 같은 레코드에서 싣지 않거나 암호화해 싣는 칸 '" + c.name()
                                            + "' 의 field 라 그대로 실을 수 없습니다.");
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean overlaps(String read, String guarded) {
        return read.equals(guarded) || read.startsWith(guarded + ".") || guarded.startsWith(read + ".");
    }

    private static void checkSlicing(String who, Slicing slicing) {
        if (slicing == null || slicing.kind() == null) return;
        if (slicing.kind() == SliceKind.PERIOD && slicing.days() != null && slicing.days() < 1) {
            refuse(who + ": 기간 조각은 1일 이상이어야 합니다.");
        }
        if (slicing.kind() == SliceKind.KEY_RANGE && slicing.boundsOrEmpty().size() < 2) {
            refuse(who + ": key 범위 조각은 경계 값이 둘 이상이어야 합니다.");
        }
    }

    // 값마다 같은 주소를 부르면 같은 레코드가 값 수만큼 실리고, 값 조각이 아닌 Stream 의 ${value} 는 늘 빈 글이다. 조각이 여럿이면 곱이라
    // 같은 종류(기간·key 범위)가 둘이면 뒤가 앞을 덮고, 값 변수의 이름이 겹치면 앞의 값이 사라진다.
    private static void checkValueSlices(PipelineDefinition def, PipelineSourceKind kind, Stream s) {
        String who = "Stream " + s.table();
        if (kind == PipelineSourceKind.FILE || kind == PipelineSourceKind.TABLE) {
            if (!s.slicings().isEmpty() || s.columnsOrEmpty().stream().anyMatch(Column::carriesSliceValue)) {
                refuse(who + ": 올린 파일과 값 표는 나눠 받지 않습니다.");
            }
            return;
        }
        List<Slicing> axes = s.slicings();
        for (SliceKind k : List.of(SliceKind.PERIOD, SliceKind.KEY_RANGE)) {
            if (axes.stream().filter(a -> a.kind() == k).count() > 1) {
                refuse(who + ": " + (k == SliceKind.PERIOD ? "기간" : "key 범위") + " 조각은 하나만 둘 수 있습니다.");
            }
        }
        // 레코드가 온 첫 값에서 멈추려면 값을 적은 차례로 하나씩 받아야 한다 — 읽어 온 값에는 차례가 없고, 다른 조각과 곱하면 어느 곱에서
        // 멈출지가 정해지지 않는다.
        for (Slicing a : axes) {
            if (!a.stopsAtFirstWithRecords()) continue;
            if (a.kind() != SliceKind.VALUES || a.valuesFrom() != null) {
                refuse(who + ": firstWithRecords 는 값을 정의에 적은 값 조각에만 정합니다.");
            }
            if (axes.size() > 1) refuse(who + ": firstWithRecords 를 정한 조각은 그 Stream 의 하나뿐인 조각이어야 합니다.");
        }
        List<Slicing> byValues = axes.stream().filter(a -> a.kind() == SliceKind.VALUES).toList();
        Set<String> placed = new LinkedHashSet<>();
        for (String t : PipelineStreams.requestTexts(def, kind, s)) placed.addAll(RunVariables.valueRefs(t));
        if (byValues.isEmpty()) {
            boolean carried = s.columnsOrEmpty().stream().anyMatch(Column::carriesSliceValue);
            if (!placed.isEmpty() || carried) refuse(who + ": ${value} 는 값 목록으로 나눠 받는 Stream 에만 씁니다.");
            return;
        }
        Set<String> declared = new LinkedHashSet<>();
        for (Slicing slicing : byValues) {
            List<String> values = slicing.valuesOrEmpty();
            if (slicing.name() != null && !slicing.name().isBlank()) {
                if (!VALUE_NAME.matcher(slicing.name()).matches()) {
                    refuse(who + ": 값 변수의 이름 '" + slicing.name() + "' 은(는) 영문자·숫자·밑줄이고 영문자나 밑줄로 시작해야 합니다.");
                }
                if (slicing.valuesFrom() != null && slicing.valuesFrom().column() == null) {
                    refuse(who + ": 이름은 적은 값 목록이나 칸 하나에만 정합니다 — 칸 여럿은 칸 이름이 변수 이름입니다.");
                }
            }
            if (slicing.valuesFrom() != null) {
                if (!values.isEmpty()) refuse(who + ": 값 목록은 정의에 적거나 다른 Stream 의 칸에서 읽거나 둘 중 하나만 정합니다.");
            } else {
                if (values.isEmpty()) refuse(who + ": 값 목록이 비었습니다.");
                Set<String> seen = new HashSet<>();
                for (String v : values) {
                    if (v == null || v.isBlank()) refuse(who + ": 값 목록에 빈 값이 있습니다.");
                    if (!seen.add(v)) refuse(who + ": 값 목록에 '" + v + "' 이(가) 두 번 있습니다.");
                    checkWrittenValue(who, v);
                }
            }
            for (String ref : slicing.valueRefs()) {
                if (!declared.add(ref)) refuse(who + ": 값 변수 ${" + ref + "} 이(가) 두 조각에 있습니다 — 이름을 달리 정하세요.");
            }
        }
        for (String ref : declared) {
            if (!placed.contains(ref)) {
                refuse(who + ": 값 목록으로 나눠 받으려면 주소·parameter·본문·문장에 ${" + ref + "} 를 넣어야 합니다.");
            }
        }
        for (String ref : placed) {
            if (!declared.contains(ref)) refuse(who + ": ${" + ref + "} 은(는) 이 Stream 의 값 조각이 채우지 않는 변수입니다.");
        }
        for (Column c : s.columnsOrEmpty()) {
            if (c.carriesSliceValue() && !declared.contains(c.sliceValueRef())) {
                refuse(who + ": 칸 '" + c.name() + "' 이(가) 싣는 ${" + c.sliceValueRef() + "} 은(는) 이 Stream 의 값 조각이 채우지 않는 변수입니다.");
            }
        }
    }

    // 적은 값은 받기 전에 채운다 — 그때 아는 것은 실행 날짜와 기간뿐이다. cursor·key 범위·다른 값 변수는 빈 글로 채워져 조용히 틀린
    // 주소를 부른다.
    private static void checkWrittenValue(String who, String value) {
        for (String name : RunVariables.names(value)) {
            if (!WRITTEN_VALUE_VARIABLES.contains(name)) {
                refuse(who + ": 값 목록의 값 '" + value + "' 에는 실행 날짜와 기간의 변수(${date:…}·${start:…}·${end:…})만 쓸 수 "
                        + "있습니다.");
            }
        }
        try {
            RunVariables.check(value);
        } catch (IllegalArgumentException e) {
            refuse(who + ": 값 목록의 값 '" + value + "' — " + e.getMessage());
        }
    }

    // 값을 읽을 칸은 같은 Pipeline 의 Stream 이 그대로 싣는 칸이어야 한다 — 싣지 않는 칸은 테이블에 없고 암호화한 칸은 암호문이다.
    // Stream 사이가 고리를 이루면 어느 Stream 도 먼저 받을 수 없다(DP-I21).
    private static void checkValuesFrom(PipelineDefinition def) {
        Map<String, Stream> byTable = new HashMap<>();
        for (Stream s : def.streamsOrEmpty()) byTable.put(s.table(), s);
        Map<String, Set<String>> readsFrom = new LinkedHashMap<>();
        for (Stream s : def.streamsOrEmpty()) {
            for (Slicing slicing : s.valueReads()) {
                String who = "Stream " + s.table();
                ValuesFrom from = slicing.valuesFrom();
                boolean one = from.column() != null && !from.column().isBlank();
                if (from.stream() == null || from.stream().isBlank() || from.groupColumns().isEmpty()
                        || from.groupColumns().stream().anyMatch(c -> c == null || c.isBlank())) {
                    refuse(who + ": 값을 읽을 Stream 과 칸을 정하세요.");
                }
                if (one && from.columns() != null && !from.columns().isEmpty()) {
                    refuse(who + ": 값을 읽을 칸은 하나(column)나 여럿(columns) 중 하나만 정합니다.");
                }
                Stream source = byTable.get(from.stream());
                if (source == null) refuse(who + ": 값을 읽을 Stream '" + from.stream() + "' 이(가) 이 Pipeline 에 없습니다.");
                if (source == s) refuse(who + ": 값을 자기 테이블에서 읽을 수 없습니다.");
                Set<String> names = new HashSet<>(from.groupColumns());
                if (names.size() != from.groupColumns().size()) refuse(who + ": 값을 읽을 칸이 두 번 있습니다.");
                Set<String> aggregateNames = new HashSet<>();
                for (Aggregate a : from.aggregatesOrEmpty()) {
                    if (a.function() == null || a.column() == null || a.column().isBlank()) {
                        refuse(who + ": 집계는 MIN·MAX 와 읽을 칸을 정하세요.");
                    }
                    if (a.name() == null || !VALUE_NAME.matcher(a.name()).matches()) {
                        refuse(who + ": 집계의 변수 이름은 영문자·숫자·밑줄이고 영문자나 밑줄로 시작해야 합니다.");
                    }
                    if (!aggregateNames.add(a.name()) || (!one && names.contains(a.name()))) {
                        refuse(who + ": 집계의 이름 '" + a.name() + "' 이(가) 다른 값 변수와 겹칩니다.");
                    }
                }
                for (String column : from.allColumns()) {
                    Column c = source.columnsOrEmpty().stream().filter(x -> column.equals(x.name())).findFirst()
                            .orElse(null);
                    if (c == null) {
                        refuse(who + ": 값을 읽을 칸 '" + column + "' 이(가) Stream " + source.table() + " 의 매핑에 없습니다"
                                + " — 자식 테이블의 칸은 읽지 않습니다.");
                    }
                    if (c.handlingOrLoad() != ColumnHandling.LOAD) {
                        refuse(who + ": 값을 읽을 칸 '" + column + "' 은(는) 그대로 싣는 칸이어야 합니다.");
                    }
                }
                readsFrom.computeIfAbsent(s.table(), k -> new LinkedHashSet<>()).add(source.table());
            }
        }
        for (String start : readsFrom.keySet()) {
            List<String> chain = ringFrom(start, start, readsFrom, new ArrayList<>(List.of(start)), new HashSet<>());
            if (chain != null) refuse("Stream 이 서로의 칸에서 값을 읽어 고리를 이룹니다: " + String.join(" → ", chain));
        }
    }

    // start 에서 읽는 길을 따라가 다시 start 로 돌아오는 길 — 없으면 null.
    private static List<String> ringFrom(String start, String at, Map<String, Set<String>> readsFrom, List<String> chain,
                                         Set<String> seen) {
        for (String next : readsFrom.getOrDefault(at, Set.of())) {
            if (next.equals(start)) {
                List<String> ring = new ArrayList<>(chain);
                ring.add(start);
                return ring;
            }
            if (!seen.add(next)) continue;
            chain.add(next);
            List<String> ring = ringFrom(start, next, readsFrom, chain, seen);
            if (ring != null) return ring;
            chain.remove(chain.size() - 1);
        }
        return null;
    }

    private boolean checkChildren(String who, List<Child> children, List<String> keys, TargetDialect dialect,
                                  int tableMax, Set<String> tables) {
        boolean sensitive = false;
        for (Child c : children) {
            name(who + " 의 자식 테이블", c.table(), tableMax);
            checkChildShape(who, c);
            if (!tables.add(c.table())) refuse("테이블 '" + c.table() + "' 을(를) 두 Stream·자식 테이블이 싣습니다.");
            Map<String, Column> byName = new LinkedHashMap<>();
            sensitive |= checkColumns(who + " 의 자식 테이블 " + c.table(), c.columnsOrEmpty(), dialect, byName);
            for (String n : byName.keySet()) {
                if (keys.contains(n) || RESERVED.contains(n) || n.startsWith(PipelineLoader.POSITION_PREFIX)) {
                    refuse(who + ": 자식 테이블 '" + c.table() + "' 의 칸 이름 '" + n + "' 은(는) key 칸이나 QUVI 가 쓰는 이름과 겹칩니다.");
                }
            }
            sensitive |= checkChildren(who, c.childrenOrEmpty(), keys, dialect, tableMax, tables);
        }
        return sensitive;
    }

    /** @return 싣지 않거나 암호화해 싣는 칸이 있는가 */
    private boolean checkColumns(String who, List<Column> columns, TargetDialect dialect, Map<String, Column> byName) {
        boolean sensitive = false;
        for (Column c : columns) {
            name(who + " 의 칸", c.name(), dialect.maxNameLength());
            if (byName.put(c.name(), c) != null) refuse(who + ": 칸 이름 '" + c.name() + "' 이(가) 겹칩니다.");
            if (c.type() == null) refuse(who + ": 칸 '" + c.name() + "' 의 type 이 없습니다.");
            switch (c.type()) {
                case TEXT -> {
                    if (c.length() != null && (c.length() < 1 || c.length() > SourceShape.TEXT_MAX)) {
                        refuse(who + ": 칸 '" + c.name() + "' 의 길이는 1–" + SourceShape.TEXT_MAX + " 이어야 합니다.");
                    }
                }
                case DECIMAL -> {
                    int p = c.precision() == null ? 18 : c.precision();
                    int s = c.scale() == null ? 0 : c.scale();
                    if (p < 1 || p > 38 || s < 0 || s > p) refuse(who + ": 칸 '" + c.name() + "' 의 DECIMAL 자릿수가 올바르지 않습니다.");
                }
                default -> { }
            }
            checkOverflow(who, c);
            ColumnHandling h = c.handlingOrLoad();
            if (h != ColumnHandling.LOAD) sensitive = true;
            if (h == ColumnHandling.ENCRYPTED) {
                if (c.encryptionKeyName() == null || c.encryptionKeyName().isBlank()) {
                    refuse(who + ": 암호화해 싣는 칸 '" + c.name() + "' 에 Encryption Key Name 이 없습니다.");
                }
                DbSource g = c.gatewayDbSourceId() == null ? null : dbSources.findById(c.gatewayDbSourceId()).orElse(null);
                if (g == null || g.transport() != DbTransport.PROXY) {
                    refuse(who + ": 암호화해 싣는 칸 '" + c.name() + "' 의 gateway 는 PROXY DB Source 여야 합니다.");
                }
            }
        }
        return sensitive;
    }

    // 넘침 정책은 DECIMAL 칸만 갖고, 반올림 정책의 한계는 0 보다 커야 하며 ROUND_OR_NULL 만 쓴다(DP-I26).
    private void checkOverflow(String who, Column c) {
        NumberOverflow o = c.overflowOrQuarantine();
        if (o != NumberOverflow.QUARANTINE && c.type() != NeutralType.DECIMAL) {
            refuse(who + ": 칸 '" + c.name() + "' 의 넘침 정책은 DECIMAL 칸에만 둘 수 있습니다.");
        }
        if (o == NumberOverflow.ROUND_OR_NULL && (c.overflowFloor() == null || c.overflowFloor().signum() <= 0)) {
            refuse(who + ": 칸 '" + c.name() + "' 의 ROUND_OR_NULL 은 0 보다 큰 overflowFloor 가 있어야 합니다.");
        }
        if (o != NumberOverflow.ROUND_OR_NULL && c.overflowFloor() != null) {
            refuse(who + ": 칸 '" + c.name() + "' 의 overflowFloor 는 ROUND_OR_NULL 에만 씁니다.");
        }
    }

    // 다른 Pipeline 이 같은 대상의 같은 테이블을 싣고 있으면 서로 덮는다.
    private void checkOtherPipelines(Long id, Long targetId, String schema, Set<String> tables) {
        for (Pipeline other : pipelines.findByTargetDbSourceId(targetId)) {
            if (other.getPipelineId().equals(id) || !Objects.equals(other.getTargetSchema(), schema)) continue;
            for (Stream s : store.read(other.getPipelineId()).streamsOrEmpty()) {
                for (String t : PipelineStreams.family(s)) {
                    if (tables.contains(t)) refuse("테이블 '" + t + "' 은(는) Pipeline " + other.getName() + " 이(가) 싣습니다.");
                }
            }
        }
    }

    static final int MAX_WINDOW_SECONDS = 86_400;
    static final int MAX_CALL_LIMIT = 10_000_000;

    private void checkHttp(HttpSource h) {
        if (h.url() == null || !h.url().matches("(?i)^https?://.+")) refuse("HTTP 원천의 주소는 http:// 나 https:// 로 시작해야 합니다.");
        if (h.method() != null && !h.method().matches("(?i)GET|POST")) refuse("HTTP 원천은 GET 이나 POST 만 부릅니다.");
        KeyPlacement keyIn = h.keyIn() == null ? KeyPlacement.NONE : h.keyIn();
        boolean named = keyIn == KeyPlacement.QUERY || keyIn == KeyPlacement.HEADER;
        if (named && (h.keyName() == null || h.keyName().isBlank())) {
            refuse("인증 키를 싣는 parameter·header 이름이 비었습니다.");
        }
        boolean keyInPath = keyIn == KeyPlacement.PATH;
        String afterOrigin = SourceKeyDestination.afterOrigin(h.url());
        if (keyInPath && !afterOrigin.contains(HttpSourceFetcher.KEY_MARK)) {
            refuse("인증 키를 주소 경로에 싣는 원천은 주소의 host 뒤에 " + HttpSourceFetcher.KEY_MARK + " 자리가 있어야 합니다.");
        }
        // host 안의 자리는 key 가 가는 곳을 key 로 바꾼다 — key 는 저장할 때의 주소로만 간다(DP-I9).
        String origin = h.url().substring(0, h.url().length() - afterOrigin.length());
        StringBuilder elsewhere = new StringBuilder(keyInPath ? origin : h.url());
        elsewhere.append('\n').append(h.body() == null ? "" : h.body());
        if (h.query() != null) h.query().values().forEach(v -> elsewhere.append('\n').append(v));
        if (h.headers() != null) h.headers().values().forEach(v -> elsewhere.append('\n').append(v));
        if (elsewhere.indexOf(HttpSourceFetcher.KEY_MARK) >= 0) {
            refuse(HttpSourceFetcher.KEY_MARK + " 자리는 인증 키를 주소 경로에 싣는 원천의 주소, host 뒤에만 둡니다.");
        }
        PagingKind kind = h.paging() == null || h.paging().kind() == null ? PagingKind.NONE : h.paging().kind();
        boolean pagesByParam = kind != PagingKind.NONE && kind != PagingKind.RANGE;
        if (pagesByParam && (h.paging().param() == null || h.paging().param().isBlank())) {
            refuse("쪽 넘김 parameter 이름이 비었습니다.");
        }
        if (kind == PagingKind.RANGE && (!afterOrigin.contains(HttpSourceFetcher.RANGE_START_MARK)
                || !afterOrigin.contains(HttpSourceFetcher.RANGE_END_MARK))) {
            refuse("범위 쪽 넘김은 주소의 host 뒤에 " + HttpSourceFetcher.RANGE_START_MARK + "·" + HttpSourceFetcher.RANGE_END_MARK
                    + " 자리가 있어야 합니다.");
        }
        if (kind == PagingKind.RANGE && h.paging().size() == null) refuse("범위 쪽 넘김은 쪽 크기가 있어야 합니다.");
        if (kind == PagingKind.CURSOR && (h.paging().cursorPath() == null || h.paging().cursorPath().isBlank())) {
            refuse("CURSOR 쪽 넘김은 응답의 다음 cursor 경로가 있어야 합니다.");
        }
        if (h.paging() != null && h.paging().size() != null && h.paging().size() < 1) refuse("쪽 크기는 1 이상이어야 합니다.");
        checkResponseFormat(h, kind);
        // 속도 제한과 부름 상한도 모두 유한하다(DP-I21).
        if (h.windowSeconds() != null ^ h.windowCalls() != null) {
            refuse("창 속도 제한은 창의 길이(windowSeconds)와 창 안의 부름 수(windowCalls)를 함께 정합니다.");
        }
        if (h.windowSeconds() != null && (h.windowSeconds() < 1 || h.windowSeconds() > MAX_WINDOW_SECONDS)) {
            refuse("창의 길이는 1초 이상 " + MAX_WINDOW_SECONDS + "초 이하여야 합니다.");
        }
        if (h.windowCalls() != null && (h.windowCalls() < 1 || h.windowCalls() > MAX_CALL_LIMIT)) {
            refuse("창 안의 부름 수는 1 이상 " + MAX_CALL_LIMIT + " 이하여야 합니다.");
        }
        if (h.callBudget() != null && (h.callBudget() < 1 || h.callBudget() > MAX_CALL_LIMIT)) {
            refuse("실행의 부름 상한은 1 이상 " + MAX_CALL_LIMIT + " 이하여야 합니다.");
        }
        checkResponseRules(h.responseRulesOrEmpty());
        try {
            RunVariables.check(h.url());
            RunVariables.check(h.body());
            if (h.query() != null) h.query().values().forEach(RunVariables::check);
            if (h.headers() != null) h.headers().values().forEach(RunVariables::check);
        } catch (IllegalArgumentException e) {
            refuse(e.getMessage());
        }
    }

    // 응답을 JSON 으로 바꿔 읽는 원천의 모양 — CSV 는 쪽을 넘기지 않고 레코드 경로도 없다(받은 줄이 곧 레코드).
    private static void checkResponseFormat(HttpSource h, PagingKind paging) {
        RecordFormat f = h.format();
        if (f == null) return;
        checkFormatOptions("응답 형식", f);
        if (f.kindOrJson() == FormatKind.CSV) {
            if (paging != PagingKind.NONE) refuse("CSV 응답은 쪽을 넘기지 않습니다 — 쪽 넘김을 빼세요.");
            if (h.recordsPath() != null && !h.recordsPath().isBlank()) refuse("CSV 응답에는 레코드 경로가 없습니다 — 받은 줄이 곧 레코드입니다.");
        }
        if (f.kindOrJson() == FormatKind.XML && (f.delimiter() != null || f.header() != null)) {
            refuse("구분자·머리줄은 CSV 에만 씁니다.");
        }
    }

    private static void checkFormatOptions(String who, RecordFormat f) {
        if (f.kindOrJson() != FormatKind.CSV && (f.delimiter() != null && !f.delimiter().isEmpty() || f.header() != null)) {
            refuse(who + ": 구분자·머리줄은 CSV 에만 씁니다.");
        }
        if (f.delimiter() != null && !f.delimiter().isEmpty() && !f.delimiter().equals("\\t") && f.delimiter().length() != 1) {
            refuse(who + ": CSV 구분자는 한 글자(탭은 \\t)여야 합니다.");
        }
        if (f.delimiter() != null && (f.delimiter().equals("\"") || f.delimiter().equals("\n") || f.delimiter().equals("\r"))) {
            refuse(who + ": CSV 구분자로 따옴표나 줄바꿈을 쓸 수 없습니다.");
        }
        for (String cs : new String[]{f.charset(), f.fallbackCharset()}) {
            if (cs != null && !cs.isBlank() && !RecordDecoder.knownCharset(cs)) refuse(who + ": 글자 집합 '" + cs + "' 을(를) 알 수 없습니다.");
        }
        if (f.archiveOrNone() != ArchiveKind.ZIP && f.archiveEntry() != null && !f.archiveEntry().isBlank()) {
            refuse(who + ": 읽을 파일 이름(archiveEntry)은 ZIP 에만 씁니다.");
        }
    }

    // 올린 파일 — 올릴 때 압축을 풀고 글자 집합을 읽어 UTF-8 글로 두므로, 정의에는 그 글을 레코드로 읽는 방법만 적는다.
    private void checkFile(Long id, Stream s) {
        String who = "Stream " + s.table();
        StreamFile f = s.file();
        if (s.http() != null || s.statement() != null || s.constants() != null) refuse(who + ": 올린 파일을 읽는 Stream 에 다른 원천의 칸을 적을 수 없습니다.");
        // 파일은 저장한 Pipeline 에 올리므로 처음 저장은 파일 없이 한다 — 잇기 전의 실행은 실패로 끝난다.
        if (f == null) return;
        if (f.fileId() == null || f.fileId().isBlank()) refuse(who + ": 연결한 파일의 id 가 비었습니다.");
        if (id == null) refuse(who + ": 올린 파일은 저장한 Pipeline 에 올립니다 — Pipeline 을 먼저 저장한 뒤 파일을 올려 연결하세요.");
        if (files == null || files.meta(id, f.fileId()) == null) {
            refuse(who + ": 연결한 파일(" + f.fileId() + ")이 이 Pipeline 에 없습니다 — 파일을 올린 뒤 그 파일을 연결하세요.");
        }
        RecordFormat format = f.format();
        if (format != null) {
            checkFormatOptions(who + " 의 파일 형식", format);
            if (format.archive() != null && format.archive() != ArchiveKind.NONE || notBlank(format.charset())
                    || notBlank(format.fallbackCharset()) || notBlank(format.archiveEntry())) {
                refuse(who + ": 압축과 글자 집합은 파일을 올릴 때 정합니다 — 형식에는 쓰지 않습니다.");
            }
        }
        FormatKind kind = format == null ? FormatKind.JSON : format.kindOrJson();
        if (kind == FormatKind.XML && !notBlank(f.recordsPath())) refuse(who + ": XML 파일은 레코드가 되는 원소의 경로(recordsPath)가 있어야 합니다.");
        if (kind == FormatKind.CSV && notBlank(f.recordsPath())) refuse(who + ": CSV 파일에는 레코드 경로가 없습니다 — 줄이 곧 레코드입니다.");
    }

    // 값 표 — 정의 안에 적는 글이라 카드에 통째로 보이고 사람이 읽고 승인한다. 줄 수가 한도다.
    private static void checkConstants(Stream s) {
        String who = "Stream " + s.table();
        ConstantTable t = s.constants();
        if (t == null || t.columnsOrEmpty().isEmpty()) refuse(who + ": 값 표의 칸 이름이 없습니다.");
        if (s.http() != null || s.statement() != null || s.file() != null) refuse(who + ": 값 표를 읽는 Stream 에 다른 원천의 칸을 적을 수 없습니다.");
        Set<String> seen = new HashSet<>();
        for (String c : t.columnsOrEmpty()) {
            if (c == null || c.isBlank()) refuse(who + ": 값 표의 칸 이름이 비었습니다.");
            if (c.contains(".")) refuse(who + ": 값 표의 칸 이름 '" + c + "' 에 점을 쓸 수 없습니다 — 점은 경로의 마디입니다.");
            if (!seen.add(c)) refuse(who + ": 값 표의 칸 이름 '" + c + "' 이(가) 두 번 있습니다.");
        }
        if (t.rowsOrEmpty().isEmpty()) refuse(who + ": 값 표에 줄이 없습니다 — 비어 있으면 통째로 덮어쓰는 테이블이 비게 됩니다.");
        if (t.rowsOrEmpty().size() > CONSTANT_MAX_ROWS) {
            refuse(who + ": 값 표는 " + CONSTANT_MAX_ROWS + "줄까지입니다 — 더 큰 표는 파일로 올리세요.");
        }
        int at = 0;
        for (List<String> row : t.rowsOrEmpty()) {
            at++;
            if (row == null || row.size() != t.columnsOrEmpty().size()) {
                refuse(who + ": 값 표의 " + at + "번째 줄의 값 수가 칸 수(" + t.columnsOrEmpty().size() + ")와 다릅니다.");
            }
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /**
     * 사람이 파일을 올린다 — 압축(ZIP 안의 한 파일·gzip)을 풀고 글자 집합을 읽어 UTF-8 글로 둔다. 바이너리는 두지 않는다.
     * 올린 파일은 바뀌지 않고, 정의가 그 id 로 연결할 때 비로소 도는 정의가 된다(저장이 곧 승인).
     *
     * @param entry   ZIP 안에서 읽을 파일 — 파일이 하나뿐이면 비워도 된다
     * @param charset 비우면 UTF-8, 읽을 수 없으면 {@code fallbackCharset}
     */
    @Transactional
    public PipelineFileStore.Meta uploadFile(String userId, Long id, String filename, byte[] bytes, String entry,
                                             String charset, String fallbackCharset) {
        find(id);
        String name = filename == null || filename.isBlank() ? "file" : cutName(filename);
        String result = "uploaded";
        try {
            if (bytes == null || bytes.length == 0) refuse("올린 파일이 비었습니다.");
            if (bytes.length > fileMaxBytes) refuse("올린 파일이 상한(" + fileMaxBytes / (1024 * 1024) + "MB)을 넘습니다.");
            for (String cs : new String[]{charset, fallbackCharset}) {
                if (notBlank(cs) && !RecordDecoder.knownCharset(cs)) refuse("글자 집합 '" + cs + "' 을(를) 알 수 없습니다.");
            }
            ArchiveKind archive = bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4 ? ArchiveKind.ZIP
                    : bytes.length >= 2 && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B ? ArchiveKind.GZIP
                    : ArchiveKind.NONE;
            String text;
            try {
                text = RecordDecoder.text(RecordDecoder.unpack(bytes, archive, entry, fileMaxBytes), charset, fallbackCharset);
            } catch (PipelineRunFailure e) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
            }
            if (text.isBlank()) refuse("올린 파일에 글이 없습니다.");
            PipelineFileStore.Meta meta = files.write(id, name, text, userId);
            if (audit != null) {
                audit.recordAs(userId, "pipeline.file.upload", "pipeline=" + id + " file=" + meta.fileId(), true, null,
                        "name=" + name + " bytes=" + meta.bytes() + " sha256=" + meta.sha256());
            }
            return meta;
        } catch (BusinessException e) {
            if (audit != null) {
                audit.recordAs(userId, "pipeline.file.upload", "pipeline=" + id, false, e.getMessage(), "name=" + name);
            }
            throw e;
        }
    }

    private static String cutName(String filename) {
        String base = filename.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        return base.length() > 200 ? base.substring(0, 200) : base;
    }

    private static final int RESPONSE_RULES_MAX = 20;
    private static final int RESPONSE_REASON_MAX = 200;

    private static void checkResponseRules(List<ResponseRule> rules) {
        if (rules.size() > RESPONSE_RULES_MAX) refuse("응답 규칙은 " + RESPONSE_RULES_MAX + "줄까지 적을 수 있습니다.");
        int line = 0;
        for (ResponseRule r : rules) {
            line++;
            String who = "응답 규칙 " + line + "줄";
            if (r == null || r.path() == null || r.path().isBlank()) refuse(who + ": 읽을 응답 경로가 비었습니다.");
            if (r.valuesOrEmpty().isEmpty() || r.valuesOrEmpty().stream().anyMatch(v -> v == null || v.isBlank())) {
                refuse(who + ": 맞출 값이 없거나 빈 값이 있습니다.");
            }
            if (r.action() == null) refuse(who + ": 한다(RETRY·EMPTY·END·FAIL)를 정하세요.");
            if (r.action() == ResponseAction.EMPTY && r.page() == RulePage.LATER) {
                refuse(who + ": 빈 조각(EMPTY)은 첫 쪽에서만 맞습니다 — 쪽 넘김의 끝이면 END 로 적으세요.");
            }
            if (r.reason() != null && r.reason().length() > RESPONSE_REASON_MAX) {
                refuse(who + ": 이유는 " + RESPONSE_REASON_MAX + "자를 넘을 수 없습니다.");
            }
            if (r.reason() != null && r.reason().contains("${")) refuse(who + ": 이유에는 자리 표시를 쓰지 않습니다.");
        }
    }

    private void checkDb(PipelineDefinition def) {
        PipelineDefinition.DbSourceRead d = def.db();
        if (d == null || d.dbSourceId() == null) refuse("DB 원천의 DB Source 를 정하세요.");
        DbSource source = dbSources.findById(d.dbSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT, "DB 원천의 DB Source 가 없습니다."));
        for (Stream s : def.streamsOrEmpty()) {
            String statement = PipelineStreams.statement(def, s);
            if (statement == null || statement.isBlank()) refuse("Stream " + s.table() + ": DB 원천의 문장이 비었습니다.");
            try {
                RunVariables.check(statement);
            } catch (IllegalArgumentException e) {
                refuse(e.getMessage());
            }
            SqlReadOnlyGuard.Verdict verdict = gateway.verdictFor(statement.replaceAll("\\$\\{[^}]*}", "NULL"), source);
            if (!verdict.passed()) refuse("Stream " + s.table() + ": DB 원천의 문장이 읽기 전용이 아닙니다: " + verdict.reason());
        }
    }

    private static void name(String what, String value, int max) {
        if (value == null || !NAME.matcher(value).matches()) {
            refuse(what + " 이름 '" + value + "' 은(는) 영문 소문자로 시작하고 영문 소문자·숫자·밑줄만 써야 합니다.");
        }
        if (value.length() > max) refuse(what + " 이름 '" + value + "' 은(는) " + max + "자를 넘을 수 없습니다.");
    }

    private static void refuse(String reason) {
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }

    private static BusinessException alreadyRunning() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Pipeline 의 실행이 이미 기다리거나 도는 중입니다.");
    }

    // Operator 를 비우면 저장한 사람이다(DP-I22).
    private static PipelineSaveRequest withOperator(PipelineSaveRequest r, String userId) {
        String operator = r.operatorUserId() != null ? r.operatorUserId() : userId;
        return new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(),
                r.scheduleCron(), r.enabled(), r.definition(), r.sourceKey(), r.upstreamPipelineId(), operator,
                r.notification(), r.freshnessMinutes());
    }

    // 이름은 소문자로 맞춰 둔다 — 대상 dialect 가 접는 쪽으로 다시 바꾼다.
    private static PipelineSaveRequest normalized(PipelineSaveRequest r) {
        if (r == null) refuse("저장할 정의가 없습니다.");
        PipelineDefinition d = r.definition();
        boolean db = r.sourceKind() == PipelineSourceKind.DB;
        if (d != null) {
            List<Stream> streams = d.streamsOrEmpty().stream().map(s -> stream(s, db)).toList();
            d = new PipelineDefinition(d.http(), d.db(), streams);
        }
        PipelineNotification n = r.notification();
        if (n != null) {
            n = new PipelineNotification(n.universeId(), blankToNull(n.recipient()) == null ? null : n.recipient().strip(),
                    n.onFailure(), n.afterFailures(), n.onStale());
        }
        return new PipelineSaveRequest(r.name() == null ? null : r.name().trim(), r.sourceKind(), r.targetDbSourceId(),
                lower(r.targetSchema()), blankToNull(r.scheduleCron()),
                r.enabled(), d, r.sourceKey(), r.upstreamPipelineId(), blankToNull(r.operatorUserId()), n,
                r.freshnessMinutes());
    }

    private static Stream stream(Stream s, boolean db) {
        StreamHttp http = s.http();
        return new Stream(lower(s.table()), s.syncMode(), http, blankToNull(s.statement()), columns(s.columnsOrEmpty(), db),
                s.keyColumnsOrEmpty().isEmpty() ? null : s.keyColumnsOrEmpty().stream().map(PipelineService::lower).toList(),
                lower(s.cursorColumn()), blankToNull(s.cursorInitial()), lower(s.dateColumn()), s.schemaChangePolicy(),
                s.quarantineMaxCount(), s.quarantineMaxPercent(), s.rowDropLimitPercent(),
                s.childrenOrEmpty().isEmpty() ? null : children(s.childrenOrEmpty(), db),
                slicing(s.slicing()), s.adopts() ? Boolean.TRUE : null, blankToNull(s.rowFilter()),
                s.readsBlankTextAsNull() ? Boolean.TRUE : null, alsoSlicing(s.alsoSlicing()), s.file(), s.constants(),
                recordSteps(s.recordSteps(), db));
    }

    // 단계가 더하는 field 의 이름은 칸 이름처럼 DB 원천에서 소문자로 읽힌다 — 읽는 식의 경로와 같게 둔다. 다른 Stream 은 table 이름이다.
    private static List<RecordStep> recordSteps(List<RecordStep> steps, boolean db) {
        if (steps == null || steps.isEmpty()) return null;
        return steps.stream().map(st -> st == null ? null : new RecordStep(st.kind(),
                st.key() == null || st.key().isEmpty() ? null : st.key().stream().map(PipelineService::blankToNull).toList(),
                st.order() == null || st.order().isEmpty() ? null : st.order().stream()
                        .map(o -> new OrderItem(blankToNull(o.expression()), Boolean.TRUE.equals(o.descending()) ? Boolean.TRUE : null))
                        .toList(),
                fieldNameOf(st.name(), db), named(st.group(), db),
                st.aggregates() == null || st.aggregates().isEmpty() ? null : st.aggregates().stream()
                        .map(a -> new StepAggregate(a.function(), blankToNull(a.expression()), fieldNameOf(a.name(), db))).toList(),
                blankToNull(st.condition()), lower(st.other()), st.join(), named(st.fields(), db))).toList();
    }

    private static List<NamedExpression> named(List<NamedExpression> list, boolean db) {
        return list == null || list.isEmpty() ? null : list.stream()
                .map(n -> new NamedExpression(fieldNameOf(n.name(), db), blankToNull(n.expression()))).toList();
    }

    private static String fieldNameOf(String name, boolean db) {
        String b = blankToNull(name);
        return b == null ? null : db ? b.trim().toLowerCase(Locale.ROOT) : b.trim();
    }

    // 올린 파일의 이름·크기·sha256 은 사람이 적은 것이 아니라 올라온 파일의 것이다 — 카드와 저장본이 그것을 보인다.
    private PipelineSaveRequest withFileFacts(PipelineSaveRequest r, Long pipelineId) {
        PipelineDefinition d = r.definition();
        if (r.sourceKind() != PipelineSourceKind.FILE || d == null || files == null) return r;
        List<Stream> streams = new ArrayList<>();
        for (Stream s : d.streamsOrEmpty()) {
            StreamFile f = s.file();
            PipelineFileStore.Meta meta = f == null ? null : files.meta(pipelineId, f.fileId());
            streams.add(meta == null ? s : s.withFile(new StreamFile(f.fileId(), meta.name(), meta.bytes(), meta.sha256(),
                    f.format(), blankToNull(f.recordsPath()))));
        }
        return new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(), r.scheduleCron(),
                r.enabled(), new PipelineDefinition(d.http(), d.db(), streams), r.sourceKey(), r.upstreamPipelineId(),
                r.operatorUserId(), r.notification(), r.freshnessMinutes());
    }

    private static Slicing slicing(Slicing s) {
        if (s == null || s.kind() == null) return null;
        ValuesFrom from = s.valuesFrom();
        String name = blankToNull(lower(s.name()));
        Boolean first = s.stopsAtFirstWithRecords() ? Boolean.TRUE : null;
        if (from == null) return new Slicing(s.kind(), s.days(), s.bounds(), s.values(), null, name, first);
        return new Slicing(s.kind(), s.days(), s.bounds(), s.values(),
                new ValuesFrom(lower(from.stream()), blankToNull(lower(from.column())), lowered(from.columns()),
                        from.aggregates() == null || from.aggregates().isEmpty() ? null
                                : from.aggregates().stream().map(a -> new Aggregate(a.function(), lower(a.column()),
                                lower(a.name()))).toList(), lowered(from.filled())), name, first);
    }

    private static List<Slicing> alsoSlicing(List<Slicing> also) {
        if (also == null) return null;
        List<Slicing> out = also.stream().map(PipelineService::slicing).filter(Objects::nonNull).toList();
        return out.isEmpty() ? null : out;
    }

    private static List<String> lowered(List<String> names) {
        return names == null || names.isEmpty() ? null : names.stream().map(PipelineService::lower).toList();
    }

    private static List<Child> children(List<Child> children, boolean db) {
        return children.stream().map(c -> new Child(blankToNull(c.path()), lower(c.table()),
                columns(c.columnsOrEmpty(), db), c.childrenOrEmpty().isEmpty() ? null : children(c.childrenOrEmpty(), db),
                c.unpivot() == null ? null : c.unpivot().stream().map(i -> new UnpivotItem(i.name(),
                        db ? lower(i.path()) : blankToNull(i.path()))).toList(),
                c.explode() == null ? null : new Explode(db ? lower(c.explode().path()) : blankToNull(c.explode().path()),
                        c.explode().separator()),
                blankToNull(c.rowFilter()), c.distinctRows() ? Boolean.TRUE : null))
                .toList();
    }

    private static List<Column> columns(List<Column> columns, boolean db) {
        return columns.stream().map(c -> new Column(lower(c.name()), c.type(), c.length(), c.precision(), c.scale(),
                db ? lower(c.path()) : blankToNull(c.path()), blankToNull(c.format()),
                c.handling() == ColumnHandling.LOAD ? null : c.handling(), blankToNull(c.encryptionKeyName()),
                c.handling() == ColumnHandling.ENCRYPTED ? c.gatewayDbSourceId() : null,
                blankToNull(c.expression()), c.overflow() == NumberOverflow.QUARANTINE ? null : c.overflow(),
                c.overflowFloor())).toList();
    }

    private static String lower(String s) {
        String b = blankToNull(s);
        return b == null ? null : b.trim().toLowerCase(Locale.ROOT);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    // ===== 모습 =====

    private Pipeline find(Long id) {
        return pipelines.findById(id).orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private PipelineRun runOf(Long id, Long runId) {
        return runs.findById(runId).filter(r -> r.getPipelineId().equals(id))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private Map<Long, List<PipelineRunStream>> streamsOf(List<PipelineRun> rows) {
        if (rows.isEmpty()) return Map.of();
        return runStreams.findByPipelineRunIdIn(rows.stream().map(PipelineRun::getPipelineRunId).toList()).stream()
                .sorted(Comparator.comparing(PipelineRunStream::getPipelineRunStreamId))
                .collect(Collectors.groupingBy(PipelineRunStream::getPipelineRunId));
    }

    private PipelineView view(Pipeline p, PipelineRun last, Map<Long, String> labels, Map<Long, String> names,
                              PipelineDefinition def, List<PipelineView.RunView> recent,
                              List<PipelineView.ObjectView> made, List<PipelineView.StreamView> streams) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime next = null;
        if (p.isEnabled() && p.getScheduleCron() != null && p.getUpstreamPipelineId() == null) {
            next = PipelineScheduler.nextPoint(p.getScheduleCron(), now, ZoneId.systemDefault());
        }
        PipelineDefinition shown = streams == null ? null : def;
        PipelineRun current = p.getRunningRunId() == null ? null : runs.findById(p.getRunningRunId()).orElse(null);
        String state;
        if (current != null && current.getState().occupies()) state = current.getState().name();
        else if (!p.isEnabled()) state = "OFF";
        else state = last == null ? null : last.getState().name();
        PipelineRun success = runs.findFirstByPipelineIdAndStateOrderByPipelineRunIdDesc(p.getPipelineId(),
                PipelineRunState.SUCCEEDED).orElse(null);
        Long since = success == null || success.getEndedAt() == null ? null
                : Duration.between(success.getEndedAt(), now).toMinutes();
        // 한 번도 SUCCEEDED 가 없으면 정의를 저장한 때부터 센다.
        boolean stale = p.getFreshnessMinutes() != null
                && (since == null ? p.getSavedAt() != null
                && Duration.between(p.getSavedAt(), now).toMinutes() > p.getFreshnessMinutes()
                : since > p.getFreshnessMinutes());
        PipelineNotification notification = p.getNotifyRecipient() == null ? null : new PipelineNotification(
                p.getNotifyUniverseId(), p.getNotifyRecipient(), p.getNotifyOnFailure(), p.getNotifyAfterFailures(),
                p.getNotifyOnStale());
        return new PipelineView(p.getPipelineId(), p.getName(), p.getSourceKind(), p.getTargetDbSourceId(),
                labels.get(p.getTargetDbSourceId()), p.getTargetSchema(), p.getScheduleCron(), p.isEnabled(),
                p.hasSourceKey(), p.getSavedBy(), at(p.getSavedAt()), at(next), p.getSkippedCount(),
                p.getRunningRunId() != null, last == null ? null : runView(last, List.of()), shown, recent, made, streams,
                state, p.getUpstreamPipelineId(),
                p.getUpstreamPipelineId() == null ? null : names.get(p.getUpstreamPipelineId()), p.operator(),
                notification, p.getFreshnessMinutes(), since, stale, p.getDefinitionRevision());
    }

    private PipelineView.StreamView streamView(Pipeline p, Stream s, List<PipelineObject> made) {
        int notLoaded = 0;
        int encrypted = 0;
        for (Column c : s.columnsOrEmpty()) {
            if (c.handlingOrLoad() == ColumnHandling.NOT_LOADED) notLoaded++;
            if (c.handlingOrLoad() == ColumnHandling.ENCRYPTED) encrypted++;
        }
        ShapeChanges shape = store.readShape(p.getPipelineId(), s.table());
        List<String> added = SourceShape.stillAdded(s, p.getSourceKind() == PipelineSourceKind.DB, shape.addedOrEmpty());
        List<OffsetDateTime> generations = made.stream()
                .filter(o -> o.getSetAsideAt() != null && o.getObjectName() != null
                        && o.getObjectName().matches(Pattern.quote(s.table() + PipelineLoader.GENERATION_SUFFIX) + "\\d"))
                .map(PipelineObject::getSetAsideAt).sorted(Comparator.reverseOrder()).map(PipelineService::at).toList();
        String cursor = s.syncModeOrDefault().keepsCursor(s.hasCursor())
                ? cursors.read(p.getPipelineId(), s.table()).orElse(null) : null;
        return new PipelineView.StreamView(s.table(), s.syncModeOrDefault(), s.keyColumnsOrEmpty(), s.cursorColumn(),
                s.columnsOrEmpty().size(), notLoaded, encrypted, cursor, added, shape.widenedOrEmpty(), generations,
                s.adopts());
    }

    private static PipelineView.RunView runView(PipelineRun r, List<PipelineRunStream> streams) {
        return new PipelineView.RunView(r.getPipelineRunId(), r.getTrigger(), r.getReplayOfRunId(), r.getState(),
                r.getRunDate().toString(), r.getStartedBy(), at(r.getStartedAt()), at(r.getEndedAt()), r.getRowsLoaded(),
                r.getFailureReason(), r.isRawKept() && !r.getState().occupies(),
                streams.stream().map(PipelineService::streamRunView).toList(), r.getUpstreamRunId(), r.getTargetStream(),
                r.getPeriodFrom(), r.getPeriodTo(), r.getRowsFetched(), r.getRowsQuarantined(), r.getRowsFiltered(), r.getRowsRounded(), r.getRowsNulled(), r.getSlicesEmpty(), r.getErrorId());
    }

    private static PipelineView.StreamRunView streamRunView(PipelineRunStream s) {
        return new PipelineView.StreamRunView(s.getStreamTable(), s.getState(), s.getRawPages(), s.getRowsFetched(),
                s.getRowsLoaded(), s.getRowsQuarantined(), s.getRowsFiltered(), s.getRowsRounded(), s.getRowsNulled(), s.getSlicesEmpty(), s.getCursorValue(), s.getFailureReason(), at(s.getStartedAt()),
                at(s.getEndedAt()), s.getErrorId());
    }

    private static PipelineView.ObjectView objectView(PipelineObject o, Map<Long, String> labels) {
        return new PipelineView.ObjectView(o.getPipelineObjectId(), o.getPipelineId(), o.getPipelineName(),
                o.getDbSourceId(), labels.get(o.getDbSourceId()), o.getKind(), o.getSchemaName(), o.getObjectName(),
                at(o.getCreatedAt()), o.getStreamTable(), at(o.getSetAsideAt()), o.getPresent(), o.getRowCount(),
                at(o.getCheckedAt()), at(o.getLastLoadAt()));
    }

    private static OffsetDateTime at(LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }
}
