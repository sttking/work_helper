package com.daquv.quvi.service.document;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.util.Utf8Text;

import lombok.extern.slf4j.Slf4j;

/**
 * Document Query 의 등록·수정·거두기와 저장 전 시험 실행.
 *
 * <p>문장은 Semantic Layer version 위에 있다 — 쓰기는 살아 있는 Branch 에만 가고, active main 에 오면 화면이 Branch 를 파서 다시
 * 보낸다. 문서는 version 들이 함께 쓰므로 Branch 의 쓰기는 문서를 세우거나 은퇴시키지 않는다. main 에 오른 뒤의 정합이 한다.
 *
 * <p>화면은 문장을 행 id 가 아니라 ref 로 짚는다 — 행 id 는 version 마다 다르다.
 *
 * <p>계약 확인은 저장 전에 Operator 권한으로 감싼 문장을 실제로 돌려서 한다. 안 열리거나 계약 컬럼이 없거나 Document Key 가
 * 겹치면 등록이 서지 않는다 — 그 등록은 동작하지 않기 때문이다. 경고(행 권한·질의 표면)는 막지 않는다. Masking 이 걸린 컬럼을 읽는 문장은
 * 막는다 — 문서 텍스트는 가리지 않는다.
 */
@Slf4j
@Service
public class DocumentQueryService {

    /** 미리보기에 렌더해 보일 앞 문서 수. */
    private static final int SAMPLE_DOCUMENTS = 3;
    /** 계약 판정에 읽는 행 수 — 헤더만 있으면 되지만 0행이어도 헤더는 온다. */
    private static final int SAMPLE_ROWS = 20;
    // 컬럼 폭은 UTF-8 바이트다 — Oracle 은 VARCHAR2(n) 을 바이트로 재서 글자 수로 재면 한글 이름·설명이 저장 때 떨어진다.
    private static final int MAX_NAME = 200;
    private static final int MAX_DESCRIPTION = 4000;

    private final DocumentQueryRepository queryRepository;
    private final DocumentSet documentSet;
    private final DocumentEntries entries;
    private final DocumentVersions versions;
    private final VersionWriteGuard versionWriteGuard;
    private final UniverseSourceRepository universeSourceRepository;
    private final UniverseService universeService;
    private final TextStoreService textStoreService;
    private final DesignatedOperator designatedOperator;
    private final DocumentQueryReader reader;
    private final DocumentQueryWarnings warnings;
    private final DocumentMaskingGuard maskingGuard;
    private final DocumentReconcileService reconcileService;
    private final PlatformTransactionManager transactionManager;
    private final int maxDocs;

    // 상한은 생성자로 받는다 — 필드 주입이면 손으로 만든 인스턴스가 0 을 들고, 0 상한은 시험 실행을 읽기 실패로 조용히 바꾼다.
    public DocumentQueryService(DocumentQueryRepository queryRepository, DocumentSet documentSet,
                                DocumentEntries entries, DocumentVersions versions,
                                VersionWriteGuard versionWriteGuard, UniverseSourceRepository universeSourceRepository,
                                UniverseService universeService, TextStoreService textStoreService,
                                DesignatedOperator designatedOperator, DocumentQueryReader reader,
                                DocumentQueryWarnings warnings, DocumentMaskingGuard maskingGuard,
                                DocumentReconcileService reconcileService,
                                PlatformTransactionManager transactionManager,
                                @Value("${quvi.document.query.max-docs:5000}") int maxDocs) {
        if (maxDocs < 1) {
            throw new IllegalArgumentException("quvi.document.query.max-docs 는 1 이상이어야 합니다");
        }
        this.queryRepository = queryRepository;
        this.documentSet = documentSet;
        this.entries = entries;
        this.versions = versions;
        this.versionWriteGuard = versionWriteGuard;
        this.universeSourceRepository = universeSourceRepository;
        this.universeService = universeService;
        this.textStoreService = textStoreService;
        this.designatedOperator = designatedOperator;
        this.reader = reader;
        this.warnings = warnings;
        this.maskingGuard = maskingGuard;
        this.reconcileService = reconcileService;
        this.transactionManager = transactionManager;
        this.maxDocs = maxDocs;
    }

    public List<DocumentQueryDtos.View> list(Long universeId, Long versionId) {
        Long version = versions.resolve(universeId, versionId);
        if (version == null) {
            return List.of();
        }
        List<DocumentQueryDtos.View> views = new ArrayList<>();
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(version)) {
            if (Objects.equals(query.getUniverseId(), universeId)) {
                views.add(view(query, null));
            }
        }
        return views;
    }

    public DocumentQueryDtos.View get(Long universeId, Long versionId, Long ref) {
        DocumentQuery query = require(universeId, versionId, ref);
        return view(query, readSql(query));
    }

    /** 이 version 의 그 ref 문장 — 남의 범위·없는 ref 는 없는 것과 같다. versionId 가 null 이면 active main. */
    public DocumentQuery require(Long universeId, Long versionId, Long ref) {
        Long version = versions.resolve(universeId, versionId);
        return (version == null ? Optional.<DocumentQuery>empty() : queryRepository.findByVersionIdAndRef(version, ref))
                .filter(q -> Objects.equals(q.getUniverseId(), universeId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Document Query 가 없습니다: id=" + ref));
    }

    /** versionId 가 null 이면 active main 의 Masking·키 이름·경고로 판정한다. */
    public DocumentQueryDtos.Preview preview(Long universeId, Long versionId, DocumentQueryDtos.SaveRequest request,
                                             String currentUserId) {
        String sql = requireSql(request);
        DbSource connection = requireConnection(universeId, request.universeSourceId());
        // 등록이 거절할 문장은 시험 실행도 돌리지 않는다 — 문서 텍스트는 가리지 않아, 돌리면 앞 문서에 그 값이 그대로 보인다.
        Long version = versions.resolve(universeId, versionId);
        if (version != null) {
            maskingGuard.rejectIfReadsMaskedColumn(version, request.universeSourceId(), connection, sql);
            maskingGuard.rejectIfReadsKeyedColumn(version, request.universeSourceId(), connection, sql);
        }
        // body 의 Operator 는 보지 않는다 — 앞 문서가 누른 사람에게 보이므로, 남의 계정으로 돌리면 그 사람의 DB 권한을 빌려 읽는다.
        String operator = operatorOf(currentUserId, null, null, true);
        return run(version, request.universeSourceId(), connection, sql, operator, null).preview();
    }

    /**
     * 수정의 시험 실행 — 저장하지 않는다. {@link #preview} 와 달리 새 문장이 내지 않는 기존 문서 수({@code retiring})를 센다:
     * 화면은 그 수를 저장하려다 받지만, 확인 카드는 누르기 전에 보여야 한다. 빈 DB Source 는 지금 문장의 것이다.
     */
    public DocumentQueryDtos.Preview previewEdit(Long universeId, Long versionId, Long ref,
                                                 DocumentQueryDtos.SaveRequest request, String currentUserId) {
        DocumentQuery query = require(universeId, versionId, ref);
        String sql = requireSql(request);
        Long sourceId = request.universeSourceId() != null ? request.universeSourceId() : query.getUniverseSourceId();
        DbSource connection = requireConnection(universeId, sourceId);
        maskingGuard.rejectIfReadsMaskedColumn(query.getVersionId(), sourceId, connection, sql);
        maskingGuard.rejectIfReadsKeyedColumn(query.getVersionId(), sourceId, connection, sql);
        // preview 와 같은 까닭으로 누르는 사람의 권한으로만 돈다.
        String operator = operatorOf(currentUserId, null, null, true);
        return run(query.getVersionId(), sourceId, connection, sql, operator, query).preview();
    }

    public DocumentQueryDtos.SaveResult create(Long universeId, Long versionId, DocumentQueryDtos.SaveRequest request,
                                               String currentUserId) {
        return create(universeId, versionId, request, currentUserId, null);
    }

    private DocumentQueryDtos.SaveResult create(Long universeId, Long versionId, DocumentQueryDtos.SaveRequest request,
                                                String currentUserId, Probe probed) {
        Long version = writableVersion(universeId, versionId);
        String name = requireName(request);
        String description = requireDescription(request);
        String sql = requireSql(request);
        DbSource connection = requireConnection(universeId, request.universeSourceId());
        maskingGuard.rejectIfReadsMaskedColumn(version, request.universeSourceId(), connection, sql);
        maskingGuard.rejectIfReadsKeyedColumn(version, request.universeSourceId(), connection, sql);
        String operator = operatorOf(currentUserId, request.operatorUserId(), null, true);
        if (queryRepository.findByVersionIdAndName(version, name).isPresent()) {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                    "같은 이름의 Document Query 가 이미 있습니다: " + name);
        }
        Trial trial = trial(version, request.universeSourceId(), connection, sql, operator, null, probed);
        rejectDuplicateKeys(trial);

        DocumentQuery saved = tx().execute(status -> {
            versionWriteGuard.rejectIfNotWritable(version);
            DocumentQuery query = queryRepository.save(DocumentQuery.builder()
                    .universeId(universeId)
                    .versionId(version)
                    .ref(0L)
                    .universeSourceId(request.universeSourceId())
                    .name(name)
                    .description(description)
                    .operatorUserId(operator)
                    .keyColumns(DocumentQuery.formatKeyColumns(trial.contract().keyColumns()))
                    .hasUpdatedAt(trial.contract().hasUpdatedAt())
                    .build());
            // ref 는 처음 선 행의 id 다 — 시퀀스가 하나라 다른 문장의 ref 와 겹치지 않는다.
            query.setRef(query.getId());
            queryRepository.save(query);
            textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                    DocumentQueryReader.FIELD_SQL, sql);
            return query;
        });
        return new DocumentQueryDtos.SaveResult(true, view(saved, sql), trial.preview());
    }

    public DocumentQueryDtos.SaveResult update(Long universeId, Long versionId, Long ref,
                                               DocumentQueryDtos.SaveRequest request, String currentUserId) {
        return update(universeId, versionId, ref, request, currentUserId, null);
    }

    private DocumentQueryDtos.SaveResult update(Long universeId, Long versionId, Long ref,
                                                DocumentQueryDtos.SaveRequest request, String currentUserId,
                                                Probe probed) {
        Long version = writableVersion(universeId, versionId);
        DocumentQuery query = require(universeId, version, ref);
        String name = requireName(request);
        String description = requireDescription(request);
        String sql = requireSql(request);
        Long sourceId = request.universeSourceId() != null ? request.universeSourceId() : query.getUniverseSourceId();
        DbSource connection = requireConnection(universeId, sourceId);
        maskingGuard.rejectIfReadsMaskedColumn(version, sourceId, connection, sql);
        maskingGuard.rejectIfReadsKeyedColumn(version, sourceId, connection, sql);
        boolean rewrites = !sql.equals(readSql(query)) || !Objects.equals(sourceId, query.getUniverseSourceId());
        String operator = operatorOf(currentUserId, request.operatorUserId(), query, rewrites);
        queryRepository.findByVersionIdAndName(version, name)
                .filter(other -> !other.getId().equals(query.getId()))
                .ifPresent(other -> {
                    throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                            "같은 이름의 Document Query 가 이미 있습니다: " + name);
                });
        Trial trial = trial(version, sourceId, connection, sql, operator, query, probed);
        rejectDuplicateKeys(trial);

        // 키 구성은 문서 identity 의 모양이다 — 바뀌면 같은 문서가 다른 키 값을 받아 전부 은퇴하고 새로
        // 서며, 그 위의 항목이 문서를 잃는다.
        boolean keysChanged = !trial.contract().keyColumns().equals(query.keyColumnList());
        if (keysChanged && standingDocumentCount(query) > 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 문장에는 Document 가 서 있어 Document Key 구성을 바꿀 수 없습니다 (" + query.keyColumnList() + " → "
                            + trial.contract().keyColumns() + "). 바꾸려면 이 문장을 거두고 새로 등록하십시오.");
        }
        Integer retiring = trial.preview().retiring();
        if (retiring != null && retiring > 0 && !Boolean.TRUE.equals(request.confirmRetire())) {
            return new DocumentQueryDtos.SaveResult(false, view(query, readSql(query)), trial.preview());
        }

        tx().executeWithoutResult(status -> {
            versionWriteGuard.rejectIfNotWritable(version);
            DocumentQuery fresh = require(universeId, version, ref);
            fresh.setName(name);
            fresh.setDescription(description);
            fresh.setUniverseSourceId(sourceId);
            fresh.setOperatorUserId(operator);
            fresh.setKeyColumns(DocumentQuery.formatKeyColumns(trial.contract().keyColumns()));
            fresh.setHasUpdatedAt(trial.contract().hasUpdatedAt());
            queryRepository.save(fresh);
            textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(fresh.getId()),
                    DocumentQueryReader.FIELD_SQL, sql);
        });
        return new DocumentQueryDtos.SaveResult(true, view(require(universeId, version, ref), sql), trial.preview());
    }

    /**
     * 가져오기의 시험 실행 — 고객 DB 에 sample·열거·앞 문서 읽기를 낸다. 가져오기 트랜잭션이 열리기 전에 부른다: 안에서
     * 돌면 그 원격 지연 내내 quvi DB 연결과 가져오기가 이미 잡은 잠금이 붙들린다.
     *
     * @throws BusinessException 실행에 실패했거나 계약을 못 채웠을 때 — 호출자가 경고로 남긴다
     */
    public Probe probeForImport(Long universeId, DocumentQueryDtos.SaveRequest request, String currentUserId) {
        String sql = requireSql(request);
        DbSource connection = requireConnection(universeId, request.universeSourceId());
        return probe(request.universeSourceId(), connection, sql,
                operatorOf(currentUserId, request.operatorUserId(), null, true));
    }

    /**
     * 가져오기 — 이름으로 upsert 하되 등록과 <b>같은 시험 실행</b>을 지난다. 계약은 문장을 실행해야만 알 수
     * 있어서, 글자만 들이면 키 구성 스냅숏을 채울 수 없고 문서 identity 의 모양이 비게 된다.
     *
     * <p>은퇴가 따르는 수정도 받는다: 가져오기는 그 파일의 문장을 세우겠다는 사람의 결정이고, 규모는 결과에 실려 돌아간다.
     *
     * @param probe 같은 요청으로 {@link #probeForImport} 가 낸 것 — 여기서는 고객 DB 에 문장을 내지 않는다
     * @throws BusinessException 계약을 못 채웠거나 probe 가 저장할 문장·소스·Operator 와 다를 때 — 호출자가 경고로 남긴다
     */
    public DocumentQueryDtos.SaveResult importQuery(Long universeId, Long versionId,
                                                    DocumentQueryDtos.SaveRequest request, String currentUserId,
                                                    Probe probe) {
        Objects.requireNonNull(probe, "probe");
        DocumentQueryDtos.SaveRequest confirmed = new DocumentQueryDtos.SaveRequest(request.name(),
                request.description(), request.sql(), request.universeSourceId(), request.operatorUserId(), true);
        return queryRepository.findByVersionIdAndName(versionId, requireName(request))
                .map(existing -> update(universeId, versionId, existing.getRef(), confirmed, currentUserId, probe))
                .orElseGet(() -> create(universeId, versionId, confirmed, currentUserId, probe));
    }

    /** 이 version 에서 문장을 지운다. 그 문서는 이 지움이 main 에 오른 뒤 은퇴한다. */
    public DocumentQueryDtos.Deleted delete(Long universeId, Long versionId, Long ref) {
        Long version = writableVersion(universeId, versionId);
        DocumentQuery query = require(universeId, version, ref);
        int retiring = (int) standingDocumentCount(query);
        // 문서는 건드리지 않는다 — 다른 version 에는 같은 ref 의 문장이 아직 있을 수 있고, 은퇴는 active main 의 관측이 한다.
        tx().executeWithoutResult(status -> {
            versionWriteGuard.rejectIfNotWritable(version);
            textStoreService.deleteByEntity(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()));
            queryRepository.delete(query);
        });
        log.info("[document-query] 거둠 version={} ref={} name='{}' 은퇴 예정 문서={}",
                version, ref, query.getName(), retiring);
        return new DocumentQueryDtos.Deleted(ref, retiring);
    }

    // 앞선 판정일 뿐이다 — 시험 실행이 고객 DB 에 가 있는 동안 PR 이 열리거나 Branch 가 병합·닫힐 수 있어, 쓰는 트랜잭션이
    // rejectIfNotWritable 로 다시 판정한다.
    private Long writableVersion(Long universeId, Long versionId) {
        Long version = versions.resolve(universeId, versionId);
        if (version == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "이 Universe 에는 Semantic Layer version 이 없습니다.");
        }
        versionWriteGuard.checkWritable(version);
        return version;
    }

    private static void rejectDuplicateKeys(Trial trial) {
        int duplicates = trial.preview().duplicateKeys();
        if (duplicates > 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Document Key 가 여러 행에서 나옵니다(" + duplicates + "건) — Document 는 행 하나이고 Document Key 는 결과에서"
                            + " 유일해야 합니다. 이어지는 행은 각각 Document 로 두고 설명에서 [[이름]] 으로 서로 가리키십시오.");
        }
    }

    private record Trial(DocumentQueryContract contract, DocumentQueryDtos.Preview preview) {}

    /** 고객 DB 에서 돌린 시험 실행의 결과 — 판정 전. 이 소스·문장·Operator 의 저장에만 쓴다. */
    public record Probe(Long universeSourceId, String sql, String operator, DocumentQueryContract contract,
                        DocumentQueryReader.Enumeration enumeration, List<DocumentQueryDtos.Sample> samples) {}

    private Trial trial(Long versionId, Long universeSourceId, DbSource connection, String sql,
                        String operator, DocumentQuery existing, Probe probed) {
        if (probed == null) {
            return run(versionId, universeSourceId, connection, sql, operator, existing);
        }
        if (!Objects.equals(probed.universeSourceId(), universeSourceId) || !probed.sql().equals(sql)
                || !probed.operator().equals(operator)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "시험 실행이 저장할 문장·DB Source·Operator 와 다릅니다 — 등록하지 않습니다.");
        }
        return judge(versionId, connection, probed, existing);
    }

    /**
     * Operator 권한으로 감싼 문장을 돌려 계약·문서 수·앞 문서·경고를 모은다.
     *
     * @param existing 수정이면 그 문장 — 새 문장이 내지 않는 기존 문서 수를 센다
     */
    private Trial run(Long versionId, Long universeSourceId, DbSource connection, String sql,
                      String operator, DocumentQuery existing) {
        return judge(versionId, connection, probe(universeSourceId, connection, sql, operator), existing);
    }

    private Probe probe(Long universeSourceId, DbSource connection, String sql, String operator) {
        String rejection = designatedOperator.rejectionFor(operator);
        if (rejection != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, rejection);
        }
        DocumentQueryContract contract;
        DocumentQueryReader.Enumeration enumeration;
        try {
            DocumentQueryReader.Rows sample = reader.sample(connection, sql, operator, SAMPLE_ROWS);
            try {
                contract = DocumentQueryContract.of(sample.columns());
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
            }
            enumeration = reader.enumerate(connection, sql, operator, contract.keyColumns(),
                    contract.hasUpdatedAt(), maxDocs);
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "문장을 Operator(" + operator + ") 권한으로 실행하지 못했습니다 — 등록하지 않습니다: " + e.getMessage());
        }

        List<DocumentQueryDtos.Sample> samples = new ArrayList<>();
        for (DocumentQueryReader.Listed document : enumeration.documents()) {
            if (samples.size() >= SAMPLE_DOCUMENTS) {
                break;
            }
            samples.add(sample(connection, sql, operator, contract, document));
        }
        return new Probe(universeSourceId, sql, operator, contract, enumeration, samples);
    }

    /** 고객 DB 에 다시 가지 않는다 — 이 version 의 문서와 Semantic Layer 만 본다. */
    private Trial judge(Long versionId, DbSource connection, Probe probe, DocumentQuery existing) {
        DocumentQueryContract contract = probe.contract();
        DocumentQueryReader.Enumeration enumeration = probe.enumeration();
        int duplicates = 0;
        for (DocumentQueryReader.Listed document : enumeration.documents()) {
            if (document.rows() > 1) {
                duplicates++;
            }
        }

        Integer retiring = null;
        if (existing != null && !enumeration.truncated()) {
            Set<String> identities = new HashSet<>();
            for (DocumentQueryReader.Listed document : enumeration.documents()) {
                identities.add(DocumentKey.identityKey(existing.getRef(), document.key()));
            }
            int count = 0;
            for (Document document : documentSet.of(existing)) {
                if (!document.isRetired()
                        && !identities.contains(DocumentKey.parse(document.getSourceRef()).identityKey())) {
                    count++;
                }
            }
            retiring = count;
        }

        DocumentQueryDtos.Preview preview = new DocumentQueryDtos.Preview(contract.keyColumns(),
                contract.hasUpdatedAt(), contract.contextColumns(),
                enumeration.documents().size(), enumeration.truncated(), duplicates,
                enumeration.nullKeyRows(), probe.samples(),
                warnings.of(versionId, probe.universeSourceId(), connection, probe.sql(), contract), retiring);
        return new Trial(contract, preview);
    }

    private DocumentQueryDtos.Sample sample(DbSource connection, String sql, String operator,
                                            DocumentQueryContract contract, DocumentQueryReader.Listed document) {
        try {
            DocumentQueryReader.Rows rows = reader.document(connection, sql, operator, contract.keyColumns(),
                    new DocumentKey(0L, null, document.key()).literalValues());
            return new DocumentQueryDtos.Sample(document.key(),
                    DocumentRenderer.render(rows.columns(), rows.rows()), null);
        } catch (IOException e) {
            return new DocumentQueryDtos.Sample(document.key(), null, e.getMessage());
        }
    }

    /** 이 문장이 낸 문서 — 이 version 이 보는 항목으로. */
    public List<DocumentQueryDtos.DocumentView> documents(Long universeId, Long versionId, Long ref) {
        DocumentQuery query = require(universeId, versionId, ref);
        List<Document> documents = documentSet.of(query).stream()
                .sorted(Comparator.comparing(Document::getRetiredAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Document::getName))
                .toList();
        return entries.of(universeId, query.getVersionId(), documents).stream()
                .map(DocumentQueryService::documentView)
                .toList();
    }

    static DocumentQueryDtos.DocumentView documentView(DocumentEntries.Effective e) {
        Document d = e.document();
        return new DocumentQueryDtos.DocumentView(d.getDocumentId(), e.name(), e.description(), d.getName(),
                d.getDescription(), e.written() != null, e.drifted(),
                e.written() == null ? null : e.written().getWrittenBy(),
                d.isRetired() ? "RETIRED" : "STANDING", d.getRetiredReason(), d.getIndexState(), d.getIndexError(),
                d.getIndexFailureKind() == null ? null : d.getIndexFailureKind().name(), d.getNextAttemptAt(),
                d.getIndexFailedAt(), d.getIndexedAt(), d.getCheckedAt());
    }

    private DocumentQueryDtos.View view(DocumentQuery query, String sql) {
        long active = 0;
        long retired = 0;
        for (Document document : documentSet.of(query)) {
            if (document.isRetired()) {
                retired++;
            } else {
                active++;
            }
        }
        DocumentQuery observed = observedRow(query);
        return new DocumentQueryDtos.View(query.getRef(), query.getName(), query.getDescription(),
                query.getUniverseSourceId(), query.getOperatorUserId(), query.keyColumnList(),
                query.updatedAtPresent(), observed.getLastRunStatus(),
                observed.getLastRunMessage(), observed.getLastRunAt(), active, retired,
                query.getCreatedAt(), query.getUpdatedAt(), sql);
    }

    /** 실행 결과는 active main 의 행에 남는다 — Branch 의 행은 fork 때의 값을 들고 있다. */
    private DocumentQuery observedRow(DocumentQuery query) {
        return versions.activeMain(query.getUniverseId())
                .filter(main -> !main.equals(query.getVersionId()))
                .flatMap(main -> queryRepository.findByVersionIdAndRef(main, query.getRef()))
                .orElse(query);
    }

    private long standingDocumentCount(DocumentQuery query) {
        return reconcileService.documentsOf(query).stream().filter(d -> !d.isRetired()).count();
    }

    private String readSql(DocumentQuery query) {
        return textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL);
    }

    /** 소스는 지목한다 — 여럿 든 Universe 에서 유도하면 문장이 조용히 다른 DB 로 간다. */
    private DbSource requireConnection(Long universeId, Long universeSourceId) {
        if (universeSourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "문장이 나갈 DB Source 를 고르십시오.");
        }
        boolean bound = universeSourceRepository.findById(universeSourceId)
                .filter(binding -> Objects.equals(binding.getUniverseId(), universeId))
                .filter(binding -> binding.getSourceKind() == UniverseSourceKind.DB)
                .isPresent();
        if (!bound) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "이 Universe 의 DB Source 가 아닙니다: " + universeSourceId);
        }
        return universeService.dbConnectionForBinding(universeSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "DB Source 의 연결을 찾을 수 없습니다: " + universeSourceId));
    }

    /**
     * 문장을 쓰는 사람이 그 Operator 다 — Document 읽기는 access shaping 없이 Operator 의 권한으로 나가고 시험 실행의 앞
     * 문서는 쓰는 사람에게 보이므로, 남의 계정을 적을 수 있으면 등록이 그 사람의 DB 권한을 빌리는 길이 된다. 그래서
     * 요청이 적은 Operator 는 쓰는 사람 자신이거나 지금 Operator 를 되돌려 보낸 것일 때만 받는다. 비운 칸은 "내가 맡는다" 다.
     *
     * @param rewrites 문장이나 DB Source 가 바뀌는가 — 그러면 지금 Operator 가 아니라 쓰는 사람의 권한으로 돈다
     */
    private static String operatorOf(String writer, String requested, DocumentQuery existing, boolean rewrites) {
        String me = firstNonBlank(writer, null);
        String current = existing == null ? null : firstNonBlank(existing.getOperatorUserId(), null);
        String named = requested == null ? null : requested.strip();
        if (named != null && !named.isEmpty() && !named.equals(me) && !named.equals(current)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Operator 는 문장을 쓰는 사람 자신만 맡을 수 있습니다 — 다른 계정('" + named
                            + "')의 DB 권한으로 Document Query 를 돌리게 할 수 없습니다.");
        }
        String operator = rewrites || current == null || (named != null && (named.isEmpty() || named.equals(me)))
                ? me : current;
        if (operator == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Document Query 에는 Operator 가 필요합니다 — Document 읽기가 누구의 권한으로 나가는지 비워 두지 않습니다.");
        }
        return operator;
    }

    private static String requireName(DocumentQueryDtos.SaveRequest request) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Document Query 이름이 필요합니다.");
        }
        if (Utf8Text.exceedsBytes(name, MAX_NAME)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이름은 UTF-8 " + MAX_NAME + "바이트(한글 약 " + MAX_NAME / 3 + "자)까지입니다.");
        }
        return name;
    }

    /** 서술은 필수다 — 지식을 뽑는 쪽이 그 산문이 무슨 성격인지 알아야 한다. */
    private static String requireDescription(DocumentQueryDtos.SaveRequest request) {
        String description = request.description() == null ? "" : request.description().trim();
        if (description.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 문장이 내는 산문이 무슨 성격인지 설명이 필요합니다.");
        }
        return Utf8Text.truncateToBytes(description, MAX_DESCRIPTION);
    }

    private static String requireSql(DocumentQueryDtos.SaveRequest request) {
        String sql = request.sql() == null ? "" : request.sql().trim();
        if (sql.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Document Query SQL 이 비어 있습니다.");
        }
        // 끝의 세미콜론은 감싸기에서 문장을 끊는다.
        while (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).trim();
        }
        return sql;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return b == null || b.isBlank() ? null : b.trim();
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }
}
