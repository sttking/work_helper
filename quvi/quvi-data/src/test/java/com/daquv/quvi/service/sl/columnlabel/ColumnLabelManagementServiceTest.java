package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.dto.columnlabel.ColumnLabelCreateRequest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelUpdateRequest;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — column label 은 Universe 안의 데이터라, 그 안에서는 master 와 admin 의
 *          권한이 같다는 것을 잠근다. master 가 admin 과 갈리는 자리는 Universe 밖(사용자·API key
 *          발급, 감사 read)이지 Universe 데이터가 아니다:
 *          (1) **Query routing**: role 과 무관하게 자기 Universe + 옛 global 행 / Universe 없음 →
 *              옛 global 행만,
 *          (2) **Scope enforcement on create**: role 과 무관하게 지금 선 Universe 강제
 *              (request 의 universeId 무시), Universe 미해소면 생성 거부 — 새 global 행 차단,
 *          (3) **Scope immutability on update**: 누구도 소속을 못 바꾼다 — 재배정은 라벨을 남의
 *              Universe 로 옮기는 일이라 정당화되는 역할이 없다,
 *          (4) **Status workflow + filter**: bulkApprove 는 PENDING → ACTIVE, bulkReject 는
 *              아무 status → REJECTED, bulkDeactivate 는 ACTIVE → DEACTIVE. filter 누락 시
 *              운영자가 의도하지 않은 status transition 일어남,
 *          (5) **Audit trail**: bulkApprove / bulkReject 시 `reviewedBy` 에 현재 사용자 userId
 *              기록 (운영 추적 invariant),
 *          (6) **Soft delete**: `deleteColumnLabel` 은 row 삭제 아니라 status=DEACTIVE (이전
 *              승인 이력 보존).
 *
 *          <p>ColumnLabel 큐레이션은 콘솔 `/column-label` 로 이관돼 web 페이지·API 가 없다
 *          (콘솔 curation 카테고리). 즉 이 서비스는 quvi-data 쪽 승인 로직이며
 *          "web 전용 metadata" 가 아니다.
 */
@ExtendWith(MockitoExtension.class)
class ColumnLabelManagementServiceTest {

    @Mock
    private ColumnLabelRepository columnLabelRepository;

    @Mock
    private ColumnLabelService columnLabelService;

    @Mock
    private UniverseService universeService;

    @Mock
    private ColumnLabelHistoryService historyService;

    @InjectMocks
    private ColumnLabelManagementService columnLabelManagementService;

    private static final Long ADMIN_UNIVERSE_ID = 7L;
    private static final Long LABEL_UNIVERSE_ID = 3L;

    private User masterUser;
    private User adminUser;
    private ColumnLabelService.LabelScope adminScope;
    private ColumnLabel activeLabel;
    private ColumnLabel pendingLabel;

    @BeforeEach
    void setUp() {
        masterUser = User.builder()
                .userId("masteruser").userPwd(USER_PASSWORD).userNm("Master User").build();
        adminUser = UserFixtures.createSeparateAdminUser();

        adminScope = new ColumnLabelService.LabelScope(ADMIN_UNIVERSE_ID);

        activeLabel = ColumnLabel.builder()
                .id(1L)
                .columnName("revenue")
                .label("매출")
                .displayType("NUMBER")
                .universeId(LABEL_UNIVERSE_ID)
                .status(PromptStatus.ACTIVE)
                .build();

        pendingLabel = ColumnLabel.builder()
                .id(2L)
                .columnName("cost")
                .label("비용")
                .displayType("NUMBER")
                .universeId(LABEL_UNIVERSE_ID)
                .status(PromptStatus.PENDING)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ========================== getColumnLabelsByStatus ==========================

    /** master 도 Universe 안의 데이터는 admin 과 같게 본다 — 전 배포 목록을 받지 않는다. */
    @Test
    void testGetColumnLabelsByStatus_MasterUser_ScopedLikeAdmin() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(columnLabelService.resolveScope(masterUser.getUserId()))
                .thenReturn(new ColumnLabelService.LabelScope(LABEL_UNIVERSE_ID));
        when(columnLabelRepository.findByStatusAndUniverseId(PromptStatus.ACTIVE, LABEL_UNIVERSE_ID))
                .thenReturn(List.of(activeLabel));

        // When
        List<ColumnLabelDto> result = columnLabelManagementService.getColumnLabelsByStatus("ACTIVE");

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getColumnName()).isEqualTo("revenue");
        verify(columnLabelRepository).findByStatusAndUniverseId(PromptStatus.ACTIVE, LABEL_UNIVERSE_ID);
        verify(columnLabelRepository, never()).findByStatus(PromptStatus.ACTIVE);
    }

    @Test
    void testGetColumnLabelsByStatus_AdminUser_ReturnsOwnUniverseOnly() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        when(columnLabelService.resolveScope(adminUser.getUserId())).thenReturn(adminScope);
        when(columnLabelRepository.findByStatusAndUniverseId(PromptStatus.ACTIVE, ADMIN_UNIVERSE_ID))
                .thenReturn(List.of(activeLabel));

        // When
        List<ColumnLabelDto> result = columnLabelManagementService.getColumnLabelsByStatus("ACTIVE");

        // Then
        assertThat(result).hasSize(1);
        verify(columnLabelRepository).findByStatusAndUniverseId(PromptStatus.ACTIVE, ADMIN_UNIVERSE_ID);
    }

    /**
     * Universe 를 못 정하면 목록은 답이 없다 — 옛 전역 행으로도, 전 배포 목록으로도 대신하지 않는다.
     * 둘 다 "모름"을 "전 배포 공통"으로 승격시켜 남의 Universe 라벨을 화면에 올린다.
     */
    @Test
    void testGetColumnLabelsByStatus_NoUniverse_Throws() {
        // Given
        User scopelessUser = UserFixtures.createUser("nodomain");
        UserFixtures.setAuthentication(scopelessUser, UserFixtures.OPERATOR_ROLES);
        when(columnLabelService.resolveScope(scopelessUser.getUserId()))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        // When / Then
        assertThatThrownBy(() -> columnLabelManagementService.getColumnLabelsByStatus("ACTIVE"))
                .isInstanceOf(BusinessException.class);
        verify(columnLabelRepository, never()).findByStatus(PromptStatus.ACTIVE);
    }

    // ========================== getColumnLabel ==========================

    @Test
    void testGetColumnLabel_Found_ReturnsDto() {
        // Given
        when(columnLabelRepository.findById(1L)).thenReturn(Optional.of(activeLabel));

        // When
        ColumnLabelDto result = columnLabelManagementService.getColumnLabel(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getColumnName()).isEqualTo("revenue");
        assertThat(result.getLabel()).isEqualTo("매출");
        assertThat(result.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void testGetColumnLabel_NotFound_ThrowsException() {
        // Given
        when(columnLabelRepository.findById(999L)).thenReturn(Optional.empty());

        // When / Then
        assertThatThrownBy(() -> columnLabelManagementService.getColumnLabel(999L))
                .isInstanceOf(BusinessException.class);
    }

    // ========================== createColumnLabel ==========================

    /** master 도 request 가 실어 온 universeId 로는 못 꽂는다 — 지금 선 Universe 로만 생긴다. */
    @Test
    void testCreateColumnLabel_MasterUser_IgnoresRequestedUniverse() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        ColumnLabelCreateRequest request = new ColumnLabelCreateRequest();
        request.setColumnName("profit");
        request.setLabel("이익");
        request.setDisplayType("NUMBER");
        request.setUniverseId(9L);

        when(columnLabelService.resolveScope(masterUser.getUserId()))
                .thenReturn(new ColumnLabelService.LabelScope(LABEL_UNIVERSE_ID));
        when(columnLabelRepository.save(any(ColumnLabel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // When
        ColumnLabelDto result = columnLabelManagementService.createColumnLabel(request);

        // Then
        assertThat(result.getUniverseId()).isEqualTo(LABEL_UNIVERSE_ID);
        assertThat(result.getColumnName()).isEqualTo("profit");
    }

    /** Universe 가 안 정해지면 만들지 않는다 — global 행이 새로 생기는 유일한 문을 막는다. */
    @Test
    void testCreateColumnLabel_NoUniverse_Rejected() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        ColumnLabelCreateRequest request = new ColumnLabelCreateRequest();
        request.setColumnName("profit");
        request.setLabel("이익");
        request.setDisplayType("NUMBER");

        when(columnLabelService.resolveScope(adminUser.getUserId()))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        // When / Then
        assertThatThrownBy(() -> columnLabelManagementService.createColumnLabel(request))
                .isInstanceOf(BusinessException.class);
        verify(columnLabelRepository, never()).save(any(ColumnLabel.class));
    }

    @Test
    void testCreateColumnLabel_AdminUser_ForcesOwnScope() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        ColumnLabelCreateRequest request = new ColumnLabelCreateRequest();
        request.setColumnName("profit");
        request.setLabel("이익");
        request.setDisplayType("NUMBER");
        request.setUniverseId(999L);

        when(columnLabelService.resolveScope(adminUser.getUserId())).thenReturn(adminScope);
        when(columnLabelRepository.save(any(ColumnLabel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // When
        ColumnLabelDto result = columnLabelManagementService.createColumnLabel(request);

        // Then
        assertThat(result.getUniverseId()).isEqualTo(ADMIN_UNIVERSE_ID);
    }

    // ========================== updateColumnLabel ==========================

    @Test
    void testUpdateColumnLabel_UpdatesFields() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        ColumnLabelUpdateRequest request = new ColumnLabelUpdateRequest();
        request.setLabel("Updated Label");
        request.setDisplayType("TEXT");

        when(columnLabelRepository.findById(1L)).thenReturn(Optional.of(activeLabel));
        when(columnLabelRepository.save(any(ColumnLabel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // When
        ColumnLabelDto result = columnLabelManagementService.updateColumnLabel(1L, request);

        // Then
        assertThat(result.getLabel()).isEqualTo("Updated Label");
        assertThat(result.getDisplayType()).isEqualTo("TEXT");
    }

    /** 재배정은 누구에게도 없다 — master 도 라벨을 남의 Universe 로 옮기지 못한다. */
    @Test
    void testUpdateColumnLabel_MasterCannotChangeScope() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        ColumnLabelUpdateRequest request = new ColumnLabelUpdateRequest();
        request.setUniverseId(11L);

        when(columnLabelRepository.findById(1L)).thenReturn(Optional.of(activeLabel));
        when(columnLabelRepository.save(any(ColumnLabel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // When
        ColumnLabelDto result = columnLabelManagementService.updateColumnLabel(1L, request);

        // Then
        assertThat(result.getUniverseId()).isEqualTo(LABEL_UNIVERSE_ID);
    }

    /**
     * Purpose: invariant (보안) — admin 은 column label 의 범위 변경 불가. request 의
     *          universeId 를 무시하고 원래 범위를 유지한다. 변경 가능하면 admin 이 남의 Universe
     *          로 label 을 옮겨 그 Universe 답변에 영향 줄 수 있음 (data isolation breach).
     */
    @Test
    void testUpdateColumnLabel_AdminCannotChangeScope() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        ColumnLabelUpdateRequest request = new ColumnLabelUpdateRequest();
        request.setUniverseId(999L);

        when(columnLabelRepository.findById(1L)).thenReturn(Optional.of(activeLabel));
        when(columnLabelRepository.save(any(ColumnLabel.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // When
        ColumnLabelDto result = columnLabelManagementService.updateColumnLabel(1L, request);

        // Then
        assertThat(result.getUniverseId()).isEqualTo(LABEL_UNIVERSE_ID);
    }

    @Test
    void testUpdateColumnLabel_NotFound_ThrowsException() {
        // Given
        when(columnLabelRepository.findById(999L)).thenReturn(Optional.empty());
        ColumnLabelUpdateRequest request = new ColumnLabelUpdateRequest();

        // When / Then
        assertThatThrownBy(() -> columnLabelManagementService.updateColumnLabel(999L, request))
                .isInstanceOf(BusinessException.class);
    }

    // ========================== deleteColumnLabel ==========================

    @Test
    void testDeleteColumnLabel_DeactivatesAndSaves() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(columnLabelRepository.findById(1L)).thenReturn(Optional.of(activeLabel));

        // When
        columnLabelManagementService.deleteColumnLabel(1L);

        // Then
        assertThat(activeLabel.getStatus()).isEqualTo(PromptStatus.DEACTIVE);
        verify(columnLabelRepository).save(activeLabel);
    }

    @Test
    void testDeleteColumnLabel_NotFound_ThrowsException() {
        // Given
        when(columnLabelRepository.findById(999L)).thenReturn(Optional.empty());

        // When / Then
        assertThatThrownBy(() -> columnLabelManagementService.deleteColumnLabel(999L))
                .isInstanceOf(BusinessException.class);
    }

    // ========================== bulkApprove ==========================

    @Test
    void testBulkApprove_ApprovesOnlyPending() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(columnLabelService.resolveScope(masterUser.getUserId()))
                .thenReturn(new ColumnLabelService.LabelScope(LABEL_UNIVERSE_ID));
        when(columnLabelRepository.findByIdInAndUniverseId(List.of(1L, 2L), LABEL_UNIVERSE_ID))
                .thenReturn(List.of(activeLabel, pendingLabel));
        saveReturnsItsArgument();

        // When
        int count = columnLabelManagementService.bulkApprove(List.of(1L, 2L));

        // Then
        assertThat(count).isEqualTo(1);
        assertThat(pendingLabel.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(pendingLabel.getReviewedBy()).isEqualTo("masteruser");
        assertThat(activeLabel.getStatus()).isEqualTo(PromptStatus.ACTIVE); // 변경 없음
    }

    // ========================== bulkReject ==========================

    @Test
    void testBulkReject_RejectsPendingAndActive() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(columnLabelService.resolveScope(masterUser.getUserId()))
                .thenReturn(new ColumnLabelService.LabelScope(LABEL_UNIVERSE_ID));
        when(columnLabelRepository.findByIdInAndUniverseId(List.of(1L, 2L), LABEL_UNIVERSE_ID))
                .thenReturn(List.of(activeLabel, pendingLabel));
        saveReturnsItsArgument();

        // When
        int count = columnLabelManagementService.bulkReject(List.of(1L, 2L));

        // Then
        assertThat(count).isEqualTo(2);
        assertThat(activeLabel.getStatus()).isEqualTo(PromptStatus.REJECTED);
        assertThat(pendingLabel.getStatus()).isEqualTo(PromptStatus.REJECTED);
        assertThat(activeLabel.getReviewedBy()).isEqualTo("masteruser");
    }

    // ========================== bulkDeactivate ==========================

    @Test
    void testBulkDeactivate_DeactivatesOnlyActive() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(columnLabelService.resolveScope(masterUser.getUserId()))
                .thenReturn(new ColumnLabelService.LabelScope(LABEL_UNIVERSE_ID));
        when(columnLabelRepository.findByIdInAndUniverseId(List.of(1L, 2L), LABEL_UNIVERSE_ID))
                .thenReturn(List.of(activeLabel, pendingLabel));
        saveReturnsItsArgument();

        // When
        int count = columnLabelManagementService.bulkDeactivate(List.of(1L, 2L));

        // Then
        assertThat(count).isEqualTo(1);
        assertThat(activeLabel.getStatus()).isEqualTo(PromptStatus.DEACTIVE);
        assertThat(pendingLabel.getStatus()).isEqualTo(PromptStatus.PENDING); // 변경 없음
    }

    // bulk 는 바뀐 행을 save 가 돌려준 모습으로 낸다 — mock 의 기본값 null 이면 거기서 멈춘다
    private void saveReturnsItsArgument() {
        when(columnLabelRepository.save(any(ColumnLabel.class))).thenAnswer(inv -> inv.getArgument(0));
    }
}
