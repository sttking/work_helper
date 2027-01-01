package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaListDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/introspection")
@RequiredArgsConstructor
public class InformationSchemaController {

    private final InformationSchemaService informationSchemaService;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping("/tables")
    public ResponseEntity<SuccessResponse<List<DbTableMetadataDto>>> getTables(
            @RequestParam Long connectionId,
            @RequestParam(required = false) String schema) {
        scopeGuard.requireConnection(connectionId);
        List<DbTableMetadataDto> tables = informationSchemaService.getTables(connectionId, schema);
        return ResponseEntity.ok(SuccessResponse.success(tables));
    }

    @GetMapping("/schemas")
    public ResponseEntity<SuccessResponse<DbSchemaListDto>> getSchemas(@RequestParam Long connectionId) {
        scopeGuard.requireConnection(connectionId);
        return ResponseEntity.ok(SuccessResponse.success(informationSchemaService.getSchemas(connectionId)));
    }

    @GetMapping("/columns")
    public ResponseEntity<SuccessResponse<List<DbColumnMetadataDto>>> getColumns(
            @RequestParam Long connectionId,
            @RequestParam String tableName,
            @RequestParam(required = false) String schema) {
        scopeGuard.requireConnection(connectionId);
        List<DbColumnMetadataDto> columns = informationSchemaService.getColumns(connectionId, tableName, schema);
        return ResponseEntity.ok(SuccessResponse.success(columns));
    }

    @GetMapping("/default-schema")
    public ResponseEntity<SuccessResponse<String>> getDefaultSchema(
            @RequestParam Long connectionId) {
        scopeGuard.requireConnection(connectionId);
        return ResponseEntity.ok(SuccessResponse.success(
                informationSchemaService.getDefaultSchema(connectionId)));
    }

    @GetMapping("/default-catalog")
    public ResponseEntity<SuccessResponse<String>> getDefaultCatalog(
            @RequestParam Long connectionId) {
        scopeGuard.requireConnection(connectionId);
        return ResponseEntity.ok(SuccessResponse.success(
                informationSchemaService.getDefaultCatalog(connectionId)));
    }
}
