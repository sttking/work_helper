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

/**
 * Purpose: invariant — 같은 이름의 테이블이 다른 schema 에도 Model 로 있을 때, 그 Model 에 거는 행 규칙은 등록된다. 등록
 * 검증이 schema 없이 테이블 이름만 읽으면 어느 테이블인지 정할 수 없어 거부되고, 그 Model 에는 어떤 규칙도 저장되지 않는다.
 *
 * Rule: AS-I21
 */
class SameTableNameRuleRegistrationTest extends BaseSlIntegrationTest {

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
    void 다른_schema_에_같은_이름이_있어도_행_규칙이_등록된다() {
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("sales").status("ACTIVE").build()).getId().intValue();
        Long universeId = universeIdFor(connectionId);
        Long sourceId = universeSourceIdFor(connectionId);
        LayerVersion branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeId).version(1).branchName("same-name")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        SemanticTable east = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(sourceId)
                .name("OrdersEast").schemaName("east").tableName("orders").build());
        SemanticTable west = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(sourceId)
                .name("OrdersWest").schemaName("west").tableName("orders").build());
        for (SemanticTable model : List.of(east, west)) {
            columnRepository.save(SemanticColumn.builder()
                    .versionId(branch.getVersionId()).tableId(model.getTableId())
                    .name("dept_no").column("dept_no").type("number")
                    .visibility(ColumnVisibility.INCLUDED).build());
        }

        SlAccessRuleDto saved = accessService.saveConfig(east.getVersionId(), east.getTableId(),
                SlAccessRuleDto.builder().rules(List.of(SlAccessRuleDto.Rule.builder()
                        .type("where").enforcement("mandatory").expression("dept_no = 1").build())).build());

        assertThat(saved.getRules()).hasSize(1);
    }
}
