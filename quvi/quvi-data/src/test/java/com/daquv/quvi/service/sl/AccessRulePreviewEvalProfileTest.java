package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.eval.EvalProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Access Rule 미리보기에서 Eval Profile 을 고르면 그 사람의 Request Attribute 로 테이블 거부가 판정되고,
 * 고르지 않으면 종전처럼 거부를 판정하지 않는다. 없는 Eval Profile 은 미리보기를 하지 않고 그렇다고 말한다.
 */
class AccessRulePreviewEvalProfileTest extends BaseSlIntegrationTest {

    private static final List<SlAccessRuleDto.Rule> OPERATORS_ONLY = List.of(SlAccessRuleDto.Rule.builder()
            .type("deny").enforcement("mandatory").expression("'quvi-operators' IN ({{groups}})").build());
    private static final List<String> SQL = List.of("SELECT * FROM orders");

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private EvalProfileService evalProfileService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;

    @BeforeEach
    void standAsEditor() {
        User user = userRepository.save(User.builder().userId("rule-editor").userPwd("").userNm("rule-editor").build());
        QuviUserDetails details = new QuviUserDetails(user, Set.of(QuviRole.SL_EDITOR));
        SecurityContextImpl context = new SecurityContextImpl();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void Eval_Profile_의_사람이_조건에_맞지_않으면_거부로_보인다() {
        SemanticTable model = branchTable();
        evalProfileService.save(universeId, "staff", Map.of("groups", List.of("staff")));

        Map<String, Object> out = accessService.preview(model.getVersionId(), model.getTableId(),
                OPERATORS_ONLY, SQL, "staff");

        assertThat(out.get("evalProfile")).isEqualTo("staff");
        assertThat(firstCase(out).get("rejected")).isEqualTo(true);
    }

    @Test
    void Eval_Profile_의_사람이_조건에_맞으면_거부되지_않는다() {
        SemanticTable model = branchTable();
        evalProfileService.save(universeId, "operator", Map.of("groups", List.of("quvi-operators")));

        Map<String, Object> out = accessService.preview(model.getVersionId(), model.getTableId(),
                OPERATORS_ONLY, SQL, "operator");

        assertThat(firstCase(out).get("rejected")).isEqualTo(false);
    }

    @Test
    void Eval_Profile_을_고르지_않으면_거부를_판정하지_않는다() {
        SemanticTable model = branchTable();

        Map<String, Object> out = accessService.preview(model.getVersionId(), model.getTableId(),
                OPERATORS_ONLY, SQL, null);

        assertThat(out).doesNotContainKey("evalProfile");
        assertThat(firstCase(out).get("rejected")).isEqualTo(false);
    }

    @Test
    void 없는_Eval_Profile_은_미리보기를_하지_않는다() {
        SemanticTable model = branchTable();

        Map<String, Object> out = accessService.preview(model.getVersionId(), model.getTableId(),
                OPERATORS_ONLY, SQL, "nobody");

        assertThat(out.get("valid")).isEqualTo(false);
        assertThat(String.valueOf(out.get("error"))).contains("nobody");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstCase(Map<String, Object> out) {
        assertThat(out.get("valid")).as("미리보기 결과: %s", out).isEqualTo(true);
        return ((List<Map<String, Object>>) out.get("cases")).get(0);
    }

    private Long universeId;

    // 미리보기는 방언을 모델이 가리키는 연결에서 읽는다 — 연결을 실제로 세운다.
    private SemanticTable branchTable() {
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("orders").status("ACTIVE").build()).getId().intValue();
        universeId = universeIdFor(connectionId);
        LayerVersion branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeId).version(1).branchName("rls-profile")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        return tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(connectionId))
                .name("Orders").tableName("orders").build());
    }
}
