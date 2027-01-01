package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.document.DocumentQueryReader;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — a Branch that adds a Document Query reading a column and another Branch that turns Masking on
 * for that column each pass their own save-time check and do not conflict, yet the second of them to reach main (by
 * merge or by rebase) is refused, naming the Document Query and the column.
 *
 * Rule: DM-A2
 */
@DisplayName("merge·rebase — Document Query 와 Masking 은 따로 와도 한 컬럼에서 만나지 못한다")
class MergeDoesNotJoinADocumentQueryAndMaskingTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private DocumentQueryRepository documentQueryRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private DbSourceRepository dbConnectionRepository;

    @Test
    @DisplayName("문장을 단 Branch 가 먼저 merge 되면 Masking 을 켠 Branch 의 merge 는 거부된다")
    void mergingMaskingOntoAColumnAMergedDocumentQueryReadsIsRefused() {
        Scenario s = scenario("merge");

        mergeService.merge("tester", s.queryBranch().getVersionId());

        assertThatThrownBy(() -> mergeService.merge("tester", s.maskingBranch().getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("memos")
                .hasMessageContaining("t_emp.memo");
    }

    @Test
    @DisplayName("Masking 이 먼저 merge 되면 문장을 단 Branch 의 rebase 는 거부된다")
    void rebasingADocumentQueryOntoAMaskedColumnIsRefused() {
        Scenario s = scenario("rebase");

        mergeService.merge("tester", s.maskingBranch().getVersionId());

        assertThatThrownBy(() -> versionService.rebaseBranch("tester", s.queryBranch().getVersionId(), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("memos")
                .hasMessageContaining("t_emp.memo");
    }

    private record Scenario(LayerVersion queryBranch, LayerVersion maskingBranch) {
    }

    private Scenario scenario(String name) {
        // Document Query 의 소스 손잡이가 실재하는 연결을 가리켜야 문장을 해석할 수 있다.
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("docs").status("ACTIVE").build()).getId().intValue();
        Long universeId = universeIdFor(connectionId);
        Long source = universeSourceIdFor(connectionId);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(source).name("emp").tableName("t_emp").build());
        column(table, "id");
        column(table, "memo");

        LayerVersion queryBranch = versionService.createBranchForUniverse(
                universeId, name + "-query", "add a Document Query", "tester");
        LayerVersion maskingBranch = versionService.createBranchForUniverse(
                universeId, name + "-mask", "mask memo", "tester");

        DocumentQuery query = documentQueryRepository.save(DocumentQuery.builder()
                .universeId(universeId).versionId(queryBranch.getVersionId()).ref(0L).universeSourceId(source)
                .name("memos").keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build());
        query.setRef(query.getId());
        documentQueryRepository.save(query);
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL, "SELECT id AS doc_key, memo AS body FROM t_emp");

        SemanticTable maskingTable = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(maskingBranch.getVersionId(), "t_emp").get(0);
        SemanticColumn memo = columnRepository
                .findByVersionIdAndTableIdOrderByNameAsc(maskingBranch.getVersionId(), maskingTable.getTableId())
                .stream().filter(c -> "memo".equals(c.getColumn())).findFirst().orElseThrow();
        memo.updateMasking(MaskLevel.HIDE_FROM_USERS, MaskFormat.FULL);
        columnRepository.saveAndFlush(memo);
        return new Scenario(queryBranch, maskingBranch);
    }

    private void column(SemanticTable table, String name) {
        columnRepository.save(SemanticColumn.builder()
                .versionId(table.getVersionId()).tableId(table.getTableId())
                .name(name).column(name).visibility(ColumnVisibility.INCLUDED).type("VARCHAR").build());
    }
}
