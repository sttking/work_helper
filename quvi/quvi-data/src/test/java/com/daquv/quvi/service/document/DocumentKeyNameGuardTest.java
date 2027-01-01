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
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 가 읽는 컬럼과 키 이름(Encryption Key Name·Decryption Key Name)은 한 컬럼에서
 * 만나지 못한다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>키 이름이 하나라도 걸린 컬럼을 읽는 문장은 등록되지 않는다 — 둘 중 하나만 걸려도, 함수를 씌워도, {@code *} 로 읽어도 같다.</li>
 *   <li>조건(WHERE·JOIN ON·GROUP BY·ORDER BY)에만 쓴 컬럼도 읽는 컬럼이다 — 등록, 키 이름 걸기, version 전체 판정 모두.</li>
 *   <li>키 이름이 없는 컬럼만 읽거나 해석하지 못하는 문장은 막지 않는다.</li>
 *   <li>Document Query 가 읽는 컬럼에는 키 이름을 걸 수 없고, 읽지 않는 컬럼에는 걸 수 있다.</li>
 *   <li>키 이름을 새로 거는 저장만 판정 대상이다 — 이미 걸린 컬럼을 고치거나 지우는 저장은 아니다.</li>
 *   <li>version 을 통째로 보면 키 이름이 걸린 컬럼을 읽는 Document Query 가 하나라도 있을 때 거부된다.</li>
 * </ul>
 *
 * Rule: PX-IENC8, DOC-C7
 */
class DocumentKeyNameGuardTest {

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
    private SemanticColumn acctNo;
    private SemanticColumn payload;
    private SemanticColumn memo;

    @BeforeEach
    void setUp() {
        table = SemanticTable.builder().versionId(VERSION).universeSourceId(SOURCE).name("acct").tableName("acct")
                .build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        acctNo = column("acct_no", "acct.acct_no", null);
        payload = column("payload", null, "log.payload");
        memo = column("memo", null, null);
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION, "acct")).thenReturn(List.of(table));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION, TABLE_ID))
                .thenReturn(List.of(acctNo, memo, payload));
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(connection));
        guard = new DocumentMaskingGuard(tableRepository, columnRepository, queryRepository, universeService,
                textStoreService);
    }

    @Test
    @DisplayName("키 이름이 하나라도 걸린 컬럼을 읽는 문장은 함수·* 를 거쳐도 등록되지 않는다")
    void aStatementReadingAKeyedColumnIsNotRegistered() {
        assertThatThrownBy(() -> register("SELECT id AS doc_key, acct_no AS body FROM acct"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.acct_no");
        assertThatThrownBy(() -> register("SELECT id AS doc_key, TRIM(payload) AS body FROM acct"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.payload");
        assertThatThrownBy(() -> register("SELECT * FROM acct"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("acct.acct_no").hasMessageContaining("acct.payload");
    }

    @Test
    @DisplayName("키 이름이 걸린 컬럼을 조건에만 써도 읽는 것이라 등록되지 않는다")
    void aStatementWithAConditionOnAKeyedColumnIsNotRegistered() {
        assertThatThrownBy(() -> register("SELECT id AS doc_key, memo AS body FROM acct WHERE acct_no = 'x'"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.acct_no");
        assertThatThrownBy(() -> register(
                "SELECT id AS doc_key, memo AS body FROM acct WHERE UPPER(payload) LIKE 'A%'"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.payload");
        assertThatThrownBy(() -> register("SELECT id AS doc_key, memo AS body FROM acct ORDER BY acct_no"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.acct_no");
        assertThatThrownBy(() -> register(
                "SELECT a.id AS doc_key, a.memo AS body FROM acct a JOIN acct b ON a.acct_no = b.acct_no"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("acct.acct_no");
    }

    @Test
    @DisplayName("Document Query 가 조건에만 쓰는 컬럼에도 키 이름을 걸 수 없고, version 전체 판정도 그것을 잡는다")
    void aConditionColumnCountsAsReadWhenSettingAKeyNameAndOverAVersion() {
        DocumentQuery query = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("filtered").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(query));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, payload AS body FROM acct WHERE memo IS NOT NULL");

        assertThatThrownBy(() -> guard.rejectKeyNameIfReadByDocumentQuery(VERSION, table, memo))
                .isInstanceOf(BusinessException.class).hasMessageContaining("filtered");

        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, memo AS body FROM acct WHERE acct_no IS NOT NULL");
        assertThatThrownBy(() -> guard.rejectIfAnyDocumentQueryReadsKeyedColumn(VERSION))
                .isInstanceOf(BusinessException.class).hasMessageContaining("filtered(acct.acct_no)");
    }

    @Test
    @DisplayName("키 이름이 없는 컬럼만 읽거나 해석하지 못하는 문장은 막지 않는다")
    void aStatementReadingNoKeyedColumnOrAnUnreadableOneIsNotBlocked() {
        assertThatCode(() -> register("SELECT id AS doc_key, memo AS body FROM acct")).doesNotThrowAnyException();
        assertThatCode(() -> register("SELEC nothing parses here")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Document Query 가 읽는 컬럼에는 키 이름을 걸 수 없고 읽지 않는 컬럼에는 걸 수 있다")
    void aKeyNameCannotBeSetOnAColumnADocumentQueryReads() {
        DocumentQuery query = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("memos").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(query));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, memo AS body FROM acct");

        assertThatThrownBy(() -> guard.rejectKeyNameIfReadByDocumentQuery(VERSION, table, memo))
                .isInstanceOf(BusinessException.class).hasMessageContaining("memos");
        assertThatCode(() -> guard.rejectKeyNameIfReadByDocumentQuery(VERSION, table, acctNo))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("키 이름을 새로 거는 저장만 판정한다 — 이미 걸린 컬럼을 고치거나 지우는 저장, 안 건드리는 저장은 아니다")
    void onlyASaveThatGivesAnUnkeyedColumnAKeyNameIsJudged() {
        assertThat(memo.wouldGainKeyName("acct.memo", null)).isTrue();
        assertThat(memo.wouldGainKeyName(null, "acct.memo")).isTrue();
        assertThat(memo.wouldGainKeyName(null, null)).as("null 은 안 건드린다").isFalse();
        assertThat(memo.wouldGainKeyName(" ", "")).as("빈 문자열은 지운다").isFalse();
        assertThat(acctNo.wouldGainKeyName("acct.acct_no2", "acct.acct_no2")).isFalse();
        assertThat(acctNo.wouldGainKeyName("", "")).isFalse();
    }

    @Test
    @DisplayName("version 을 통째로 볼 때 키 이름이 걸린 컬럼을 읽는 Document Query 만 이름으로 잡는다")
    void aVersionWhereADocumentQueryReadsAKeyedColumnIsRefused() {
        DocumentQuery memos = DocumentQuery.builder().id(9L).ref(9L).versionId(VERSION).universeSourceId(SOURCE)
                .name("memos").build();
        DocumentQuery accounts = DocumentQuery.builder().id(10L).ref(10L).versionId(VERSION).universeSourceId(SOURCE)
                .name("accounts").build();
        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(memos));
        when(textStoreService.read(any(), eq("9"), anyString()))
                .thenReturn("SELECT id AS doc_key, memo AS body FROM acct");
        when(textStoreService.read(any(), eq("10"), anyString()))
                .thenReturn("SELECT acct_no AS doc_key, memo AS body FROM acct");

        assertThatCode(() -> guard.rejectIfAnyDocumentQueryReadsKeyedColumn(VERSION)).doesNotThrowAnyException();

        when(queryRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(memos, accounts));
        assertThatThrownBy(() -> guard.rejectIfAnyDocumentQueryReadsKeyedColumn(VERSION))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("accounts(acct.acct_no)")
                .hasMessageNotContaining("memos");
    }

    private void register(String sql) {
        guard.rejectIfReadsKeyedColumn(VERSION, SOURCE, connection, sql);
    }

    private static SemanticColumn column(String name, String encKey, String decKey) {
        return SemanticColumn.builder().versionId(VERSION).tableId(TABLE_ID).name(name)
                .column(name).visibility(ColumnVisibility.INCLUDED).encKey(encKey).decKey(decKey).build();
    }
}
