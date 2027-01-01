package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.announcement.AnnouncementDto;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.dto.announcement.UpdateNoteDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.announcement.AnnouncementService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 지금 공지와 업데이트 내역 읽기는 로그인한 누구나(배너·chat), 목록·그룹과 쓰기는 Universe Admin·System Admin.
 * 업데이트 내역이 chat 에 서는지는 chat 화면의 자리 정책이 정한다 — 여기는 막지 않는다.
 */
@RestController
@RequestMapping("/announcement")
@RequiredArgsConstructor
public class AnnouncementController {

    private final AnnouncementService announcementService;

    @GetMapping
    public ResponseEntity<SuccessResponse<AnnouncementDto>> current() {
        return ResponseEntity.ok(SuccessResponse.success(announcementService.current()));
    }

    @GetMapping("/updates")
    public ResponseEntity<SuccessResponse<List<UpdateNoteDto>>> updates() {
        return ResponseEntity.ok(SuccessResponse.success(announcementService.updates()));
    }

    @GetMapping("/items")
    public ResponseEntity<SuccessResponse<List<AnnouncementRowDto>>> rows() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.rows()));
    }

    @PostMapping("/items")
    public ResponseEntity<SuccessResponse<AnnouncementItemDto>> create(@RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.create(
                longOf(body.get("groupId")), text(body, "level"), text(body, "message"),
                text(body, "startsAt"), text(body, "endsAt"), AuthContext.getCurrentUserId())));
    }

    @PostMapping("/items/{id}")
    public ResponseEntity<SuccessResponse<AnnouncementItemDto>> update(@PathVariable Long id,
                                                                       @RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.update(id,
                longOf(body.get("groupId")), text(body, "level"), text(body, "message"),
                text(body, "startsAt"), text(body, "endsAt"), AuthContext.getCurrentUserId())));
    }

    @PostMapping("/items/{id}/end")
    public ResponseEntity<SuccessResponse<AnnouncementItemDto>> end(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                announcementService.end(id, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/items/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        announcementService.delete(id);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @GetMapping("/groups")
    public ResponseEntity<SuccessResponse<List<AnnouncementGroupDto>>> groups() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.groups()));
    }

    @PostMapping("/groups")
    public ResponseEntity<SuccessResponse<AnnouncementGroupDto>> createGroup(@RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.createGroup(
                text(body, "name"), text(body, "template"), Boolean.TRUE.equals(body.get("collectInUpdates")),
                AuthContext.getCurrentUserId())));
    }

    @PostMapping("/groups/{id}")
    public ResponseEntity<SuccessResponse<AnnouncementGroupDto>> updateGroup(@PathVariable Long id,
                                                                             @RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(announcementService.updateGroup(id,
                text(body, "name"), text(body, "template"), Boolean.TRUE.equals(body.get("collectInUpdates")),
                AuthContext.getCurrentUserId())));
    }

    @PostMapping("/groups/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteGroup(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        announcementService.deleteGroup(id);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? null : value.toString();
    }

    // 화면의 select 는 값을 문자열로 싣는다 — 빈 문자열은 "그룹 없음"이다.
    private static Long longOf(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        return value instanceof Number n ? n.longValue() : Long.valueOf(value.toString());
    }
}
