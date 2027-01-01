package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Table 이름을 바꾸면 그 이름을 본문에서 인용한 Universe skill 의 인용이 새 이름으로 고쳐지고,
 * 그 skill 의 적용 조건과 본문이 이미 상한을 넘어 있어도 이름 바꾸기는 거절되지 않는다. 인용을 고쳐 쓰는 것은 편집이 아니다.
 *
 * Rule: ACC-I10
 */
class RenameCascadeSkipsCustomContextCapsTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OVER_CAP_CONDITION = "가".repeat(AgentCustomContextService.MAX_DESCRIPTION_LENGTH + 1);
    private static final String OVER_CAP_TAIL = "나".repeat(AgentCustomContextService.MAX_UNIVERSE_BODY_LENGTH);

    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private AgentCustomContextRepository customContextRepo;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private TextStoreService textStoreService;

    private Long branchId;
    private SemanticTable orders;
    private AgentCustomContext skill;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        branchId = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/rename-over-cap", "상한 넘은 skill", "tester").getVersionId();
        orders = tableRepository.save(SemanticTable.builder()
                .versionId(branchId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("orders")
                .description("주문")
                .build());
        // 상한 없이 등록된 옛 항목 — 등록 경로로는 만들 수 없어 저장소에 바로 적는다.
        skill = customContextRepo.saveAndFlush(AgentCustomContext.builder()
                .versionId(branchId).ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL).title("주문 집계").description(OVER_CAP_CONDITION)
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(skill.getId()), "body",
                "[[orders]] 의 합계를 본다. " + OVER_CAP_TAIL);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tableRenameRewritesTheCitationOfAnOverCapSkill() {
        SlTableDto dto = new SlTableDto();
        dto.setName("sales");
        dto.setTableName("orders");
        dto.setDescription("주문");

        semanticLayerService.updateTable(branchId, orders.getTableId(), dto, true);

        assertThat(tableRepository.findById(new SemanticTable.PK(orders.getTableId(), branchId)).orElseThrow()
                .getName()).isEqualTo("sales");
        assertThat(customContextService.readBody(skill.getId())).isEqualTo("[[sales]] 의 합계를 본다. " + OVER_CAP_TAIL);
        assertThat(customContextRepo.findById(skill.getId()).orElseThrow().getDescription())
                .isEqualTo(OVER_CAP_CONDITION);
    }
}
