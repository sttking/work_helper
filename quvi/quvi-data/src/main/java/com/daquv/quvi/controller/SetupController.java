package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.dto.setup.ContextRepairDto;
import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.dto.setup.SetupStateDto;
import com.daquv.quvi.dto.setup.SetupTableDto;
import com.daquv.quvi.dto.setup.TableSetupRequest;
import com.daquv.quvi.service.setup.SetupService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 첫 이용자가 아무것도 없는 상태에서 질문할 수 있는 상태까지 가는 표면.
 *
 * <p>전부 <b>자기 자신에 대해서만</b> 동작한다 — 대상 사용자를 인자로 받는 자리가 하나도 없다.
 * 그래서 역할 문턱을 따로 두지 않는다: 역할 없는 사람이 자기 Universe 를 처음 세우는 것이 이 표면의
 * 존재 이유이고, 두 번째부터는 서비스가 "이미 서 있다"로 거절한다.
 *
 * <p>이 표면을 여닫는 배포 토글은 없다. 설 자리가 없는 사람에게 여는 것이고, 배포가 기본 Universe 를
 * 정했다면({@code quvi.default-universe-id}) 그 배포에는 설 자리 없는 사람이 없어 아무도 여기
 * 도달하지 않는다 — 토글이 그 사실을 한 번 더 말할 필요가 없다.
 */
@Slf4j
@RestController
@RequestMapping("/setup")
@RequiredArgsConstructor
public class SetupController {

    private final SetupService setupService;

    @GetMapping("/state")
    public ResponseEntity<SuccessResponse<SetupStateDto>> state() {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.stateOf(AuthContext.getCurrentUserId())));
    }

    // ===== 1단계: DB Source =====

    @GetMapping("/db-types")
    public ResponseEntity<SuccessResponse<List<SetupService.DbTypeOption>>> dbTypes() {
        return ResponseEntity.ok(SuccessResponse.success(setupService.connectableDbTypes()));
    }

    @PostMapping("/datasource/test")
    public ResponseEntity<SuccessResponse<ConnectivityTestResult>> testDataSource(
            @Valid @RequestBody DataSourceSetupRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.testDataSource(AuthContext.getCurrentUserId(), request)));
    }

    @PostMapping("/datasource")
    public ResponseEntity<SuccessResponse<SetupStateDto>> connectDataSource(
            @Valid @RequestBody DataSourceSetupRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.connectDataSource(AuthContext.getCurrentUserId(), request)));
    }

    // ===== 2단계: 테이블 =====

    @GetMapping("/tables")
    public ResponseEntity<SuccessResponse<List<SetupTableDto>>> tables() {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.tables(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/tables")
    public ResponseEntity<SuccessResponse<SetupStateDto>> importTables(
            @Valid @RequestBody TableSetupRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.importTables(AuthContext.getCurrentUserId(),
                        request.tableNames(), request.tableComments(), request.domainNote())));
    }

    @PostMapping("/context/repair")
    public ResponseEntity<SuccessResponse<ContextRepairDto>> repairContext() {
        return ResponseEntity.ok(SuccessResponse.success(
                setupService.repairContext(AuthContext.getCurrentUserId())));
    }
}
