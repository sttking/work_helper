package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 사람이 승인한 ExecuteSql 쓰기가 조회 목적 확인에서 거절되면 그 거절은 첫 호출처럼 Audit Log 한 줄이
 * 되고, 물음이 다시 답할 수 있게 {@link BusinessException} 이 그대로 나간다.
 *
 * Rule: IP-C3
 */
class ApprovedWriteRefusedByPurposeIsAuditedTest {

    private static final String USER = "operator-1";
    private static final String REFUSAL = "이 Universe 는 조회 목적을 고른 뒤에 질문할 수 있습니다.";

    @Test
    void aRefusedApprovedWriteLeavesAnAuditLineAndTheRefusalStaysCatchable() {
        AuditLogService audit = mock(AuditLogService.class);
        SettingService settings = mock(SettingService.class);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        InquiryPurposeGate purposeRequired = (userId, attributes) -> {
            throw new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED, REFUSAL);
        };
        McpDataPlaneService service = spy(new McpDataPlaneService(null, null, settings, null, policy, JsonMappers.DEFAULT, null, audit, purposeRequired));
        doReturn(true).when(service).executeSqlOpenTo(USER);
        McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());

        assertThatThrownBy(() -> service.runApprovedWrite(session, USER, Map.of("sql", "DELETE FROM t")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo(REFUSAL);
                });

        verify(audit).recordAs(eq(USER), eq("tool.ExecuteSql"), any(), eq(false), eq(REFUSAL), any());
    }
}
