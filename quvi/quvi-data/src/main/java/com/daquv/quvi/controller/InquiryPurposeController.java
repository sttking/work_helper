package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeInquiryDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeQuestionDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeUndeclaredDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeService;
import com.daquv.quvi.service.sql.TableExportWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** 조회 목적 — 사람이 고르는 길, Universe 설정, 고른 기록 읽기. 모두 부른 사람이 선 Universe 의 것이다. */
@RestController
@RequestMapping("/inquiry-purpose")
@RequiredArgsConstructor
public class InquiryPurposeController {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final InquiryPurposeService inquiryPurposeService;
    private final SettingService settingService;

    /** 화면이 목적 창을 띄울지 정하는 값 — 누구나 자기 Universe 의 것을 읽는다. */
    @GetMapping
    public ResponseEntity<SuccessResponse<InquiryPurposePolicy>> policy() {
        return ResponseEntity.ok(SuccessResponse.success(
                inquiryPurposeService.policyForUser(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/choices")
    public ResponseEntity<SuccessResponse<InquiryPurposeChoiceDto>> choose(@RequestBody Map<String, Object> body) {
        String code = body.get("code") instanceof String s ? s : null;
        String reason = body.get("reason") instanceof String s ? s : null;
        return ResponseEntity.ok(SuccessResponse.success(
                inquiryPurposeService.choose(AuthContext.getCurrentUserId(), code, reason)));
    }

    /** 나중에 선언하는 Universe 에서 본인이 목적 없이 받은 조회, 최근 것부터. */
    @GetMapping("/undeclared")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> undeclared(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(SuccessResponse.success(
                pageOf(inquiryPurposeService.undeclaredOf(AuthContext.getCurrentUserId(), page, size))));
    }

    /** 본인이 목적 없이 받은 조회 여럿에 목적 하나를 달아 줄 하나를 더한다 — 하나라도 본인의 선언 없는 조회가 아니면 아무것도 쓰지 않는다. */
    @PostMapping("/declarations")
    public ResponseEntity<SuccessResponse<InquiryPurposeChoiceDto>> declare(@RequestBody Map<String, Object> body) {
        String code = body.get("code") instanceof String s ? s : null;
        String reason = body.get("reason") instanceof String s ? s : null;
        List<String> keys = new ArrayList<>();
        if (body.get("keys") instanceof List<?> list) {
            for (Object key : list) {
                if (!(key instanceof String k)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "keys 는 문자열 목록입니다.");
                }
                keys.add(k);
            }
        }
        return ResponseEntity.ok(SuccessResponse.success(
                inquiryPurposeService.declare(AuthContext.getCurrentUserId(), code, reason, keys)));
    }

    /** 기간에 이 Universe 사람들이 선언 없이 받은 조회 — 기록을 읽는 사람의 화면. */
    @GetMapping("/undeclared-record")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> undeclaredRecord(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(pageOf(
                inquiryPurposeService.undeclaredRecord(universe(), from, to, userId, page, size))));
    }

    @GetMapping("/settings")
    public ResponseEntity<SuccessResponse<InquiryPurposePolicy>> settings() {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(inquiryPurposeService.policyOf(universe())));
    }

    @PostMapping("/settings")
    public ResponseEntity<SuccessResponse<InquiryPurposePolicy>> writeSettings(@RequestBody InquiryPurposePolicy body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(inquiryPurposeService.writePolicy(universe(), body)));
    }

    @GetMapping("/choices")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> choices(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String code,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(pageOf(
                inquiryPurposeService.search(universe(), from, to, userId, code, page, size))));
    }

    /** @param choiceIds 쉼표로 이은 고른 기록 id */
    @GetMapping("/questions")
    public ResponseEntity<SuccessResponse<List<InquiryPurposeQuestionDto>>> questions(@RequestParam String choiceIds) {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(
                inquiryPurposeService.questions(universe(), parseIds(choiceIds))));
    }

    /** @param choiceIds 쉼표로 이은 고른 기록 id */
    @GetMapping("/inquiries")
    public ResponseEntity<SuccessResponse<List<InquiryPurposeInquiryDto>>> inquiries(@RequestParam String choiceIds) {
        requireReader();
        return ResponseEntity.ok(SuccessResponse.success(
                inquiryPurposeService.inquiries(universe(), parseIds(choiceIds))));
    }

    /** 질문 하나·질문이 아닌 조회 하나가 각각 한 줄이고, 아래에 아무것도 없이 고르기만 한 기록도 한 줄이다. */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String code,
            @RequestParam(defaultValue = "xlsx") String format) {
        requireReader();
        Long universeId = universe();
        List<InquiryPurposeChoiceDto> choices = inquiryPurposeService.exportChoices(universeId, from, to, userId, code);
        Map<Long, List<InquiryPurposeQuestionDto>> byChoice = inquiryPurposeService
                .questions(universeId, choices.stream().map(InquiryPurposeChoiceDto::id).toList()).stream()
                .collect(Collectors.groupingBy(InquiryPurposeQuestionDto::choiceId, LinkedHashMap::new,
                        Collectors.toList()));

        Map<Long, List<InquiryPurposeInquiryDto>> inquiriesByChoice = inquiryPurposeService
                .inquiries(universeId, choices.stream().map(InquiryPurposeChoiceDto::id).toList()).stream()
                .collect(Collectors.groupingBy(InquiryPurposeInquiryDto::choiceId, LinkedHashMap::new,
                        Collectors.toList()));

        // 질문 줄의 앞 열은 그대로다 — 이미 이 파일을 읽는 쪽이 깨지지 않게 새 열은 뒤에 붙인다.
        List<String> columns = List.of("chosen_at", "user_id", "purpose_code", "purpose_name", "reason", "channel",
                "client_ip", "question_at", "workflow_id", "status", "question", "kind", "inquiry_at", "file_format");
        List<String> names = List.of("고른 시각", "사용자", "목적 코드", "목적", "이용 사유", "채널", "접속 IP", "질문 시각",
                "Workflow", "상태", "질문", "종류", "조회 시각", "파일 형식");
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            headers.put(columns.get(i), names.get(i));
        }
        TableExportWriter writer = TableExportWriter.of(format, "inquiry-purpose", headers);
        try {
            writer.onHeader(columns.stream().map(c -> new ColumnHeader(c, ColumnType.VARCHAR)).toList());
            List<Object[]> batch = new ArrayList<>();
            for (InquiryPurposeChoiceDto c : choices) {
                List<InquiryPurposeQuestionDto> qs = byChoice.getOrDefault(c.id(), List.of());
                List<InquiryPurposeInquiryDto> others = inquiriesByChoice.getOrDefault(c.id(), List.of());
                if (qs.isEmpty() && others.isEmpty()) {
                    batch.add(line(c, (InquiryPurposeQuestionDto) null));
                }
                qs.forEach(q -> batch.add(line(c, q)));
                others.forEach(i -> batch.add(line(c, i)));
            }
            writer.onBatch(batch);
            byte[] bytes = writer.finish();
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(writer.contentType()))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename("inquiry-purpose." + writer.extension()).build().toString())
                    .body(bytes);
        } catch (RuntimeException e) {
            writer.discard();
            throw e;
        } catch (Exception e) {
            writer.discard();
            throw new IllegalStateException("조회 목적 기록을 파일로 쓰지 못했다", e);
        }
    }

    private static Object[] line(InquiryPurposeChoiceDto c, InquiryPurposeQuestionDto q) {
        return new Object[] {time(c.chosenAt()), c.userId(), c.code(), c.name(), c.reason(), c.channel(),
                c.clientIp(), q == null ? null : time(q.startedAt()), q == null ? null : q.workflowId(),
                q == null ? null : q.status(), q == null ? null : q.question(), q == null ? null : "QUESTION",
                q == null ? null : time(q.startedAt()), null};
    }

    private static Object[] line(InquiryPurposeChoiceDto c, InquiryPurposeInquiryDto i) {
        return new Object[] {time(c.chosenAt()), c.userId(), c.code(), c.name(), c.reason(), c.channel(),
                c.clientIp(), null, i.workflowId(), null, null, i.kind(), time(i.occurredAt()), i.fileFormat()};
    }

    private static Map<String, Object> pageOf(Page<?> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("content", rows.getContent());
        out.put("totalElements", rows.getTotalElements());
        out.put("page", rows.getNumber());
        out.put("size", rows.getSize());
        return out;
    }

    private static String time(LocalDateTime t) {
        return t == null ? null : t.format(TIME);
    }

    // 읽는 사람은 Universe 를 운영하는 사람과 점검하는 사람이다 — 그 Universe 에 선 사람의 것만 읽는다.
    private static void requireReader() {
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.AUDITOR);
        }
    }

    private Long universe() {
        return settingService.universeIdOf(AuthContext.getCurrentUserId());
    }

    private static List<Long> parseIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        try {
            return Arrays.stream(csv.split(",")).map(String::strip).filter(s -> !s.isEmpty()).map(Long::valueOf)
                    .filter(Objects::nonNull).limit(500).toList();
        } catch (NumberFormatException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "choiceIds 는 숫자 id 를 쉼표로 잇습니다.");
        }
    }
}
