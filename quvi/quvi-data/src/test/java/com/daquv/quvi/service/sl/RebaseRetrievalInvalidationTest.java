package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — rebase 가 Branch 의 내용을 in-place 로 바꾸면 그 versionId 의 색인 무효화 이벤트를 발행한다.
 * 실제 evict 는 {@code AFTER_COMMIT} 리스너라 @Transactional 테스트에선 발화하지 않으므로 발행 contract 만 잠근다.
 */
@RecordApplicationEvents
@DisplayName("rebase 시 Branch versionId 의 VersionChanged 발행")
class RebaseRetrievalInvalidationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private ApplicationEvents events;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("main 의 변경이 Branch 에 적용되면 그 Branch 의 VersionChanged 가 발행된다")
    void rebaseThatAppliesEntries_publishesVersionChangedForBranch() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("t_orders")
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
                .tableId(model.getTableId())
                .name("col1")
                .column("col1")
                .type("string")
                .visibility(ColumnVisibility.INCLUDED)
                .build());

        // main 을 앞세운다 — Branch 는 옛 main 에서 갈라진 채 남는다
        LayerVersion advancing = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "advance", "modify label", "tester");
        SemanticTable advTable = tableRepository.findByVersionIdOrderByNameAsc(advancing.getVersionId()).get(0);
        SemanticColumn advElem = columnRepository
                .findByVersionIdAndTableIdOrderByNameAsc(advTable.getVersionId(), advTable.getTableId()).get(0);
        advElem.update(advElem.getName(), advElem.getVisibility(), advElem.getType(), advElem.getDescription(), "Label A");
        columnRepository.save(advElem);
        mergeService.merge("tester", advancing.getVersionId());

        LayerVersion stale = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "stale", "fork from old main", "tester", main.getVersionId());
        Long staleId = stale.getVersionId();

        versionService.rebaseBranch("tester", staleId, null);

        // 함정: 이 이벤트가 없으면 Branch 는 옛 Model·Expression 색인과 Gold 질문 corpus 를 계속 쓴다.
        assertThat(events.stream(SemanticCacheEvents.VersionChanged.class)
                .filter(e -> staleId.equals(e.versionId())).count())
                .as("rebase 로 Branch 내용이 바뀌었으므로 그 versionId 의 색인을 비워야 한다")
                .isEqualTo(1);
    }
}
