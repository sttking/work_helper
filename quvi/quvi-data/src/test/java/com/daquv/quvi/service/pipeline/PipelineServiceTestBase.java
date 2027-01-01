package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Pipeline 의 core 길(저장·승인·의존)을 실제 H2 위에서 행사하는 바닥 — 쓰기를 켠 대상 DB Source 와 System Admin 들을 세운다. 같은
 * Spring 컨텍스트를 쓴다(새 컨텍스트 변종을 만들지 않는다). 실행은 띄우지 않는다: 실행 thread 는 시험의 트랜잭션을 보지 못한다.
 */
abstract class PipelineServiceTestBase extends BaseIntegrationTest {

    @Autowired PipelineService service;
    @Autowired DbSourceRepository dbSources;
    @Autowired UserRepository users;
    @Autowired UserRoleRepository userRoles;

    Long targetId;

    @BeforeEach
    void target() {
        targetId = dbSources.save(DbSource.builder().dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("h").port(5432).databaseName("mart").writesEnabled(true).build()).getId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    String systemAdmin() {
        String userId = "pl_" + UUID.randomUUID().toString().substring(0, 8);
        users.saveAndFlush(User.builder().userId(userId).userPwd("").userNm("name " + userId).build());
        userRoles.save(UserRole.builder().userId(userId).role(QuviRole.SYSTEM_ADMIN).source(UserRoleSource.DIRECT)
                .grantedBy("test").build());
        userRoles.flush();
        return userId;
    }

    void actAs(String userId) {
        User user = users.findLive(userId).orElseThrow();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(QuviRole.SYSTEM_ADMIN));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    PipelineSaveRequest definition(String name, String url, Long upstream) {
        Stream s = new Stream(name + "_rows", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null);
        HttpSource http = new HttpSource("GET", url, null, null, null, null, null, null, "items", null, null);
        return new PipelineSaveRequest(name, PipelineSourceKind.HTTP, targetId, null,
                upstream == null ? "0 0 2 * * *" : null, false, new PipelineDefinition(http, null, List.of(s)), null,
                upstream, null, null, null);
    }
}
