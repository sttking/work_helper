package com.daquv.quvi.service.decoding;

import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Decoding Rule 은 쓸 수 있는 branch 에서만, kind 가 정의한 설정과 범위로, 자연키당 하나만 쓰인다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>active main 과 PR 이 열린 branch 의 규칙은 만들지도 고치지도 지우지도 못한다 — Code Mapping 과 같은 거절이다.</li>
 *   <li>kind 가 읽지 않는 key, 0–10 밖의 strength, {@code *} 규칙의 operator, 남의 계정을 적은 operator 는 거절된다.</li>
 *   <li>같은 (node, kind, site, target) 의 둘째 규칙은 거절된다 — 빈 database·schema 를 빈 문자열로 적어도 같은 target 이다.</li>
 *   <li>다른 table 의 같은 이름 column 에 규칙을 더 두는 것은 막지 않는다 — 그 column 들이 값을 함께 보내는 길이다.</li>
 *   <li>target 은 {@code *} 이거나, 그 version 의 활성 semantic column 하나가 꼭 그대로 싣는 Physical Column 이다 — 소스·table·
 *       column 이 하나라도 다르거나, 싣는 semantic column 이 EXCLUDED 거나, semantic 이름을 적으면 거절된다.</li>
 * </ul>
 *
 * Rule: DR-C2
 */
@DisplayName("Decoding Rule 편집 — 쓸 수 있는 branch·kind 의 설정·자연키 하나")
class DecodingRuleEditGateTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String WRITER = "dr-writer";
    private static final String OTHER = "dr-other";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private DecodingRuleService ruleService;
    @Autowired private DecodingRuleRepository ruleRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;
    private Long sourceId;
    private Long mainId;

    @BeforeEach
    void setUp() {
        userRepository.save(UserFixtures.createUser(WRITER));
        userRepository.save(UserFixtures.createUser(OTHER));
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long seed = branch();
        sourceId = universeSourceIdFor(DB_CONN_ID);
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(seed).universeSourceId(sourceId)
                .name("bank").tableName("bank").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(seed).tableId(table.getTableId())
                .name("은행코드").column("bank_cd").type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(seed).tableId(table.getTableId())
                .name("지점코드").column("branch_cd").type("varchar").visibility(ColumnVisibility.EXCLUDED).build());
        ruleService.create(WRITER, anyRule("3"), seed);
        mainId = mergeService.merge("tester", seed).getVersionId();
    }

    @Test
    @DisplayName("active main 의 규칙은 만들지도 고치지도 지우지도 못한다")
    void activeMain_rejectsEveryWrite() {
        Long mainRule = ruleService.list(mainId).get(0).getId();

        assertThatThrownBy(() -> ruleService.create(WRITER, columnRule(target(), Map.of()), mainId))
                .isInstanceOf(MainVersionNotWritableException.class);
        assertThatThrownBy(() -> ruleService.update(WRITER, mainRule, anyRule("5")))
                .isInstanceOf(MainVersionNotWritableException.class);
        assertThatThrownBy(() -> ruleService.delete(mainRule))
                .isInstanceOf(MainVersionNotWritableException.class);
        assertThat(ruleService.list(mainId)).extracting(r -> r.getParams().get("strength")).containsExactly("3");
    }

    @Test
    @DisplayName("PR 이 열린 branch 의 규칙은 만들지도 고치지도 지우지도 못한다")
    void frozenBranch_rejectsEveryWrite() {
        Long branch = branch();
        Long rule = ruleService.list(branch).get(0).getId();
        ruleService.update(WRITER, rule, anyRule("6"));
        String entryKey = versionService.diffVersions(mainId, branch).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.DECODING_RULE)
                .findFirst().orElseThrow().getEntryKey();
        versionService.openPullRequest(branch, "PR", "strength", List.of(entryKey));

        String frozen = ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE.getMessage();
        assertThatThrownBy(() -> ruleService.create(WRITER, columnRule(target(), Map.of()), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining(frozen);
        assertThatThrownBy(() -> ruleService.update(WRITER, rule, anyRule("7")))
                .isInstanceOf(BusinessException.class).hasMessageContaining(frozen);
        assertThatThrownBy(() -> ruleService.delete(rule))
                .isInstanceOf(BusinessException.class).hasMessageContaining(frozen);
    }

    @Test
    @DisplayName("kind 가 읽지 않는 key 와 범위 밖의 값은 거절되고 아무것도 쓰이지 않는다")
    void paramsOutsideTheKind_areRejected() {
        Long branch = branch();

        assertThatThrownBy(() -> ruleService.create(WRITER, columnRule(target(), Map.of("temperature", "0.2")), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("temperature");
        for (String strength : List.of("11", "-1", "2.5", "high")) {
            assertThatThrownBy(() -> ruleService.create(WRITER,
                    columnRule(target(), Map.of("strength", strength)), branch))
                    .as("strength=%s", strength)
                    .isInstanceOf(BusinessException.class).hasMessageContaining("strength");
        }
        assertThatThrownBy(() -> ruleService.create(WRITER,
                columnRule(target(), Map.of("schedule", "every day")), branch))
                .isInstanceOf(BusinessException.class);
        // '*' 규칙은 column 이 없어 Operator·일정이 뜻이 없고, strength 는 다른 규칙이 물려받으므로 반드시 있다.
        Long anyId = ruleService.list(branch).get(0).getId();
        assertThatThrownBy(() -> ruleService.update(WRITER, anyId,
                DecodingRuleDto.builder().params(Map.of("strength", "3", "operator", WRITER)).build()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ruleService.update(WRITER, anyId, DecodingRuleDto.builder().params(Map.of()).build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("strength");
        // 남의 계정을 Operator 로 적으면 그 사람의 권한으로 고객 DB 를 읽게 된다.
        assertThatThrownBy(() -> ruleService.create(WRITER, columnRule(target(), Map.of("operator", OTHER)), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Operator");

        assertThat(ruleService.list(branch)).extracting(DecodingRuleDto::getTargetKey).containsExactly("*");
    }

    @Test
    @DisplayName("같은 (node, kind, site, target) 의 둘째 규칙은 거절된다 — 빈 database·schema 를 빈 문자열로 적어도")
    void duplicateNaturalKey_isRejected() {
        Long branch = branch();
        DecodingRuleDto created = ruleService.create(WRITER, columnRule(target(), Map.of("strength", "10")), branch);

        assertThatThrownBy(() -> ruleService.create(WRITER,
                columnRule(new DecodingRuleTargetDto(sourceId, "", " ", "bank", "bank_cd"), Map.of()), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("이미");
        assertThatThrownBy(() -> ruleService.create(WRITER, anyRule("1"), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("이미");
        assertThat(ruleRepository.findByVersionIdOrderByIdAsc(branch)).hasSize(2);
        assertThat(created.getParams()).containsEntry("strength", "10").containsEntry("operator", WRITER)
                .containsEntry("schedule", "manual");
        assertThat(created.getOperatorValid()).isTrue();
        assertThat(created.getTarget()).isEqualTo(target());
        assertThat(created.getTargetKey()).hasSize(64);
        assertThat(created.getPhysicalName()).isEqualTo("bank.bank_cd");
        assertThat(created.getSemanticName()).isEqualTo("bank.은행코드");
    }

    @Test
    @DisplayName("다른 table 의 같은 이름 column 에도 규칙을 둘 수 있다 — semantic 이름이 같아도")
    void rulesOnSameNamedColumnsOfOtherTables_areAccepted() {
        Long branch = branch();
        SemanticTable account = tableRepository.save(SemanticTable.builder()
                .versionId(branch).universeSourceId(sourceId).name("account").tableName("account").build());
        column(branch, account, "계좌은행", "bank_cd");
        // semantic 이름이 bank.bank_cd 의 것과 같다
        column(branch, account, "은행코드", "acct_bank");
        ruleService.create(WRITER, columnRule(target(), Map.of()), branch);

        ruleService.create(WRITER, columnRule(account("bank_cd"), Map.of()), branch);
        ruleService.create(WRITER, columnRule(account("acct_bank"), Map.of()), branch);

        assertThat(ruleService.list(branch)).extracting(DecodingRuleDto::getPhysicalName)
                .containsExactlyInAnyOrder(null, "bank.bank_cd", "account.bank_cd", "account.acct_bank");
    }

    @Test
    @DisplayName("target 은 '*' 이거나 그 version 의 활성 semantic column 이 싣는 Physical Column 이다")
    void targetNoActiveSemanticColumnMaps_isRejected() {
        Long branch = branch();

        // 물리 table 에는 있어도 Semantic Layer 가 싣지 않는 column
        assertThatThrownBy(() -> ruleService.create(WRITER,
                columnRule(new DecodingRuleTargetDto(sourceId, null, null, "bank", "bank_nm"), Map.of()), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
        // EXCLUDED semantic column 이 싣는 column — 질의 표면에 오르지 않아 규칙이 할 일이 없다
        assertThatThrownBy(() -> ruleService.create(WRITER,
                columnRule(new DecodingRuleTargetDto(sourceId, null, null, "bank", "branch_cd"), Map.of()), branch))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
        // 같은 이름이라도 다른 소스·다른 table·다른 철자는 다른 column 이다
        for (DecodingRuleTargetDto other : List.of(
                new DecodingRuleTargetDto(sourceId + 1000, null, null, "bank", "bank_cd"),
                new DecodingRuleTargetDto(sourceId, null, null, "card", "bank_cd"),
                new DecodingRuleTargetDto(sourceId, null, "other", "bank", "bank_cd"),
                new DecodingRuleTargetDto(sourceId, null, null, "BANK", "BANK_CD"),
                // semantic 이름은 target 이 아니다
                new DecodingRuleTargetDto(sourceId, null, null, "bank", "은행코드"))) {
            assertThatThrownBy(() -> ruleService.create(WRITER, columnRule(other, Map.of()), branch))
                    .as("target=%s", other)
                    .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
        }
        // 있는 규칙을 그런 column 으로 옮기는 수정도 같다
        Long ruleId = ruleService.create(WRITER, columnRule(target(), Map.of()), branch).getId();
        assertThatThrownBy(() -> ruleService.update(WRITER, ruleId,
                columnRule(new DecodingRuleTargetDto(sourceId, null, null, "bank", "bank_nm"), Map.of())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
        assertThatThrownBy(() -> ruleService.create(WRITER,
                DecodingRuleDto.builder().target(target()).kind("FORCE").params(Map.of()).build(), branch))
                .isInstanceOf(BusinessException.class);

        assertThat(ruleService.list(branch)).extracting(DecodingRuleDto::getPhysicalName)
                .containsExactly(null, "bank.bank_cd");
    }

    private Long branch() {
        return versionService.createBranchForUniverse(universeId,
                "dr-" + UUID.randomUUID().toString().substring(0, 8), "decoding rule", "tester").getVersionId();
    }

    private void column(Long versionId, SemanticTable table, String name, String physical) {
        columnRepository.save(SemanticColumn.builder().versionId(versionId).tableId(table.getTableId())
                .name(name).column(physical).type("varchar").visibility(ColumnVisibility.INCLUDED).build());
    }

    private DecodingRuleTargetDto account(String column) {
        return new DecodingRuleTargetDto(sourceId, null, null, "account", column);
    }

    private DecodingRuleTargetDto target() {
        return new DecodingRuleTargetDto(sourceId, null, null, "bank", "bank_cd");
    }

    private static DecodingRuleDto anyRule(String strength) {
        return DecodingRuleDto.builder().params(Map.of("strength", strength)).build();
    }

    private static DecodingRuleDto columnRule(DecodingRuleTargetDto target, Map<String, String> params) {
        return DecodingRuleDto.builder().target(target).params(params).build();
    }
}
