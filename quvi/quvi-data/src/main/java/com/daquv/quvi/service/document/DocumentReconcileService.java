package com.daquv.quvi.service.document;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Document Query 를 끝까지 실행해 문서 집합을 맞춘다 — 새 Document Key 는 문서로 세우고, 연속 N회 보이지 않은 것은
 * 은퇴시킨다. 이 열거가 문서를 발견하는 유일한 길이다.
 *
 * <p><b>읽기 실패는 소멸이 아니다.</b> 끝까지 못 센 열거(실패·상한 초과)로는 아무것도 판정하지 않는다 — 못 센 것을 없는 것으로
 * 세면 일시 장애 한 번이 문서를 검색에서 뺀다.
 *
 * <p>고객 DB 왕복 동안 커넥션을 붙들지 않는다.
 */
@Slf4j
@Service
public class DocumentReconcileService {

    // 한 묶음이 한 transaction 이다 — JDBC batch(hibernate batch_size)와 sequence 할당 크기의 배수로 둔다.
    private static final int STAND_UP_CHUNK = 500;

    private final DocumentQueryRepository queryRepository;
    private final DocumentVersions versions;
    private final DocumentRepository documentRepository;
    private final DocumentEntryRepository entryRepository;
    private final DocumentQueryReader reader;
    private final DocumentQueryStatusService statusService;
    private final DocumentSet documentSet;

    /**
     * 한 번에 셀 문서 상한. 넘치면 <b>판정하지 않는다</b> — 끊긴 결과로 문서 집합을 맞추면 못 센 문서가 서지 못하고,
     * 이미 선 문서는 사라진 것으로 세어진다.
     */
    private final int maxDocs;

    /** 연속 몇 번 보이지 않아야 은퇴시키는가. */
    private final int goneThreshold;

    // 상한은 생성자로 받는다 — 필드 주입이면 손으로 만든 인스턴스가 0 을 들고, 0 상한은 읽기 실패로, 0 임계는 첫 부재 은퇴로
    // 조용히 바뀐다.
    public DocumentReconcileService(DocumentQueryRepository queryRepository, DocumentVersions versions,
                                    DocumentRepository documentRepository, DocumentEntryRepository entryRepository,
                                    DocumentQueryReader reader,
                                    DocumentQueryStatusService statusService, DocumentSet documentSet,
                                    @Value("${quvi.document.query.max-docs:5000}") int maxDocs,
                                    @Value("${quvi.document.retire.gone-threshold:3}") int goneThreshold) {
        if (maxDocs < 1 || goneThreshold < 1) {
            throw new IllegalArgumentException("quvi.document.query.max-docs·retire.gone-threshold 는 1 이상이어야 합니다");
        }
        this.queryRepository = queryRepository;
        this.versions = versions;
        this.documentRepository = documentRepository;
        this.entryRepository = entryRepository;
        this.reader = reader;
        this.statusService = statusService;
        this.documentSet = documentSet;
        this.maxDocs = maxDocs;
        this.goneThreshold = goneThreshold;
    }

    /**
     * @param failed         읽기 실패로 판정하지 않았다
     * @param sourceVersions {@link DocumentKey#identityKey()} → 이 열거가 본 변경 토큰. 토큰이 없는 문서는 빠져 있다
     */
    public record Reconciled(int documents, int stood, int retired, boolean failed, Map<String, String> sourceVersions) {

        static Reconciled failure() {
            return new Reconciled(0, 0, 0, true, Map.of());
        }
    }

    /**
     * active main 에 없는 문장의 문서를 은퇴시키고(거둠), 다시 main 에 오른 문장의 거둔 문서를 되세운다. 문장 행은 version
     * 마다 있으므로 "거뒀다" 는 것은 active main 에서 그 ref 가 사라졌다는 관측이다.
     *
     * @return 이번에 새로 은퇴한 문서 수
     */
    public int reconcileWithdrawals(Long universeId) {
        Long main = versions.activeMain(universeId).orElse(null);
        if (main == null) {
            return 0;
        }
        Set<Long> refs = new HashSet<>();
        for (DocumentQuery query : queryRepository.findByVersionIdOrderByNameAsc(main)) {
            refs.add(query.getRef());
        }
        int retired = 0;
        for (Document document : documentRepository.findByUniverseId(universeId)) {
            Long ref = DocumentSet.queryRefOf(document);
            boolean onMain = ref != null && refs.contains(ref);
            if (!onMain && !document.isRetired()) {
                document.retire(Document.RETIRED_UNDESIGNATED);
                documentRepository.save(document);
                retired++;
            } else if (onMain && document.isRetired()
                    && Document.RETIRED_UNDESIGNATED.equals(document.getRetiredReason())) {
                // 문장이 main 에 돌아왔다(revert·다시 merge) — 거둔 것은 사람의 결정이었고 그 결정이 되돌려졌다.
                document.reinstate();
                documentRepository.save(document);
            }
        }
        return retired;
    }

    public Reconciled reconcile(DocumentQuery query) {
        DocumentQueryReader.Enumeration enumeration;
        String statementStamp;
        try {
            DocumentQueryReader.Located at = reader.locate(query);
            enumeration = reader.enumerate(at, maxDocs);
            statementStamp = DocumentContentSource.statementStamp(at);
        } catch (IOException e) {
            fail(query, e.getMessage(), DocumentReadFailure.logSummary(e));
            return Reconciled.failure();
        } catch (RuntimeException e) {
            // 고객 DB 실패는 run 이 IOException 으로 감싸 온다 — 여기 닿는 것은 그 밖의 결함(locate 의 text_store·커넥션
            // 조회, NPE)이라 운영자가 고칠 읽기 실패가 아니다. 주기마다 되풀이되므로 stack 을 남겨야 진단된다. 원문은 내부
            // 문구라 문장 상태에는 정해진 문구와 오류 ID 만 싣고, 원문은 그 ID 가 찍힌 이 로그 줄에만 둔다.
            String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                    .orElseGet(AgentExceptions::newReferenceId);
            statusService.record(query.getId(), DocumentQuery.STATUS_FAILED,
                    "예기치 않은 오류로 실행하지 못했습니다 (오류 ID: " + errorId + ")");
            log.error("[document-query] 정합 중 예기치 않은 실패 [오류 ID: {}] — 문서 집합을 판정하지 않음 id={} name='{}'",
                    errorId, query.getId(), query.getName(), e);
            return Reconciled.failure();
        }
        if (enumeration.truncated()) {
            fail(query, "Document 가 상한(" + maxDocs + ")을 넘습니다 — 일부만 세면 못 센 Document 가 서지 못하고 선 Document 가"
                    + " 사라진 것으로 세어지므로 판정하지 않았습니다.", null);
            return Reconciled.failure();
        }

        Map<String, Document> standing = new HashMap<>();
        for (Document document : documentSet.of(query)) {
            standing.put(DocumentKey.parse(document.getSourceRef()).identityKey(), document);
        }

        int stood = 0;
        int unstood = 0;
        int retired = 0;
        Set<String> seen = new HashSet<>();
        // 열거가 이미 키마다 (행 수, 갱신시각 최댓값) 을 냈다 — 쓰기가 문서마다 고객 DB 에 다시 묻지 않도록 넘긴다.
        Map<String, String> sourceVersions = new HashMap<>();
        // 쥔 이름은 처음 새 키를 만날 때 한 번 읽는다 — 키마다 DB 에 물으면 상한 가까운 첫 정합이 키 수의 세 배만큼 왕복한다.
        TakenNames taken = null;
        List<StandUp> pending = new ArrayList<>();
        for (DocumentQueryReader.Listed listed : enumeration.documents()) {
            DocumentKey key = new DocumentKey(query.getUniverseId(), query.getRef(), listed.key());
            String identity = key.identityKey();
            seen.add(identity);
            String version = DocumentContentSource.versionOf(query, listed, statementStamp);
            if (version != null) {
                sourceVersions.put(identity, version);
            }
            Document existing = standing.get(identity);
            if (existing != null) {
                observePresence(existing);
                continue;
            }
            if (taken == null) {
                taken = new TakenNames(query.getUniverseId());
            }
            String name = freeName(query, key, taken::contains);
            if (name == null) {
                unstood++;
                continue;
            }
            taken.add(name);
            pending.add(new StandUp(key, name));
        }
        for (int from = 0; from < pending.size(); from += STAND_UP_CHUNK) {
            List<StandUp> chunk = pending.subList(from, Math.min(pending.size(), from + STAND_UP_CHUNK));
            int done = standUp(query, chunk);
            stood += done;
            unstood += chunk.size() - done;
        }
        for (Map.Entry<String, Document> entry : standing.entrySet()) {
            Document document = entry.getValue();
            if (!seen.contains(entry.getKey()) && !document.isRetired() && observeAbsence(document)) {
                retired++;
            }
        }

        long duplicates = enumeration.documents().stream().filter(listed -> listed.rows() > 1).count();
        String message = "Document " + enumeration.documents().size() + "건 · 새 Document " + stood + "건 · 은퇴 " + retired + "건"
                + (enumeration.nullKeyRows() > 0 ? " · 키가 비어 건너뛴 행 " + enumeration.nullKeyRows() + "건" : "")
                + (duplicates > 0 ? " · 키가 겹쳐 읽지 못하는 Document " + duplicates + "건" : "")
                + (unstood > 0 ? " · 이름이 겹쳐 세우지 못한 Document " + unstood + "건" : "");
        statusService.record(query.getId(), unstood > 0 ? DocumentQuery.STATUS_FAILED : DocumentQuery.STATUS_SUCCESS,
                message);
        if (stood > 0 || retired > 0) {
            log.info("[document-query] 정합 id={} name='{}' {}", query.getId(), query.getName(), message);
        }
        return new Reconciled(enumeration.documents().size(), stood, retired, false, sourceVersions);
    }

    /** 이 문장이 낸 문서 전부 — 은퇴 포함. */
    public List<Document> documentsOf(DocumentQuery query) {
        return documentSet.of(query);
    }

    /** 은퇴한 문서는 되살리지 않는다 — 돌아온 문서도 다시 등록한 문장으로만 선다. */
    private void observePresence(Document document) {
        if (document.getGoneStreak() > 0 && !document.isRetired()) {
            document.clearGone();
            documentRepository.save(document);
        }
    }

    /** @return 이번 관측으로 실제 은퇴가 일어났으면 true */
    private boolean observeAbsence(Document document) {
        int streak = document.recordGone();
        if (streak >= goneThreshold) {
            document.retire(Document.RETIRED_SOURCE_GONE);
            documentRepository.save(document);
            log.info("[document-query] 문서 은퇴 documentId={} name='{}' streak={}/{}",
                    document.getDocumentId(), document.getName(), streak, goneThreshold);
            return true;
        }
        documentRepository.save(document);
        return false;
    }

    private record StandUp(DocumentKey key, String name) {
    }

    /** @return 쥔 이름을 피한 이름, 둘 다 쥐어져 있으면 null */
    private static String freeName(DocumentQuery query, DocumentKey key, Predicate<String> taken) {
        String name = DocumentNames.of(query.getName(), key);
        if (!taken.test(name)) {
            return name;
        }
        // 다른 좌표(은퇴한 문서 포함)가 같은 이름을 쥐고 있다 — 새 키를 버리지 않고 Document Key 의 지문으로 구별한다.
        name = DocumentNames.digested(query.getName(), key);
        if (!taken.test(name)) {
            return name;
        }
        log.warn("[document-query] 문서 이름이 이미 쓰여 세우지 못함 universeId={} name='{}'", query.getUniverseId(), name);
        return null;
    }

    /** @return 선 문서 수 */
    private int standUp(DocumentQuery query, List<StandUp> chunk) {
        List<Document> documents = new ArrayList<>(chunk.size());
        for (StandUp standUp : chunk) {
            documents.add(newDocument(query, standUp.key(), standUp.name()));
        }
        try {
            documentRepository.saveAll(documents);
            return documents.size();
        } catch (DataIntegrityViolationException e) {
            // 메모리 비교는 문자 그대로다 — 대소문자·악센트를 같게 보는 collation 의 DB 는 다른 두 이름을 같다고 보아 묶음
            // 전체를 거절한다. 그 묶음만 DB 의 비교로 하나씩 다시 세운다(거절된 묶음의 entity 는 id 를 받았으므로 새로 만든다).
            log.info("[document-query] 이름 유일 제약에 걸린 묶음을 하나씩 다시 세움 universeId={} size={}",
                    query.getUniverseId(), chunk.size());
            int stood = 0;
            for (StandUp standUp : chunk) {
                String name = freeName(query, standUp.key(), n -> nameTaken(query.getUniverseId(), n));
                if (name != null) {
                    documentRepository.save(newDocument(query, standUp.key(), name));
                    stood++;
                }
            }
            return stood;
        }
    }

    private static Document newDocument(DocumentQuery query, DocumentKey key, String name) {
        return Document.builder()
                .universeId(query.getUniverseId())
                .name(name)
                .sourceRef(key.toJson())
                .build();
    }

    // 어느 version 에서 쓴 이름도 쥔 것으로 센다 — 그 version 에서 두 문서가 한 이름으로 짚히면 이름이 주소가 아니게 된다.
    private final class TakenNames {
        private final Long universeId;
        private final Set<String> exact;
        private final Set<String> folded = new HashSet<>();

        TakenNames(Long universeId) {
            this.universeId = universeId;
            this.exact = new HashSet<>(documentRepository.findNamesByUniverseId(universeId));
            exact.addAll(entryRepository.findNamesByUniverseId(universeId));
            exact.forEach(name -> folded.add(fold(name)));
        }

        // 대소문자만 다른 이름은 DB 의 비교(collation)에 맡긴다 — 쓴 이름은 Document 의 이름 유일 제약 밖이라, 대소문자를
        // 같게 보는 DB 에서 여기서 놓치면 묶음 거절로도 잡히지 않는다.
        boolean contains(String name) {
            return exact.contains(name) || (folded.contains(fold(name)) && nameTaken(universeId, name));
        }

        void add(String name) {
            exact.add(name);
            folded.add(fold(name));
        }

        private static String fold(String name) {
            return name.toLowerCase(Locale.ROOT);
        }
    }

    private boolean nameTaken(Long universeId, String name) {
        return documentRepository.findByUniverseIdAndName(universeId, name).isPresent()
                || !entryRepository.findByUniverseIdAndName(universeId, name).isEmpty();
    }

    // logDetail 이 null 이면 문장 상태와 같은 글을 log 에 둔다 — 고객 DB 가 거부한 원문이 올 수 있는 자리는 그 요약을 넘긴다.
    private void fail(DocumentQuery query, String message, String logDetail) {
        String text = message == null || message.isBlank() ? "읽기 실패" : message;
        statusService.record(query.getId(), DocumentQuery.STATUS_FAILED, text);
        log.warn("[document-query] 읽기 실패 — 문서 집합을 판정하지 않음 id={} name='{}': {}",
                query.getId(), query.getName(), logDetail == null ? text : logDetail);
    }
}
