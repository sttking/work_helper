package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.dbbrowse.ColumnStatsDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseTablesDto;
import com.daquv.quvi.dto.dbbrowse.ShapedSqlDto;
import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.dbbrowse.SqlQueryRequest;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TableExportRequest;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.dbbrowse.TableRemarkRequest;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.util.ContentDispositions;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;

/**
 * chat 사용자용 DB 탐색. 대상 소스는 {@code universeSourceId}(binding)로 지목하고, 생략하면 서버가
 * 기본 좌표를 고른다({@link DbBrowseService}). <b>connectionId 는 여전히 받지 않는다</b> — binding 은
 * 호출자의 Universe 와 대조할 수 있지만 connectionId 는 카탈로그 전역 값이라 대조할 대상이 없다.
 * 임의 DbSource 를 connectionId 로 지정하는 표면은 {@code /introspection}
 * ({@link InformationSchemaController}) 쪽이고, 그쪽은 SecurityConfig 에서 Universe Admin·System Admin 으로 닫혀 있다 —
 * 그 밖의 사람이 닿는 경로는 이 컨트롤러뿐이다.
 */
@Slf4j
@RestController
@RequestMapping("/db-browse")
@RequiredArgsConstructor
public class DbBrowseController {

    private final DbBrowseService dbBrowseService;

    /** 화면의 소스 선택 목록 — 호출자의 Universe 가 묶은 DB 소스. */
    @GetMapping("/sources")
    public ResponseEntity<SuccessResponse<List<DbBrowseSourceDto>>> getSources() {
        return ResponseEntity.ok(SuccessResponse.success(
                dbBrowseService.listSources(AuthContext.getCurrentUserId())));
    }

    @GetMapping("/tables")
    public ResponseEntity<SuccessResponse<DbBrowseTablesDto>> getTables(
            @RequestParam(required = false) Long universeSourceId,
            @RequestParam(required = false) String schema) {
        return ResponseEntity.ok(SuccessResponse.success(
                dbBrowseService.listTables(AuthContext.getCurrentUserId(), universeSourceId, schema)));
    }

    /** 테이블 비고 — 읽기는 목록({@code /tables})에 실려 모두에게, 쓰기는 Universe Admin·System Admin. */
    @PostMapping("/table-remark")
    public ResponseEntity<SuccessResponse<String>> saveTableRemark(@RequestBody TableRemarkRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                dbBrowseService.saveTableRemark(AuthContext.getCurrentUserId(), request)));
    }

    /**
     * 조회지만 POST 다 — 컬럼 필터가 "컬럼 N개 × 값 M개" 구조라 쿼리스트링에 실으면 값 이스케이프와
     * URL 길이가 문제가 된다({@link TablePreviewRequest}).
     */
    @PostMapping("/preview")
    public ResponseEntity<SuccessResponse<TablePreviewDto>> preview(
            @RequestBody TablePreviewRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                dbBrowseService.preview(AuthContext.getCurrentUserId(), request)));
    }

    @GetMapping("/column-stats")
    public ResponseEntity<SuccessResponse<ColumnStatsDto>> columnStats(
            @RequestParam String table,
            @RequestParam String column,
            @RequestParam(required = false) Long universeSourceId,
            @RequestParam(required = false) String schema) {
        return ResponseEntity.ok(SuccessResponse.success(dbBrowseService.columnStats(
                AuthContext.getCurrentUserId(), universeSourceId, schema, table, column)));
    }

    /** SQL 편집기 실행. SELECT-only·단일 statement·RLS 는 service 가 판정한다. */
    @PostMapping("/query")
    public ResponseEntity<SuccessResponse<SqlQueryResultDto>> query(
            @RequestBody SqlQueryRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(dbBrowseService.query(
                AuthContext.getCurrentUserId(), request.universeSourceId(),
                request.sql(), request.limit())));
    }

    /** 편집기가 돌릴 문장을 요청자의 Access Rule 까지 걸어 보인다 — 표시 전용이고 실행하지 않는다. */
    @PostMapping("/shaped-sql")
    public ResponseEntity<SuccessResponse<ShapedSqlDto>> shapedSql(
            @RequestBody SqlQueryRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(dbBrowseService.shapedSql(
                AuthContext.getCurrentUserId(), request.universeSourceId(), request.sql())));
    }

    /**
     * 테이블 데이터 내려받기(CSV/xlsx). 응답이 JSON 이 아니라 파일이라 {@code SuccessResponse} 로
     * 감싸지 않는다 — 브라우저가 그대로 저장한다.
     */
    @PostMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(@RequestBody TableExportRequest request) {
        return attachment(dbBrowseService.export(AuthContext.getCurrentUserId(), request));
    }

    /**
     * SQL 조회 결과 내려받기(CSV/xlsx). 화면에 온 결과를 파일로 바꾸는 것이 아니라 SQL 을 다시 실행한다
     * — 화면 결과는 표시 상한까지 잘려 있어 그것으로 만든 파일은 "전체" 가 아니다.
     */
    @PostMapping("/export-query")
    public ResponseEntity<StreamingResponseBody> exportQuery(@RequestBody SqlExportRequest request) {
        return attachment(dbBrowseService.exportQuery(AuthContext.getCurrentUserId(), request));
    }

    private static ResponseEntity<StreamingResponseBody> attachment(DbBrowseService.Export file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(file.filename()))
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.body());
    }
}
