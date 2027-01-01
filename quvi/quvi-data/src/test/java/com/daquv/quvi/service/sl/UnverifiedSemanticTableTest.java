package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.service.sl.io.SlDdlImportService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.sl.SlDdlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — DDL 로 만든 semantic table 은 Unverified 로 Branch 에 서고, 컬럼은 DDL 의 철자로 INCLUDED 이며 type 은
 * import-from-db 와 같은 규칙으로 옮긴다. 이미 그 Physical Table 을 가리키는 semantic table 은 건드리지 않고, 본문을 가진 정의가
 * 하나라도 있거나 한 Physical Table 을 두 번 정의했으면(적은 한정이 달라도 놓일 자리가 같으면) 아무것도 들이지 않는다.
 * 새로 만들 semantic table 의 이름이 이미 쓰이고 있으면(같은 DDL 의 앞선 테이블 포함) 실행이 통째로 거절하고, 미리보기도
 * 그 거절을 그 문장 번호로 보인다. Unverified 가 남은 새 main 은 merge 가 거절한다 — 설치 흐름의 첫 import merge 도
 * 마찬가지이고, 표시가 풀리면 들어간다. 표시는 version 복사를 따라간다.
 *
 * Rule: SL-I70, SL-I72
 */
class UnverifiedSemanticTableTest extends BaseUniverseIntegrationTest {

    private static final String USER = "ddl-importer";
    private static final String DDL = """
            CREATE TABLE ORDERS (
              ORDER_ID NUMBER(10) NOT NULL,
              AMOUNT NUMBER(18,2) COMMENT '주문금액',
              PRIMARY KEY (ORDER_ID)
            );
            """;

    @Autowired private SlVersionService versionService;
    @Autowired private SlBranchService branchService;
    @Autowired private SlPullRequestService pullRequestService;
    @Autowired private SlDdlImportService ddlImportService;
    @Autowired private UnverifiedTables unverifiedTables;
    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void ddlMakesAnUnverifiedSemanticTable_andASecondImportLeavesItAlone() {
        LayerVersion branch = freshBranch("ddl-1");

        SlImportResultDto first = ddlImportService.importDdl(branch.getVersionId(), request(DDL));
        SlImportResultDto second = ddlImportService.importDdl(branch.getVersionId(), request(DDL));

        assertThat(first.getTablesCreated()).isEqualTo(1);
        assertThat(second.getTablesCreated()).isZero();
        assertThat(second.getTablesSkipped()).isEqualTo(1);
        List<SemanticTable> unverified = unverifiedTables.in(branch.getVersionId());
        assertThat(unverified).extracting(SemanticTable::getTableName).containsExactly("ORDERS");
        List<SemanticColumn> columns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(
                branch.getVersionId(), unverified.get(0).getTableId());
        assertThat(columns).extracting(SemanticColumn::getColumn).containsExactlyInAnyOrder("ORDER_ID", "AMOUNT");
        assertThat(columns).extracting(SemanticColumn::getVisibility).containsOnly(ColumnVisibility.INCLUDED);
        assertThat(columns).extracting(SemanticColumn::getType).containsExactlyInAnyOrder("integer", "number");
    }

    @Test
    void oneDefinitionWithABodyKeepsTheWholeDdlOut() {
        LayerVersion branch = freshBranch("ddl-2");
        String ddl = DDL + "CREATE VIEW V_ORDERS AS SELECT * FROM ORDERS;";

        SlDdlImportPreviewDto preview = ddlImportService.preview(branch.getVersionId(), request(ddl));

        assertThat(preview.getRefusals()).extracting(SlDdlImportPreviewDto.Refusal::getStatement).containsExactly(2);
        assertThatThrownBy(() -> ddlImportService.importDdl(branch.getVersionId(), request(ddl)))
                .isInstanceOf(BusinessException.class);
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
    }

    @Test
    void oneTableDefinedTwiceIsJudgedByItsPlace_notByHowTheDdlQualifiedIt() {
        LayerVersion branch = freshBranch("ddl-6");
        String ddl = """
                CREATE TABLE ORDERS (ORDER_ID INT);
                CREATE TABLE ACME.ORDERS (ORDER_ID INT);
                CREATE TABLE public.orders (ORDER_ID INT, AMOUNT INT);
                """;
        SlDdlImportRequest request = new SlDdlImportRequest(1L, "PUBLIC", null, ddl);

        SlDdlImportPreviewDto preview = ddlImportService.preview(branch.getVersionId(), request);

        // 2 는 두 번 정의가 아니라 앞선 ORDERS 와 같은 semantic 이름이라 걸린다.
        assertThat(preview.getRefusals()).extracting(SlDdlImportPreviewDto.Refusal::getStatement)
                .containsExactly(2, 3);
        assertThat(preview.getTables()).extracting(SlDdlImportPreviewDto.TablePreview::getSchema)
                .containsExactly("PUBLIC", "ACME");
        assertThatThrownBy(() -> ddlImportService.importDdl(branch.getVersionId(), request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("문장 3");
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
    }

    @Test
    void aTakenSemanticNameIsRefusedInThePreviewAsTheImportRefusesIt() {
        LayerVersion branch = freshBranch("ddl-7");
        ddlImportService.importDdl(branch.getVersionId(), request("CREATE TABLE S1.ORDERS (ORDER_ID NUMBER(10));"));
        em.flush();
        String ddl = """
                CREATE TABLE S1.ORDERS (ORDER_ID NUMBER(10));
                CREATE TABLE S2.ORDERS (ORDER_ID NUMBER(10));
                CREATE TABLE S1.ITEMS (ITEM_ID NUMBER(10));
                CREATE TABLE S2.items (ITEM_ID NUMBER(10));
                CREATE TABLE S1.CUSTOMERS (CUSTOMER_ID NUMBER(10));
                """;

        SlDdlImportPreviewDto preview = ddlImportService.preview(branch.getVersionId(), request(ddl));

        // S1.ORDERS 는 이미 그 Physical Table 을 가리켜 건너뛰므로 거절이 아니다. S2.ORDERS 는 그 이름에, S2.items 는 같은 DDL
        // 의 S1.ITEMS 에 걸린다.
        assertThat(preview.getTables()).extracting(SlDdlImportPreviewDto.TablePreview::getStatus)
                .containsExactly("EXISTS", "NEW", "NEW", "NEW", "NEW");
        assertThat(preview.getRefusals()).extracting(SlDdlImportPreviewDto.Refusal::getStatement)
                .containsExactly(2, 4);
        assertThatThrownBy(() -> ddlImportService.importDdl(branch.getVersionId(), request(ddl)))
                .isInstanceOf(BusinessException.class);
        String withoutTheOtherOrders = ddl.replace("CREATE TABLE S2.ORDERS (ORDER_ID NUMBER(10));", "");
        assertThatThrownBy(() -> ddlImportService.importDdl(branch.getVersionId(), request(withoutTheOtherOrders)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("items");
    }

    @Test
    void theFirstImportMergeRefusesAnUnverifiedSemanticTable() {
        // 거절은 새 main 에 반영한 뒤에 난다 — 그 롤백은 테스트 트랜잭션 안이라 여기서 보지 않는다.
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "ddl-3", "Import", USER, null);
        ddlImportService.importDdl(branch.getVersionId(), request(DDL));
        em.flush();

        assertThatThrownBy(() -> pullRequestService.mergeFirstImport(USER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ORDERS");
    }

    @Test
    void onceVerifiedTheSameBranchGoesIn() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = branchService.createBranchForUniverse(universeId, "ddl-4", "Import", USER, null);
        ddlImportService.importDdl(branch.getVersionId(), request(DDL));
        SemanticTable orders = unverifiedTables.in(branch.getVersionId()).get(0);
        orders.clearUnverified();
        tableRepository.saveAndFlush(orders);

        LayerVersion newMain = pullRequestService.mergeFirstImport(USER, branch.getVersionId());

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getTableName).containsExactly("ORDERS");
        assertThat(unverifiedTables.in(newMain.getVersionId())).isEmpty();
    }

    @Test
    void theMarkTravelsWithAVersionCopy() {
        LayerVersion branch = freshBranch("ddl-5");
        ddlImportService.importDdl(branch.getVersionId(), request(DDL));
        LayerVersion copy = versionRepository.save(LayerVersion.builder()
                .universeId(branch.getUniverseId()).version(99).branchName("copy")
                .status(LayerVersionStatus.ACTIVE).build());

        dataCopyService.copyVersionData(branch.getVersionId(), copy.getVersionId());

        assertThat(unverifiedTables.in(copy.getVersionId()))
                .extracting(SemanticTable::getTableName).containsExactly("ORDERS");
    }

    private LayerVersion freshBranch(String name) {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        return branchService.createBranchForUniverse(universeId, name, "DDL", USER, null);
    }

    private static SlDdlImportRequest request(String ddl) {
        return new SlDdlImportRequest(1L, null, null, ddl);
    }
}
