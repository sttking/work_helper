package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.dto.dbsource.ResultRowCapDto;
import com.daquv.quvi.dto.dbsource.StatementRulesDto;
import com.daquv.quvi.dto.dbsource.WriteSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.ConnectionTester;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.ResultRowCapService;
import com.daquv.quvi.service.sql.StatementRuleService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.rule.StatementRule;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * DB Source 카탈로그. 쓰기와 연결 테스트는 System Admin 의 일이다 — DB Source 는 Universe 를 가로질러 묶이므로
 * Universe Admin 이 고치면 남의 Universe 가 쓰는 접속을 바꾸거나, 테스트로 저장된 비밀번호를 고른 곳에 보낼 수
 * 있다. 첫 이용자가 자기 첫 DB Source 를 세우고 고치는 길은 여기가 아니라 설치 흐름({@code SetupService})이다.
 */
@Slf4j
@RestController
@RequestMapping("/db-connections")
@RequiredArgsConstructor
public class DbSourceController {

    private final DbSourceService dbConnectionService;
    private final UniverseService universeService;
    private final ConnectionTester connectionTester;
    private final ExecuteAsSettingService executeAsSettingService;
    private final WriteSettingService writeSettingService;
    private final StatementRuleService statementRuleService;
    private final ResultRowCapService resultRowCapService;

    /**
     * 기본은 활성 DbSource 만 — 이 응답을 그대로 선택지로 쓰는 화면들이 있어 비활성을 섞으면 고를 수
     * 없는 항목이 목록에 낀다. {@code includeInactive} 는 비활성까지 보여주므로 System Admin 전용이며,
     * 거기서 되살리는 경로가 {@code /{id}/activate} 다. System Admin 이 아니면 자기 Universe 가 묶은 것만 본다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<List<DbSourceResponseDto>>> getConnections(
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        String userId = AuthContext.getCurrentUserId();
        if (includeInactive) {
            AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
            return ResponseEntity.ok(SuccessResponse.success(dbConnectionService.getConnections(userId)));
        }
        if (!AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            return ResponseEntity.ok(SuccessResponse.success(
                    dbConnectionService.getActiveConnectionsInOwnUniverse(userId)));
        }
        return ResponseEntity.ok(SuccessResponse.success(dbConnectionService.getActiveConnections(userId)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<DbSourceResponseDto>> create(
            @RequestBody DbSource newConnection) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(
                dbConnectionService.createConnection(newConnection)));
    }

    /**
     * 계약: 비밀번호를 비우거나 {@code ****} 로 실으면 기존 값을 유지한다. 활성/비활성은 여기서
     * 안 바뀐다 — 전용 경로가 소유한다.
     */
    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<DbSourceResponseDto>> update(@PathVariable Long id,
            @RequestBody DbSource updated) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                dbConnectionService.updateConnection(userId, id, updated)));
    }

    @PostMapping("/{id}/activate")
    public ResponseEntity<SuccessResponse<DbSourceResponseDto>> activate(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(
                dbConnectionService.activateConnection(AuthContext.getCurrentUserId(), id)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<SuccessResponse<DbSourceResponseDto>> deactivate(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(
                dbConnectionService.deactivateConnection(AuthContext.getCurrentUserId(), id)));
    }

    /** 저장 전 좌표로 붙어 본다. {@code id} 를 함께 실으면 안 실린 비밀번호를 그 행에서 가져온다. */
    @PostMapping("/test")
    public ResponseEntity<SuccessResponse<ConnectivityTestResult>> test(
            @RequestBody DbSource draft,
            @RequestParam(required = false) Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(
                connectionTester.test(draft, id, AuthContext.getCurrentUserId())));
    }

    @GetMapping("/{id}/execute-as")
    public ResponseEntity<SuccessResponse<ExecuteAsSettingDto>> executeAs(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(executeAsSettingService.current(id)));
    }

    /** 계약: 켤 수 없는 조합(위임·BigQuery·전환 문장이 없는 방언)은 여기서 거부된다 — 실행 시점이 아니라. */
    @PostMapping("/{id}/execute-as")
    public ResponseEntity<SuccessResponse<ExecuteAsSettingDto>> saveExecuteAs(@PathVariable Long id,
            @RequestBody(required = false) ExecuteAsSettingDto body) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        DbSource connection = dbConnectionService.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return ResponseEntity.ok(SuccessResponse.success(executeAsSettingService.save(connection, body)));
    }

    @GetMapping("/{id}/writes")
    public ResponseEntity<SuccessResponse<WriteSettingDto>> writes(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(new WriteSettingDto(writeSettingService.current(id))));
    }

    /** 계약: 켤 수 없는 DB Source(위임 연결·파일 기반)는 여기서 거부된다. 켜짐을 빠뜨린 본문은 끄지 않고 거부한다. */
    @PostMapping("/{id}/writes")
    public ResponseEntity<SuccessResponse<WriteSettingDto>> saveWrites(@PathVariable Long id,
            @RequestBody(required = false) WriteSettingDto body) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        if (body == null || body.enabled() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "쓰기를 켤지 끌지(enabled)를 보내십시오.");
        }
        writeSettingService.save(id, body.enabled());
        return ResponseEntity.ok(SuccessResponse.success(new WriteSettingDto(writeSettingService.current(id))));
    }

    @GetMapping("/{id}/statement-rules")
    public ResponseEntity<SuccessResponse<StatementRulesDto>> statementRules(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(new StatementRulesDto(
                keysOf(statementRuleService.current(id)),
                Arrays.stream(StatementRule.values()).map(StatementRule::key).toList())));
    }

    /** 계약: 규칙 집합을 통째로 바꾼다. 모르는 키가 하나라도 있으면 아무것도 저장하지 않고 거부한다. 빈 목록은 모두 끈다. */
    @PostMapping("/{id}/statement-rules")
    public ResponseEntity<SuccessResponse<StatementRulesDto>> saveStatementRules(@PathVariable Long id,
            @RequestBody(required = false) StatementRulesDto body) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        if (body == null || body.rules() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "켜 둘 규칙(rules)의 목록을 보내십시오. 모두 끄려면 빈 목록입니다.");
        }
        return ResponseEntity.ok(SuccessResponse.success(
                new StatementRulesDto(keysOf(statementRuleService.save(id, body.rules())), null)));
    }

    @GetMapping("/{id}/result-row-cap")
    public ResponseEntity<SuccessResponse<ResultRowCapDto>> resultRowCap(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(new ResultRowCapDto(resultRowCapService.current(id))));
    }

    /**
     * 계약: 본문의 {@code cap} 으로 바꾼다 — {@code cap: null} 이 무제한이다. {@code cap} 을 빠뜨린 본문은 끄지 않고 거부한다: 보안
     * 요구로 건 상한이 빈 요청 하나로 풀리면 안 된다. 1 보다 작은 값과 정수가 아닌 값도 거부한다.
     */
    @PostMapping("/{id}/result-row-cap")
    public ResponseEntity<SuccessResponse<ResultRowCapDto>> saveResultRowCap(@PathVariable Long id,
            @RequestBody(required = false) JsonNode body) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        if (body == null || !body.has("cap")) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "결과 행 상한(cap)을 보내십시오. 무제한은 cap: null 입니다.");
        }
        JsonNode cap = body.get("cap");
        if (!cap.isNull() && !(cap.isIntegralNumber() && cap.canConvertToLong())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "결과 행 상한(cap)은 정수이거나 null 이어야 합니다.");
        }
        return ResponseEntity.ok(SuccessResponse.success(
                new ResultRowCapDto(resultRowCapService.save(id, cap.isNull() ? null : cap.asLong()))));
    }

    private static List<String> keysOf(Set<StatementRule> rules) {
        return rules.stream().map(StatementRule::key).toList();
    }

    /**
     * 이 DbSource 를 무는 Universe 들. 목록에서 "쓰이는 중" 표시의 근거이며, 비활성화가
     * 무엇을 끊는지 사람이 먼저 보게 한다.
     */
    @GetMapping("/{id}/universes")
    public ResponseEntity<SuccessResponse<List<Long>>> universes(@PathVariable Long id) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(
                universeService.universeIdsForDbConnection(id)));
    }
}
