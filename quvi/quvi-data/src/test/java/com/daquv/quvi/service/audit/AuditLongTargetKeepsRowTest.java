package com.daquv.quvi.service.audit;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 칸 폭보다 긴 대상·조작·행위자·사유·요약을 실은 Audit Log 도 DB 에 한 줄로 남고, 각 값은 칸 폭을
 * UTF-8 바이트로 잰 길이 안으로 잘린다(칸 폭을 바이트로 재는 DB 에서도 들어간다).
 *
 * <p>incident (2026-10-14): PR 제목이 긴 Branch 의 쓰기는 대상 이름이 500자를 넘어 저장이 실패했고,
 * 실패를 삼키는 기록 경로 때문에 그 조작의 줄이 아무 표시 없이 사라졌다.
 *
 * Rule: AU-C1
 */
class AuditLongTargetKeepsRowTest extends BaseIntegrationTest {

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void PR_제목이_600자인_Branch_의_쓰기도_한_줄로_남는다() {
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        LayerVersion branch = LayerVersion.builder().branchName("활동고객").build();
        branch.openPullRequest("가".repeat(600), null, "alice", LocalDateTime.now());
        when(versions.findById(41L)).thenReturn(Optional.of(branch));
        AuditTargetNamer namer = new AuditTargetNamer(mock(SemanticTableRepository.class),
                mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
                mock(SemanticColumnRepository.class), versions, mock(SettingService.class),
                mock(QueryGuardRuleRepository.class));
        String target = namer.nameOf("/semantic-layer/versions/41/pr", null).orElseThrow();
        String actor = "long-" + UUID.randomUUID();

        auditLogService.recordAs(actor, "POST /semantic-layer/versions/41/pr", target, true, null, null);

        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10)).getContent();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getTarget()).startsWith("Branch 활동고객").endsWith("…");
        assertThat(utf8Bytes(rows.get(0).getTarget())).isLessThanOrEqualTo(500);
    }

    @Test
    void 한글_600자_대상은_UTF8_500바이트_안으로_잘린다() {
        String actor = "kr-" + UUID.randomUUID();

        auditLogService.recordAs(actor, "조작".repeat(150), "모".repeat(600), false, "사유".repeat(600),
                "요약".repeat(1200));

        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 10)).getContent();
        assertThat(rows).hasSize(1);
        AuditLog row = rows.get(0);
        // 칸 폭이 바이트인 DB(Oracle)에서도 들어가는 길이다 — H2 는 글자로 재므로 여기서 바이트를 직접 센다.
        assertThat(row.getTarget()).endsWith("…");
        assertThat(utf8Bytes(row.getTarget())).isLessThanOrEqualTo(500);
        assertThat(utf8Bytes(row.getAction())).isLessThanOrEqualTo(200);
        assertThat(utf8Bytes(row.getReason())).isLessThanOrEqualTo(1000);
        assertThat(utf8Bytes(row.getRequestSummary())).isLessThanOrEqualTo(2000);
    }

    private static int utf8Bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    void 칸_폭을_넘는_조작과_행위자도_잘려서_남는다() {
        String actor = "cut-" + UUID.randomUUID() + "x".repeat(110);

        auditLogService.recordAs(actor, "v".repeat(300), "t", true, null, null);

        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(actor.substring(0, 100), PageRequest.of(0, 10))
                .getContent();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getAction()).hasSize(200);
    }
}
