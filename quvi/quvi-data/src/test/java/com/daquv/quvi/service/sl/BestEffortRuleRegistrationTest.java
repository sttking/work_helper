package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 규칙의 컬럼을 쿼리 쪽 이름으로 수식한 규칙은 enforcement 가 best-effort 여도 등록이 거부된다. 실행 때
 * 건너뛰는 규칙이라 저장되면 한 번도 걸리지 않는데, 운영자는 그 행 권한이 있다고 믿는다.
 *
 * Rule: AS-I21
 */
class BestEffortRuleRegistrationTest extends BaseSlIntegrationTest {

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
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
    void 쿼리_쪽_이름으로_수식한_best_effort_규칙은_등록되지_않는다() {
        SemanticTable model = orders();

        assertThatThrownBy(() -> save(model, "b.dept_no = 1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("쿼리 쪽 이름(b)");
    }

    @Test
    void 수식_없는_best_effort_규칙은_등록된다() {
        SemanticTable model = orders();

        assertThat(save(model, "dept_no = 1").getRules()).hasSize(1);
    }

    private SlAccessRuleDto save(SemanticTable model, String expression) {
        return accessService.saveConfig(model.getVersionId(), model.getTableId(),
                SlAccessRuleDto.builder().rules(List.of(SlAccessRuleDto.Rule.builder()
                        .type("where").enforcement("best_effort").expression(expression).build())).build());
    }

    private SemanticTable orders() {
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("sales").status("ACTIVE").build()).getId().intValue();
        LayerVersion branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(connectionId)).version(1).branchName("best-effort")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(connectionId))
                .name("Orders").tableName("orders").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(branch.getVersionId()).tableId(model.getTableId())
                .name("dept_no").column("dept_no").type("number")
                .visibility(ColumnVisibility.INCLUDED).build());
        return model;
    }
}
