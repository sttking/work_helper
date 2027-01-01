package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportFolderDto;
import com.daquv.quvi.dto.report.ReportFolderView;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 보고서 목록의 폴더 — 사람이 자기 목록을 정리하는 층이다.
 *
 * <p><b>폴더는 보는 사람의 것이지 보고서의 것이 아니다.</b> 목록에는 남이 범위에 올린 공용 보고서도
 * 함께 뜨는데, 폴더가 보고서에 붙으면 남의 보고서를 정리하는 일이 남의 목록까지 바꾼다. 그래서
 * 배치는 사람마다 따로 들고, <b>가시성·권한을 전혀 건드리지 않는다</b> — 폴더에 넣어도 공유가 되지
 * 않고, 폴더를 지워도 보고서는 남는다.
 *
 * <p>text_store 한 칸에 JSON 으로 둔다 —
 * 걷어낼 때 enum 한 줄과 이 클래스, 그리고 엔드포인트만 지우면 된다. 한 칸을 읽고 고쳐 쓰므로 한
 * 사람이 두 창에서 동시에 고치면 늦게 쓴 쪽이 이긴다.
 *
 * <p>목록 순서(폴더 순서·보고서 순서)도 같은 칸에 산다 — 순서 역시 보는 사람이 정한 자리다.
 *
 * <p>함정: 보고서가 지워져도 그 배치는 남는다. 배치 map 은 사람마다 하나라 지우는 쪽에서 남들의
 * 칸까지 따라갈 수 없다 — 목록에 없는 id 는 화면이 무시하고, 그 자리는 다음 저장 때 씻긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportFolderService implements UserDeletionParticipant {

    private static final String FIELD = "body";
    /** 목록 한 줄에 들어가는 이름이다 — 설명을 적는 자리가 아니다. */
    private static final int MAX_NAME_LENGTH = 40;
    /** 한 칸에 담기는 JSON 의 상한. 이보다 많으면 폴더가 목록보다 길어진다. */
    private static final int MAX_FOLDERS = 50;
    /** 순서 한 줄의 상한. 목록에 뜨는 보고서 전부가 한 줄에 실린다. */
    private static final int MAX_ORDER = 5000;

    private final TextStoreService textStoreService;
    private final ReportRepository reportRepository;
    private final ReportAccessPolicy accessPolicy;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public ReportFolderView viewOf(String userId) {
        return read(userId);
    }

    @Transactional
    public ReportFolderView create(String userId, String name) {
        ReportFolderView view = read(userId);
        String trimmed = requireName(name);
        if (view.getFolders().size() >= MAX_FOLDERS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "폴더는 " + MAX_FOLDERS + "개까지 만들 수 있습니다.");
        }
        requireNameFree(view, trimmed, null);
        view.getFolders().add(new ReportFolderDto(newFolderId(), trimmed));
        return write(userId, view);
    }

    @Transactional
    public ReportFolderView rename(String userId, String folderId, String name) {
        ReportFolderView view = read(userId);
        ReportFolderDto folder = find(view, folderId);
        String trimmed = requireName(name);
        requireNameFree(view, trimmed, folderId);
        folder.setName(trimmed);
        return write(userId, view);
    }

    /** 계약: 폴더만 사라지고 그 안의 보고서는 배치만 풀린다. */
    @Transactional
    public ReportFolderView delete(String userId, String folderId) {
        ReportFolderView view = read(userId);
        find(view, folderId);
        view.getFolders().removeIf(f -> folderId.equals(f.getId()));
        view.getAssign().values().removeIf(folderId::equals);
        return write(userId, view);
    }

    /**
     * 계약: {@code folderId} 가 null·빈 값이면 폴더에서 뺀다(보고서를 묻지 않는다 — 지워진 보고서의 배치도 풀려야 한다).
     * 모르는 폴더나 부른 사람이 읽을 수 없는 보고서면 거절한다 — 없는 보고서와 같은 응답이다.
     * {@code reportIds} 는 옮긴 뒤의 순서 전부이고 null 이면 순서를 건드리지 않는다.
     */
    @Transactional
    public ReportFolderView assign(ReportActor actor, Long reportId, String folderId, List<Long> reportIds) {
        String userId = actor.userId();
        ReportFolderView view = read(userId);
        String key = String.valueOf(reportId);
        if (folderId == null || folderId.isBlank()) {
            view.getAssign().remove(key);
        } else {
            find(view, folderId);
            // 읽을 수 없는 보고서는 없는 것이다 — 아래 write 가 존재 여부로 배치를 거르므로, 여기서 막지 않으면
            // 응답에 남았는지로 남의 보고서가 있는지 알아낼 수 있다.
            accessPolicy.requireReadable(reportId, userId, actor.operator());
            view.getAssign().put(key, folderId);
        }
        // 배치와 자리를 한 번에 쓴다 — 둘로 나누면 뒤의 것이 실패했을 때 폴더만 바뀌고 자리는 엉뚱하다.
        if (reportIds != null) view.setOrder(requireOrder(reportIds));
        return write(userId, view);
    }

    /**
     * 폴더 순서를 바꾼다. 계약: 모르는 id 는 무시하고, 목록에 없던 폴더는 원래 순서대로 뒤에 붙는다 —
     * 다른 창에서 만든 폴더를 모르는 화면이 순서를 보내도 그 폴더가 사라지지 않는다.
     */
    @Transactional
    public ReportFolderView reorderFolders(String userId, List<String> folderIds) {
        ReportFolderView view = read(userId);
        Map<String, ReportFolderDto> byId = view.getFolders().stream()
                .collect(Collectors.toMap(ReportFolderDto::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        List<ReportFolderDto> arranged = new ArrayList<>();
        if (folderIds != null) {
            new LinkedHashSet<>(folderIds).forEach(id -> {
                ReportFolderDto folder = byId.remove(id);
                if (folder != null) arranged.add(folder);
            });
        }
        arranged.addAll(byId.values());
        view.setFolders(arranged);
        return write(userId, view);
    }

    private static List<Long> requireOrder(List<Long> reportIds) {
        List<Long> order = reportIds.stream().filter(Objects::nonNull).distinct().toList();
        if (order.size() > MAX_ORDER) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "순서는 보고서 " + MAX_ORDER + "개까지 저장할 수 있습니다.");
        }
        return new ArrayList<>(order);
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "폴더 이름을 입력해주세요.");
        }
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "폴더 이름은 " + MAX_NAME_LENGTH + "자 이하여야 합니다.");
        }
        return trimmed;
    }

    /** 같은 이름이 둘이면 목록에서 어느 쪽에 넣었는지 알 수 없다 — 고를 때 보이는 것이 이름뿐이다. */
    private static void requireNameFree(ReportFolderView view, String name, String exceptId) {
        boolean taken = view.getFolders().stream()
                .anyMatch(f -> !Objects.equals(f.getId(), exceptId) && f.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "같은 이름의 폴더가 이미 있습니다.");
        }
    }

    private static ReportFolderDto find(ReportFolderView view, String folderId) {
        return view.getFolders().stream()
                .filter(f -> Objects.equals(f.getId(), folderId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "없는 폴더입니다."));
    }

    /** 사용자 삭제 시 그 사람의 폴더 칸을 지운다 — 같은 id 로 다시 만든 계정이 전 사람의 배치를 보지 않도록. */
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        textStoreService.deleteByEntity(TextStoreEntityType.REPORT_FOLDER, userId);
    }

    private static String newFolderId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private ReportFolderView read(String userId) {
        String json = textStoreService.read(TextStoreEntityType.REPORT_FOLDER, userId, FIELD);
        if (json == null || json.isBlank()) return emptyView();
        try {
            ReportFolderView view = objectMapper.readValue(json, ReportFolderView.class);
            if (view.getFolders() == null) view.setFolders(new ArrayList<>());
            if (view.getAssign() == null) view.setAssign(new LinkedHashMap<>());
            if (view.getOrder() == null) view.setOrder(new ArrayList<>());
            return view;
        } catch (JsonProcessingException e) {
            // 읽을 수 없는 칸 때문에 보고서 목록이 안 뜨면 안 된다 — 폴더가 없는 것으로 친다.
            log.warn("[ReportFolder] 저장된 폴더를 읽을 수 없어 무시한다: {}", userId, e);
            return emptyView();
        }
    }

    private ReportFolderView write(String userId, ReportFolderView view) {
        // 실재하지 않는 폴더를 가리키던 배치는 여기서 씻긴다(폴더 삭제가 한 칸만 고치므로 남을 수 있다).
        List<String> ids = view.getFolders().stream().map(ReportFolderDto::getId).toList();
        view.getAssign().values().removeIf(id -> !ids.contains(id));
        // 지워진 보고서의 배치도 여기서 씻긴다 — 삭제는 남의 칸까지 따라가지 않으므로 각자의 다음 저장이 치운다.
        view.getAssign().keySet().retainAll(existingReportKeys(view.getAssign().keySet()));
        if (view.getFolders().isEmpty() && view.getAssign().isEmpty() && view.getOrder().isEmpty()) {
            textStoreService.deleteByEntity(TextStoreEntityType.REPORT_FOLDER, userId);
            return view;
        }
        try {
            textStoreService.write(TextStoreEntityType.REPORT_FOLDER, userId, FIELD,
                    objectMapper.writeValueAsString(view));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("보고서 폴더 직렬화 실패", e);
        }
        return view;
    }

    private Set<String> existingReportKeys(Set<String> keys) {
        List<Long> reportIds = keys.stream().map(ReportFolderService::parseReportId).filter(Objects::nonNull).toList();
        Set<String> existing = new HashSet<>();
        for (int i = 0; i < reportIds.size(); i += TextStoreService.IN_CHUNK) {
            reportRepository.findExistingIds(reportIds.subList(i, Math.min(i + TextStoreService.IN_CHUNK, reportIds.size())))
                    .forEach(id -> existing.add(String.valueOf(id)));
        }
        return existing;
    }

    private static Long parseReportId(String key) {
        try {
            return Long.valueOf(key);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ReportFolderView emptyView() {
        return new ReportFolderView(new ArrayList<>(), new LinkedHashMap<>(), new ArrayList<>());
    }
}
