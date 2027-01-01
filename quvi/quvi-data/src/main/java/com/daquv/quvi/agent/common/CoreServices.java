package com.daquv.quvi.agent.common;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.TextStoreService;

public record CoreServices(
    NodeService nodeService,
    TextStoreService textStoreService,
    AuditLogService auditLogService,
    ToolCallGate toolCallGate,
    ToolResponseTuner toolResponseTuner
) {
    /** Tool Tuning 이 없는 자리(test·단독 표면). */
    public CoreServices(NodeService nodeService, TextStoreService textStoreService,
                        AuditLogService auditLogService, ToolCallGate toolCallGate) {
        this(nodeService, textStoreService, auditLogService, toolCallGate, ToolResponseTuner.NONE);
    }
}
