package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document 에서 사람이 쓴 것(Document Query, 쓴 항목)은 Semantic Layer version 축에 살고, 문서 자체는
 * version 들이 함께 쓴다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Branch 에서 쓴 문장과 항목은 diff 항목으로 보이고 merge 로만 main 에 닿는다. active main 에는 쓰지 못한다.</li>
 *   <li>문장 행은 version 마다 새 id 를 받아도 ref 가 같다 — Branch 에서 이름을 바꿔 merge 해도 main 의 ref 는 그대로라 그
 *       문서가 끊기지 않는다. 그 새 이름이나 옛 이름을 다른 문장이 써도 한 version 에서 ref 하나는 문장 하나다.</li>
 *   <li>main 과 Branch 가 한 문장의 이름을 다르게 바꾸거나 한쪽이 거둔 문장의 이름을 다른 쪽이 바꾸면 충돌이다 — 말없이 덮거나
 *       되살리지 않는다. 같은 이름으로 바꿨으면 충돌이 아니다.</li>
 *   <li>쓴 항목은 그 version 에서 Document Indexer 의 항목을 이기고, 이름을 바꾸면 그 version 의 다른 쓴 설명이 옛 이름을
 *       인용하던 자리가 새 이름으로 바뀐다. 그래서 인용하는 설명이 폭을 넘게 되면 이름 바꾸기도 되돌리기도 거절된다.</li>
 *   <li>쓰기에서 비운 칸(빈 문자열·공백)은 빠진 칸처럼 지금 값을 둔다 — 설명이 지워지지도, 이름이 거절되지도 않는다.</li>
 *   <li>항목을 써도 그 문서는 PENDING 그대로다 — 쓴 항목이 있는지는 written 만 말한다. PENDING 만 보고 쓸 문서를 고르면 사람이
 *       쓴 항목을 덮어쓴다.</li>
 *   <li>쓴 뒤에 본문이 바뀌면 그 항목은 drift 이고, 다시 쓰면 풀린다.</li>
 *   <li>본문의 checksum 은 DOCUMENT_READ 가 남긴다 — 읽고 쓴 항목은 바뀐 본문이 다시 읽히면 drift 이고, 어느 구간을 읽었든 본문이
 *       그대로면 drift 가 아니다.</li>
 *   <li>두 Branch 가 각자 다른 문서에 같은 이름을 써도 main 에서 두 문서가 한 이름으로 짚히지 않는다 — 나중 merge 가 거절된다.
 *       이름을 맞바꾸는 merge 는 반영 도중에만 겹치므로 통과한다.</li>
 * </ul>
 *
 * Rule: DOC-I9, DOC-I20, DOC-I21, DOC-I22, SV-A5
 */
@DisplayName("Document 의 문장과 쓴 항목은 version 축에 산다")
class DocumentVersionAxisTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private DocumentQueryRepository queryRepository;
    @Autowired private DocumentEntryRepository entryRepository;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentEntryService entryService;
    @Autowired private DocumentEntries entries;
    @Autowired private TextStoreService textStoreService;

    private Long universeId;
    private Long mainId;
    private Long ref;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long seed = branch();
        DocumentQuery query = queryRepository.save(DocumentQuery.builder().universeId(universeId).versionId(seed)
                .ref(0L).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name("규정").description("사내 규정")
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("op").build());
        query.setRef(query.getId());
        queryRepository.save(query);
        ref = query.getRef();
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL, "SELECT id AS doc_key, body FROM rule");
        mainId = mergeService.merge("tester", seed).getVersionId();
    }

    @Test
    @DisplayName("Branch 에서 이름을 바꾼 문장은 merge 뒤 main 에서도 같은 ref 다")
    void aRenamedStatementKeepsItsRef() {
        Long branch = branch();
        DocumentQuery onBranch = queryRepository.findByVersionIdAndRef(branch, ref).orElseThrow();
        assertThat(onBranch.getId()).as("version 마다 행은 따로다").isNotEqualTo(
                queryRepository.findByVersionIdAndRef(mainId, ref).orElseThrow().getId());
        onBranch.setName("사내 규정");
        queryRepository.save(onBranch);

        assertThat(diff(branch)).extracting(DiffEntry::getCategory).containsOnly(DiffCategory.DOCUMENT_QUERY);
        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(queryRepository.findByVersionIdOrderByNameAsc(merged))
                .extracting(DocumentQuery::getName, DocumentQuery::getRef)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("사내 규정", ref));
        assertThat(textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY,
                String.valueOf(queryRepository.findByVersionIdAndRef(merged, ref).orElseThrow().getId()),
                DocumentQueryReader.FIELD_SQL)).as("문장 본문이 새 행을 따라간다").contains("doc_key");
    }

    @Test
    @DisplayName("거둔 문장의 이름을 다른 문장이 이어받아 merge 해도 main 에 한 ref 의 문장은 하나다")
    void aRenameOntoAWithdrawnNameLeavesOneStatementPerRef() {
        Long seed = branch();
        statement(seed, "지침", "SELECT id AS doc_key, body FROM guide");
        mainId = mergeService.merge("tester", seed).getVersionId();

        Long branch = branch();
        queryRepository.delete(queryRepository.findByVersionIdAndName(branch, "지침").orElseThrow());
        queryRepository.flush();
        rename(branch, ref, "지침");
        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(refsByName(merged)).isEqualTo(Map.of("지침", ref));
        assertThat(sql(merged, ref)).isEqualTo("SELECT id AS doc_key, body FROM rule");
    }

    // diff 의 항목 순서는 이름의 hash 를 따른다 — 이름을 여럿 두어 추가가 앞에 오는 순서와 뒤에 오는 순서를 다 지난다.
    @ParameterizedTest
    @ValueSource(strings = {"가", "나", "다", "라", "사내 규정"})
    @DisplayName("이름을 바꾼 문장의 옛 이름으로 새 문장을 등록해 merge 하면 두 문장이 다 main 에 선다")
    void aNewStatementUnderTheOldNameIsNotDropped(String newName) {
        Long branch = branch();
        rename(branch, ref, newName);
        Long added = statement(branch, "규정", "SELECT id AS doc_key, body FROM rule_v2");
        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(refsByName(merged)).isEqualTo(Map.of(newName, ref, "규정", added));
        assertThat(sql(merged, ref)).isEqualTo("SELECT id AS doc_key, body FROM rule");
        assertThat(sql(merged, added)).isEqualTo("SELECT id AS doc_key, body FROM rule_v2");
    }

    @Test
    @DisplayName("두 문장이 이름을 맞바꿔 merge 해도 저마다 ref 와 문장 본문을 지킨다")
    void swappedNamesKeepTheirRefs() {
        Long seed = branch();
        Long guide = statement(seed, "지침", "SELECT id AS doc_key, body FROM guide");
        mainId = mergeService.merge("tester", seed).getVersionId();

        Long branch = branch();
        rename(branch, ref, "임시");
        rename(branch, guide, "규정");
        rename(branch, ref, "지침");
        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(refsByName(merged)).isEqualTo(Map.of("지침", ref, "규정", guide));
        assertThat(sql(merged, ref)).isEqualTo("SELECT id AS doc_key, body FROM rule");
        assertThat(sql(merged, guide)).isEqualTo("SELECT id AS doc_key, body FROM guide");
    }

    @Test
    @DisplayName("옛 이름의 새 문장만 골라 merge 하면 이름을 바꾼 문장이 사라지므로 거절한다")
    void mergingOnlyTheReusedNameIsRefused() {
        Long branch = branch();
        rename(branch, ref, "사내 규정");
        statement(branch, "규정", "SELECT id AS doc_key, body FROM rule_v2");

        assertThatThrownBy(() -> mergeService.partialMerge("tester", branch,
                PrSelectionMatcher.ofPlainKeys(List.of("document_query:규정"))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("함께 골라주세요");
    }

    @Test
    @DisplayName("main 과 Branch 가 같은 문장의 이름을 다르게 바꾸면 merge 와 rebase 가 충돌로 멈춘다")
    void differentRenamesOfOneStatementConflict() {
        Long first = branch();
        Long second = branch();
        rename(first, ref, "사내 규정");
        rename(second, ref, "규정집");
        mainId = mergeService.merge("tester", first).getVersionId();

        assertThat(mergeService.checkConflicts(second).getConflicts())
                .extracting(ConflictEntry::getEntryKey).containsExactly("document_query:규정집");
        assertThatThrownBy(() -> mergeService.merge("tester", second))
                .isInstanceOf(BusinessException.class).hasMessageContaining("충돌");
        assertThatThrownBy(() -> mergeService.partialMerge("tester", second,
                PrSelectionMatcher.ofPlainKeys(List.of("document_query:규정집"))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("충돌");
        assertThat(mergeService.rebaseBranch("tester", second, null).getStatus())
                .isEqualTo(RebaseResult.Status.NEEDS_RESOLUTION);
        assertThat(refsByName(mainId)).isEqualTo(Map.of("사내 규정", ref));
    }

    @Test
    @DisplayName("양쪽이 같은 이름으로 바꿨으면 충돌이 아니다")
    void theSameRenameOnBothSidesMerges() {
        Long first = branch();
        Long second = branch();
        rename(first, ref, "사내 규정");
        rename(second, ref, "사내 규정");
        mergeService.merge("tester", first);

        Long merged = mergeService.merge("tester", second).getVersionId();

        assertThat(refsByName(merged)).isEqualTo(Map.of("사내 규정", ref));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("한쪽이 거둔 문장의 이름을 다른 쪽이 바꾸면 어느 쪽이 거뒀든 충돌이다")
    void aWithdrawalAgainstARenameConflicts(boolean mainWithdraws) {
        Long first = branch();
        Long second = branch();
        Long withdrawing = mainWithdraws ? first : second;
        queryRepository.delete(queryRepository.findByVersionIdAndRef(withdrawing, ref).orElseThrow());
        queryRepository.flush();
        rename(mainWithdraws ? second : first, ref, "사내 규정");
        mergeService.merge("tester", first);

        assertThatThrownBy(() -> mergeService.merge("tester", second))
                .isInstanceOf(BusinessException.class).hasMessageContaining("충돌");
    }

    @Test
    @DisplayName("main 이 본문을 고친 문장의 이름을 Branch 가 바꾸면 새 이름만 골라 merge 해도 충돌이다")
    void mergingOnlyTheNewNameOverAnEditOnMainConflicts() {
        Long first = branch();
        Long second = branch();
        DocumentQuery onFirst = queryRepository.findByVersionIdAndRef(first, ref).orElseThrow();
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(onFirst.getId()),
                DocumentQueryReader.FIELD_SQL, "SELECT id AS doc_key, body FROM rule_v2");
        rename(second, ref, "사내 규정");
        mergeService.merge("tester", first);

        assertThatThrownBy(() -> mergeService.partialMerge("tester", second,
                PrSelectionMatcher.ofPlainKeys(List.of("document_query:사내 규정"))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("충돌");
    }

    @Test
    @DisplayName("쓴 항목은 Branch 에서 이기고 merge 로만 main 에 닿으며, main 에는 쓰지 못한다")
    void aWrittenEntryReachesMainOnlyByMerge() {
        Document refund = document("환불 규정", "hash-1");
        assertThatThrownBy(() -> entryService.write(universeId, mainId, refund.getDocumentId(), null,
                "반품 정책", null, "op")).isInstanceOf(MainVersionNotWritableException.class);

        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, "반품 정책", "반품 기간과 예외", "op");

        assertThat(name(branch, refund)).isEqualTo("반품 정책");
        assertThat(name(mainId, refund)).isEqualTo("환불 규정");
        assertThat(diff(branch)).extracting(DiffEntry::getCategory, DiffEntry::getName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(DiffCategory.DOCUMENT_ENTRY, "환불 규정"));

        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(name(merged, refund)).isEqualTo("반품 정책");
    }

    @Test
    @DisplayName("이름을 바꾸면 그 version 의 다른 쓴 설명이 옛 이름을 인용하던 자리도 바뀐다")
    void aRenameRewritesCitations() {
        Document refund = document("환불 규정", "hash-1");
        Document exchange = document("교환 규정", "hash-2");
        Long branch = branch();
        DocumentEntryService.Written written = entryService.write(universeId, branch, exchange.getDocumentId(), null,
                null, "교환 기간. 환불은 [[환불 규정]] 을 따른다", "op");
        assertThat(written.warnings()).isEmpty();

        entryService.write(universeId, branch, refund.getDocumentId(), null, "반품 정책", null, "op");

        assertThat(entryRepository.findByVersionIdAndDocumentId(branch, exchange.getDocumentId()).orElseThrow()
                .getDescription()).isEqualTo("교환 기간. 환불은 [[반품 정책]] 을 따른다");
        assertThat(entryService.write(universeId, branch, exchange.getDocumentId(), null, null,
                "[[없는 문서]] 를 본다", "op").warnings()).singleElement().asString().contains("없는 문서");
    }

    @Test
    @DisplayName("이름을 바꾸거나 되돌려 인용하는 설명이 바이트 폭을 넘게 되면 그 Document 를 짚어 거절하고 아무것도 바꾸지 않는다")
    void aRenameThatOverflowsACitingDescriptionIsRefused() {
        Document refund = document("환불 규정", "hash-1");
        Document exchange = document("교환 규정", "hash-2");
        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, "환불", null, "op");
        // 인용 [[환불]] 10바이트까지 꼭 1000바이트 — 글자로는 한참 안쪽이라 바이트로 재야만 걸린다.
        String full = "가".repeat(330) + "[[환불]]";
        entryService.write(universeId, branch, exchange.getDocumentId(), null, null, full, "op");

        assertThatThrownBy(() -> entryService.write(universeId, branch, refund.getDocumentId(), null, "반품 정책",
                null, "op")).isInstanceOf(BusinessException.class).hasMessageContaining("교환 규정");
        assertThatThrownBy(() -> entryService.revert(universeId, branch, refund.getDocumentId(), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("교환 규정");

        assertThat(effective(branch, refund).name()).isEqualTo("환불");
        assertThat(effective(branch, exchange).description()).isEqualTo(full);
    }

    @Test
    @DisplayName("비운 이름이나 설명은 지금 값을 둔다")
    void anEmptyPartKeepsTheCurrentValue() {
        Document refund = document("환불 규정", "hash-1");
        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, "반품 정책", "반품 기간과 예외", "op");

        entryService.write(universeId, branch, refund.getDocumentId(), null, "환불 정책", "", "op");
        assertThat(effective(branch, refund).description()).isEqualTo("반품 기간과 예외");

        entryService.write(universeId, branch, refund.getDocumentId(), null, "  ", "반품 기간", "op");
        assertThat(effective(branch, refund).name()).isEqualTo("환불 정책");
        assertThat(effective(branch, refund).description()).isEqualTo("반품 기간");
    }

    @Test
    @DisplayName("항목을 쓴 문서도 PENDING 으로 남고, merge 뒤 main 에서 written 으로만 갈린다")
    void aWrittenEntryLeavesTheDocumentPending() {
        Document refund = pendingDocument("환불 규정");
        Document exchange = pendingDocument("교환 규정");
        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, "반품 정책", "반품 기간과 예외", "op");
        Long merged = mergeService.merge("tester", branch).getVersionId();

        DocumentQueryDtos.DocumentView written = DocumentQueryService.documentView(effective(merged, refund));
        DocumentQueryDtos.DocumentView unwritten = DocumentQueryService.documentView(effective(merged, exchange));

        assertThat(written.indexState()).isEqualTo(Document.INDEX_PENDING);
        assertThat(written.written()).isTrue();
        assertThat(unwritten.indexState()).isEqualTo(Document.INDEX_PENDING);
        assertThat(unwritten.written()).isFalse();
    }

    @Test
    @DisplayName("쓴 뒤에 본문이 바뀌면 drift 이고, 다시 쓰면 풀린다")
    void aChangedBodyDriftsTheWrittenEntry() {
        Document refund = document("환불 규정", "hash-1");
        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, null, "환불 기간", "op");

        refund.updateRawHash("hash-2");
        documentRepository.save(refund);

        assertThat(effective(branch, refund).drifted()).isTrue();
        entryService.write(universeId, branch, refund.getDocumentId(), null, null, "바뀐 환불 기간", "op");
        assertThat(effective(branch, refund).drifted()).isFalse();
    }

    @Test
    @DisplayName("DOCUMENT_READ 로 읽고 쓴 항목은 바뀐 본문이 다시 읽히면 drift 이고, 읽고 다시 쓰면 풀린다")
    void readingAChangedBodyDriftsTheWrittenEntry() throws Exception {
        Document refund = document("환불 규정", null);
        DocumentContentSource source = mock(DocumentContentSource.class);
        DocumentIndexService index = new DocumentIndexService(documentRepository, entries,
                mock(DocumentReconcileService.class), source, mock(DocumentSqlRunner.class));
        Long branch = branch();

        when(source.fetch(any())).thenReturn(new DocumentContentSource.Content("환불은 7일 안에", "hash-1"));
        index.read(universeId, branch, "환불 규정", 0, 3, 100);
        entryService.write(universeId, branch, refund.getDocumentId(), null, null, "환불 기간 7일", "op");
        index.read(universeId, branch, "환불 규정", 3, null, 100);
        assertThat(effective(branch, refund).drifted()).as("같은 본문의 다른 구간").isFalse();

        when(source.fetch(any())).thenReturn(new DocumentContentSource.Content("환불은 14일 안에", "hash-2"));
        index.read(universeId, branch, "환불 규정", 0, 3, 100);
        assertThat(effective(branch, refund).drifted()).isTrue();

        entryService.write(universeId, branch, refund.getDocumentId(), null, null, "환불 기간 14일", "op");
        assertThat(effective(branch, refund).drifted()).isFalse();
    }

    @Test
    @DisplayName("두 Branch 가 다른 문서에 같은 이름을 쓰면 나중 merge 가 거절되고 main 에는 그 이름의 문서가 하나다")
    void twoBranchesCannotMergeOneNameOntoTwoDocuments() {
        Document refund = document("환불 규정", "hash-1");
        Document exchange = document("교환 규정", "hash-2");
        Long first = branch();
        Long second = branch();
        entryService.write(universeId, first, refund.getDocumentId(), null, "반품 정책", null, "op");
        entryService.write(universeId, second, exchange.getDocumentId(), null, "반품 정책", null, "op");

        Long merged = mergeService.merge("tester", first).getVersionId();

        assertThatThrownBy(() -> mergeService.merge("tester", second))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("반품 정책");
        assertThat(name(merged, refund)).isEqualTo("반품 정책");
        assertThat(name(merged, exchange)).isEqualTo("교환 규정");
    }

    @Test
    @DisplayName("두 문서가 쓴 이름을 맞바꾸는 merge 는 거절되지 않는다")
    void aNameSwapMerges() {
        Document refund = document("환불 규정", "hash-1");
        Document exchange = document("교환 규정", "hash-2");
        Long seed = branch();
        entryService.write(universeId, seed, refund.getDocumentId(), null, "반품", null, "op");
        entryService.write(universeId, seed, exchange.getDocumentId(), null, "맞교환", null, "op");
        mainId = mergeService.merge("tester", seed).getVersionId();

        Long branch = branch();
        entryService.write(universeId, branch, refund.getDocumentId(), null, "임시", null, "op");
        entryService.write(universeId, branch, exchange.getDocumentId(), null, "반품", null, "op");
        entryService.write(universeId, branch, refund.getDocumentId(), null, "맞교환", null, "op");
        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(name(merged, refund)).isEqualTo("맞교환");
        assertThat(name(merged, exchange)).isEqualTo("반품");
    }

    private Document document(String name, String rawHash) {
        Document document = Document.builder().universeId(universeId).name(name)
                .sourceRef(new DocumentKey(universeId, ref, List.<Object>of(name)).toJson()).build();
        document.updateRawHash(rawHash);
        document.indexed(name, name + " 설명", rawHash);
        ReflectionTestUtils.setField(document, "documentId", null);
        return documentRepository.save(document);
    }

    private Document pendingDocument(String name) {
        return documentRepository.save(Document.builder().universeId(universeId).name(name)
                .sourceRef(new DocumentKey(universeId, ref, List.<Object>of(name)).toJson()).build());
    }

    private Long statement(Long versionId, String name, String sql) {
        DocumentQuery query = queryRepository.save(DocumentQuery.builder().universeId(universeId).versionId(versionId)
                .ref(0L).universeSourceId(universeSourceIdFor(DB_CONN_ID)).name(name).description(name)
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("op").build());
        query.setRef(query.getId());
        queryRepository.saveAndFlush(query);
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL, sql);
        return query.getRef();
    }

    private void rename(Long versionId, Long statementRef, String name) {
        DocumentQuery query = queryRepository.findByVersionIdAndRef(versionId, statementRef).orElseThrow();
        query.setName(name);
        queryRepository.saveAndFlush(query);
    }

    private Map<String, Long> refsByName(Long versionId) {
        return queryRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .collect(Collectors.toMap(DocumentQuery::getName, DocumentQuery::getRef));
    }

    private String sql(Long versionId, Long statementRef) {
        return textStoreService.read(TextStoreEntityType.DOCUMENT_QUERY,
                String.valueOf(queryRepository.findByVersionIdAndRef(versionId, statementRef).orElseThrow().getId()),
                DocumentQueryReader.FIELD_SQL);
    }

    private DocumentEntries.Effective effective(Long versionId, Document document) {
        return entries.of(universeId, versionId, List.of(documentRepository.findById(document.getDocumentId())
                .orElseThrow())).get(0);
    }

    private String name(Long versionId, Document document) {
        return effective(versionId, document).name();
    }

    private List<DiffEntry> diff(Long branch) {
        return versionService.diffVersions(mainId, branch).getEntries();
    }

    private Long branch() {
        return versionService.createBranchForUniverse(universeId,
                "doc-" + UUID.randomUUID().toString().substring(0, 8), "document", "tester").getVersionId();
    }
}
