package com.daquv.quviagent.settings;

import java.time.Instant;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 어댑터 설정을 쓰는 길 — 화면의 컨트롤러와 대화의 설정 도구가 같이 지난다: 저장과 되돌리기마다 감사 한 줄. 누가 쓸 수 있는지는
 * {@link SettingPermissions#ORCHESTRATOR_ADAPTER_CONFIGURE} 로 부르는 쪽의 문이 정한다.
 */
@Service
public class OrchestratorAdapterOperations {

    private final OrchestratorAdapterSettingsService service;
    private final AuditLog audit;

    public OrchestratorAdapterOperations(OrchestratorAdapterSettingsService service, AuditLog audit) {
        this.service = service;
        this.audit = audit;
    }

    public OrchestratorAdapterSettingsService.View view(String adapter) {
        return service.view(adapter);
    }

    public OrchestratorAdapterSettingsService.View save(String person, String adapter,
                                                        OrchestratorAdapterSettingsService.Request request) {
        OrchestratorAdapterSettingsService.View saved = service.save(person, adapter, request);
        record(person, saved.adapter(), "saved");
        return saved;
    }

    public OrchestratorAdapterSettingsService.View restore(String person, String adapter) {
        OrchestratorAdapterSettingsService.View restored = service.clear(adapter);
        record(person, restored.adapter(), "restored");
        return restored;
    }

    private void record(String person, String adapter, String what) {
        audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.SETTING_CHANGED,
                "setting:orchestrator-adapters:" + adapter, null, what, null, null));
    }
}
