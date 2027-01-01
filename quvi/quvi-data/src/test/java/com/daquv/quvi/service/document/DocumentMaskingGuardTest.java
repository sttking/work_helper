package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 가 읽는 컬럼과 Masking 은 한 컬럼에서 만나지 못한다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Masking 이 걸린 컬럼을 내보내는 문장은 등록되지 않는다 — 별칭으로 바꿔도, 함수를 씌워도 같다.</li>
 *   <li>실테이블의 {@code *}·{@code t.*} 는 그 표의 컬럼을 전부 읽는다 — 이름을 쓰지 않았어도 Masking 이 걸린 컬럼을 읽는다.</li>
 *   <li>Masking 이 걸리지 않은 컬럼만 읽거나, 해석하지 못하는 문장은 막지 않는다.</li>
 *   <li>Document Query 가 읽는 컬럼에는 Masking 을 켤 수 없고, 읽지 않는 컬럼에는 켤 수 있다.</li>
 *   <li>version 을 통째로 보면 Masking 이 걸린 컬럼을 읽는 Document Query 가 하나라도 있을 때 거부된다.</li>
 * </ul>
 *
 * Rule: DM-A2, DOC-C7
 */
class DocumentMaskingGuardTest {

    private static final long VERSION = 7L;
    private static final long SOURCE = 100L;
    private static final long TABLE_ID = 3L;

    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final DocumentQueryRepository queryRepository = mock(DocumentQueryRepository.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final DbSource connection = DbSource.builder().dbType(DbType.POSTGRESQL).build();

    private DocumentMaskingGuard guard;
    private SemanticTable table;
    private SemanticColumn ssn;
    private SemanticColumn memo;

    @BeforeEach
    void setUp() {
        table = SemanticTable.builder().versionId(VERSION).universeSourceId(SOURCE).name("emp").tableName("emp")
                .build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        ssn = column("ssn", MaskLevel.HIDE_FROM_USERS);
        memo = column("memo", MaskLevel.NONE);
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION, "emp")).thenReturn(List.of(table));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION, TABLE_ID))
                .thenReturn(List.of(memo, ssn));
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(connection));
        guard = new DocumentMaskingGuard(tableRepository, columnRepository, queryRepository, universeService,
                textStoreService);
    }

    @Test
    @DisplayName("Masking 이 걸린 컬럼을 내보내는 문장은 별칭·함수를 거쳐도 등록되지 않는다")
    void aStatementReadingAMaskedColumnIsNotRegistered() {
        assertThatThrownBy(() -> register("SELECT id AS doc_key, ssn AS body FROM emp"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
        assertThatThrownBy(() -> register("SELECT id AS doc_key, UPPER(ssn) AS body FROM emp"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
    }

    @Test
    @DisplayName("실테이블의 * 는 Masking 이 걸린 컬럼을 이름 없이 읽어도 등록되지 않는다")
    void aStarOverATableWithAMaskedColumnIsNotRegistered() {
        assertThatThrownBy(() -> register("SELECT t.*, t.id AS doc_key, t.memo AS body FROM emp t"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
        assertThatThrownBy(() -> register("SELECT * FROM emp"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
        assertThatThrownBy(() -> register("SELECT x.* FROM (SELECT * FROM emp) x"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("emp.ssn");
        assertThatCode(() -> register("SELECT x.* FROM (SELECT id AS doc_key, memo AS body FROM emp) x"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Masking 이 걸리지 않은 컬럼만 읽거나 해석하지 못하는 문장은 막지 않는다")
    void aStatementReadingNoMaskedColumnOrAnUnreadableOneIsNotBlocked() {
        assertThatCode(() -> register("SELECT id AS doc_key, memo AS body FROM emp")).doesNotThrowAnyException();
        assertThatCode(() -> register("SELEC nothing parses here")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Document Query 가 읽는 컬럼에는 Masking 을 켤 수 없고 읽지 않는 컬럼에는 켤 수 있다")
    void maskingCannotBeTurnedOnForAColumnADocumentQueryReads() {
        DocumentQuery query = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("memos").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(query));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, memo AS body FROM emp");

        assertThatThrownBy(() -> guard.rejectIfReadByDocumentQuery(VERSION, table, memo))
                .isInstanceOf(BusinessException.class).hasMessageContaining("memos");
        assertThatCode(() -> guard.rejectIfReadByDocumentQuery(VERSION, table, ssn)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("실테이블의 * 로 읽는 Document Query 가 있으면 그 표의 어느 컬럼에도 Masking 을 켤 수 없다")
    void maskingCannotBeTurnedOnForAColumnADocumentQueryReadsThroughAStar() {
        DocumentQuery query = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("all_of_emp").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(query));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT t.*, t.id AS doc_key, t.memo AS body FROM emp t");

        assertThatThrownBy(() -> guard.rejectIfReadByDocumentQuery(VERSION, table, ssn))
                .isInstanceOf(BusinessException.class).hasMessageContaining("all_of_emp");
    }

    @Test
    @DisplayName("version 을 통째로 볼 때 Masking 이 걸린 컬럼을 읽는 Document Query 만 이름으로 잡는다")
    void aVersionWhereADocumentQueryReadsAMaskedColumnIsRefused() {
        DocumentQuery memos = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("memos").build();
        DocumentQuery ssns = DocumentQuery.builder().id(10L).ref(10L).versionId(VERSION).universeSourceId(SOURCE)
                .name("ssns").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(memos));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, memo AS body FROM emp");
        when(textStoreService.read(any(), eq("10"), anyString()))
                .thenReturn("SELECT id AS doc_key, UPPER(ssn) AS body FROM emp");

        assertThatCode(() -> guard.rejectIfAnyDocumentQueryReadsMaskedColumn(VERSION)).doesNotThrowAnyException();

        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(memos, ssns));
        assertThatThrownBy(() -> guard.rejectIfAnyDocumentQueryReadsMaskedColumn(VERSION))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ssns(emp.ssn)")
                .hasMessageNotContaining("memos");
    }

    private void register(String sql) {
        guard.rejectIfReadsMaskedColumn(VERSION, SOURCE, connection, sql);
    }

    private static SemanticColumn column(String name, MaskLevel level) {
        return SemanticColumn.builder().versionId(VERSION).tableId(TABLE_ID).name(name)
                .column(name).visibility(ColumnVisibility.INCLUDED).maskLevel(level).build();
    }
}
