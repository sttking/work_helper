package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.checkpoint.CheckpointRestoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionChain;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Resources Version · Users Version 의 표면 — 목록, 한 건, 시점의 모습, 항목 하나의 되돌리기.
 *
 * <p>읽는 사람: Resources 는 운영자·Access Admin(Assignment Condition 을 고친다)과 Auditor, Users 는 Access Admin 과
 * Auditor 다 — 그 정의를 고치는 사람과 기록을 읽기만 하는 사람. 되돌리기는 그 항목을 고치는 경로가 다시 판정한다.
 */
@RestController
@RequiredArgsConstructor
public class CheckpointVersionController {

    private final CheckpointVersionService versions;
    private final CheckpointRestoreService restoreService;

    @GetMapping("/resources-versions")
    public ResponseEntity<SuccessResponse<CheckpointVersionService.Page>> resources(
            @RequestParam(required = false) String group, @RequestParam(required = false) String q,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        requireReader(VersionChain.RESOURCES);
        return ResponseEntity.ok(SuccessResponse.success(versions.list(VersionChain.RESOURCES,
                new CheckpointVersionService.Filter(group, q, actor, from, to, null, true), sort, page, size)));
    }

    @GetMapping("/resources-versions/state")
    public ResponseEntity<SuccessResponse<List<CheckpointVersionService.PointItem>>> resourcesAt(
            @RequestParam Instant at, @RequestParam(required = false) String group) {
        requireReader(VersionChain.RESOURCES);
        return ResponseEntity.ok(SuccessResponse.success(versions.stateAt(VersionChain.RESOURCES, at, group)));
    }

    @GetMapping("/resources-versions/{id}")
    public ResponseEntity<SuccessResponse<CheckpointVersionService.EntryView>> resource(@PathVariable String id) {
        requireReader(VersionChain.RESOURCES);
        return ResponseEntity.ok(SuccessResponse.success(versions.detail(VersionChain.RESOURCES, id)));
    }

    @PostMapping("/resources-versions/{id}/restore")
    public ResponseEntity<SuccessResponse<CheckpointVersionService.EntryView>> restoreResource(@PathVariable String id) {
        // 바닥은 항목들을 고치는 문의 역할을 합친 것이다 — 항목마다의 권한은 ResourcesRestorer 가 그 고치는 문대로 다시 잰다.
        // Universe 운영으로 바닥을 올리면 Assignment Condition 을 고치는 Access Admin 이 그것을 되돌리지 못한다.
        AuthContext.requireAnyRole(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(restoreService.restore(VersionChain.RESOURCES, id)));
    }

    @GetMapping("/users-versions")
    public ResponseEntity<SuccessResponse<CheckpointVersionService.Page>> users(
            @RequestParam(required = false) String group, @RequestParam(required = false) String q,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        requireReader(VersionChain.USERS);
        return ResponseEntity.ok(SuccessResponse.success(versions.list(VersionChain.USERS,
                new CheckpointVersionService.Filter(group, q, actor, from, to), sort, page, size)));
    }

    @GetMapping("/users-versions/{id}")
    public ResponseEntity<SuccessResponse<CheckpointVersionService.EntryView>> user(@PathVariable String id) {
        requireReader(VersionChain.USERS);
        return ResponseEntity.ok(SuccessResponse.success(versions.detail(VersionChain.USERS, id)));
    }

    private static void requireReader(VersionChain chain) {
        if (chain == VersionChain.RESOURCES) {
            if (!AuthContext.hasUniverseAdminAccess()) AuthContext.requireAnyRole(QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR);
        } else {
            AuthContext.requireAnyRole(QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR);
        }
    }
}
