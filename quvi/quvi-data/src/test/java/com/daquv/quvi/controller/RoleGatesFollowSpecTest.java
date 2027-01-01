package com.daquv.quvi.controller;

import com.daquv.quvi.dto.dbsource.WriteSettingDto;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.checkpoint.CheckpointRestoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.ResourcesRestorer;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import org.springframework.mock.web.MockHttpServletRequest;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 컨트롤러 게이트가 spec 이 그 일을 맡긴 역할을 따른다: 배포 인프라 설정과 DB Source 읽기는
 * System Admin, 사용자 변경 복원은 Access Admin, Resources 복원은 그 항목들을 고치는 역할(Universe 운영과 Assignment
 * Condition 을 쓰는 Access Admin)이다. 하위 계층이 따로 막아 주던 자리라 게이트가 빠져도 화면에선 드러나지 않는다.
 * 배포에 하나뿐인 Request Attribute 이름 매핑은 저장도 항목 되돌리기도 System Admin 만 한다 — Universe Admin 은 읽기만 한다.
 */
class RoleGatesFollowSpecTest {

    private final ObjectMapper json = new ObjectMapper();

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void universeAdminCannotPatchDeploymentWideSettingKeys() throws Exception {
        SettingService settings = mock(SettingService.class);
        SettingController controller = settingController(settings);
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        for (String key : new String[] {"loginIdleMinutes", "loginConcurrentLimit"}) {
            JsonNode patch = json.readTree("{\"" + key + "\": 1}");
            assertThatThrownBy(() -> controller.updateSetting(patch, null, new MockHttpServletRequest()))
                    .isInstanceOf(BusinessException.class);
        }
        verify(settings, never()).updateSettingFields(any(), any(), any());
    }

    @Test
    void universeAdminStillPatchesItsOwnUniverseSettings() throws Exception {
        SettingController controller = settingController(mock(SettingService.class));
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        assertThatCode(() -> controller.updateSetting(json.readTree("{\"evalRetentionDays\": 5}"), null, new MockHttpServletRequest()))
                .doesNotThrowAnyException();
    }

    @Test
    void systemAdminMayPatchDeploymentWideSettingKeys() throws Exception {
        SettingController controller = settingController(mock(SettingService.class));
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        assertThatCode(() -> controller.updateSetting(json.readTree("{\"loginIdleMinutes\": 30}"), null, new MockHttpServletRequest()))
                .doesNotThrowAnyException();
    }

    @Test
    void dbSourceReadsAreSystemAdminOnly() {
        DbSourceController controller = new DbSourceController(
                mock(DbSourceService.class), mock(UniverseService.class), null, null, null, null, null);
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        assertThatThrownBy(() -> controller.getConnections(true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.executeAs(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.writes(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.statementRules(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.saveStatementRules(1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.resultRowCap(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.saveResultRowCap(1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.saveWrites(1L, new WriteSettingDto(false)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.universes(1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void restoringResourcesIsForThoseWhoEditThemNotAuditor() {
        CheckpointVersionController controller = checkpointController();

        authenticateAs(QuviRole.AUDITOR);
        assertThatThrownBy(() -> controller.restoreResource("v1")).isInstanceOf(BusinessException.class);
        authenticateAs(QuviRole.SL_EDITOR);
        assertThatThrownBy(() -> controller.restoreResource("v1")).isInstanceOf(BusinessException.class);
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        assertThatCode(() -> controller.restoreResource("v1")).doesNotThrowAnyException();
        // Assignment Condition 을 고치는 사람이다 — 그 밖의 항목은 항목의 고치는 문이 다시 거절한다.
        authenticateAs(QuviRole.ACCESS_ADMIN);
        assertThatCode(() -> controller.restoreResource("v1")).doesNotThrowAnyException();
    }

    @Test
    void accessAdminReadsResourcesVersionWhoseRevertItMayRun() {
        CheckpointVersionController controller = checkpointController();

        authenticateAs(QuviRole.ACCESS_ADMIN);
        assertThatCode(() -> controller.resource("v1")).doesNotThrowAnyException();
        authenticateAs(QuviRole.SL_EDITOR);
        assertThatThrownBy(() -> controller.resource("v1")).isInstanceOf(BusinessException.class);
    }

    @Test
    void requestAttributeNameMappingIsWrittenBySystemAdminOnly() {
        AttributeMappingController controller = new AttributeMappingController(mock(AttributeMappingService.class));
        AttributeMappingDto body = new AttributeMappingDto(List.of(new AttributeMappingDto.Entry("dept_cd", "deptCd", false)));

        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        assertThatCode(controller::current).doesNotThrowAnyException();
        assertThatThrownBy(() -> controller.save(body)).isInstanceOf(BusinessException.class);
        authenticateAs(QuviRole.ACCESS_ADMIN);
        assertThatThrownBy(() -> controller.save(body)).isInstanceOf(BusinessException.class);
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        assertThatCode(() -> controller.save(body)).doesNotThrowAnyException();
    }

    @Test
    void revertingARequestAttributeNameMappingItemIsSystemAdminOnly() {
        ResourcesRestorer restorer = new ResourcesRestorer(null, null, null, null, null, null, null, null, null,
                mock(AttributeMappingService.class), null);
        Map<String, Object> state = Map.of("attributeSource", "dept_cd", "attributeName", "deptCd", "multiValued", false);

        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        assertThatThrownBy(() -> restorer.restore(VersionItemKind.ATTRIBUTE_MAPPING, AttributeMappingService.versionKey("dept_cd"), state))
                .isInstanceOf(BusinessException.class);
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        assertThatCode(() -> restorer.restore(VersionItemKind.ATTRIBUTE_MAPPING, AttributeMappingService.versionKey("dept_cd"), state))
                .doesNotThrowAnyException();
    }

    private static SettingController settingController(SettingService settings) {
        return new SettingController(settings, null, mock(UniverseScopeGuard.class), null);
    }

    private static CheckpointVersionController checkpointController() {
        return new CheckpointVersionController(mock(CheckpointVersionService.class), mock(CheckpointRestoreService.class));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId("tester").userPwd("x").userNm("tester").build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
