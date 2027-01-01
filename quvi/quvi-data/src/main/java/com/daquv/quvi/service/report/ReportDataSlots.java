package com.daquv.quvi.service.report;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportDraftRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.ReportValueSlotRepository;
import com.daquv.quvi.repository.ReportViewerSlotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 보고서 dataset 칸의 짧은 값과 등록 — 어느 칸이 누구의 것이고 언제 어느 문장으로 쓰였고 그 실행에 권한 셰이핑 고지가 붙었나. 칸의
 * 행·문서는 text_store 에 있고 {@link ReportDataStorageService} 가 다룬다. 시각은 UTC 로 둔다. 호출자 트랜잭션에서 돈다.
 */
@Component
@RequiredArgsConstructor
public class ReportDataSlots {

    private final ReportRepository reportRepository;
    private final ReportDraftRepository draftRepository;
    private final ReportViewerSlotRepository viewerRepository;
    private final ReportValueSlotRepository valueRepository;

    /** 값 칸 하나 — {@code owner} 는 보고서 id 이거나 {@link ReportDataStorageService#DRAFT_VALUE_KEY} 를 붙인 초안 id 다. */
    public record ValueSlot(String owner, String userId, int datasetIdx) {

        /** text_store 의 entity id — 배포에 저장된 모양이라 바꾸지 않는다. */
        public String entityId() {
            return owner + ":" + userId + ":" + datasetIdx;
        }
    }

    // ---- 소유자 스냅샷

    // 다시 쓴 스냅샷은 앞 실행의 고지를 버린다 — 이번 실행의 고지는 ownerNotices 가 뒤이어 적는다.
    void snapshotWritten(Long reportId, Instant at) {
        reportRepository.setSnapshot(reportId, utc(at), null);
    }

    Instant snapshotWrittenAt(Long reportId) {
        return instant(reportRepository.snapshotWrittenAtOf(reportId));
    }

    void ownerNotices(Long reportId, String notices) {
        reportRepository.setAccessNotices(reportId, notices);
    }

    String ownerNotices(Long reportId) {
        return reportRepository.accessNoticesOf(reportId);
    }

    // ---- 초안

    /**
     * 이 사람이 쓸 수 있는 초안이면 이 사람의 것으로 적고 쓰기 시각을 {@code at} 으로 둔다. {@code ownerUserId} 가 null 이면 소유자가 없는
     * 초안에만 쓸 수 있고 소유자를 적지 않는다.
     *
     * @throws BusinessException NOT_AUTHORIZED — 다른 사람의 초안이거나, 같은 id 를 동시에 처음 쓴 다른 쪽이 이겼다
     */
    void claimDraft(String draftId, String ownerUserId, Instant at) {
        LocalDateTime when = utc(at);
        if (draftRepository.touch(draftId, ownerUserId, when) == 1) {
            return;
        }
        if (draftRepository.existsByDraftId(draftId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        try {
            draftRepository.insert(draftId, ownerUserId, when);
        } catch (DataIntegrityViolationException raced) {
            // 같은 id 를 동시에 처음 쓴 쪽이 여럿이면 기본키가 하나를 고르고 나머지는 거절된다 — 같은 사람이어도 그렇다. 진 쪽의
            // 트랜잭션은 이어 쓸 수 없다(PostgreSQL 은 충돌한 트랜잭션을 통째로 무른다).
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    String draftOwner(String draftId) {
        return draftRepository.ownerOf(draftId);
    }

    Instant draftWrittenAt(String draftId) {
        return instant(draftRepository.writtenAtOf(draftId));
    }

    List<String> draftsWrittenBefore(Instant before, int limit) {
        return draftRepository.findWrittenBefore(utc(before), PageRequest.of(0, limit));
    }

    /** 대소문자까지 같은 id 가 소유한 초안만. */
    List<String> draftsOwnedBy(String userId) {
        return draftRepository.findByOwner(userId).stream()
                .filter(pair -> userId.equals(pair[1]))
                .map(pair -> (String) pair[0])
                .toList();
    }

    void forgetDraft(String draftId) {
        draftRepository.deleteByDraftId(draftId);
    }

    // ---- 사람 칸

    void viewerWritten(Long reportId, String userId, String srcStamp, String notices, Instant at) {
        if (viewerRepository.update(reportId, userId, srcStamp, utc(at), notices) == 0) {
            viewerRepository.insert(reportId, userId, srcStamp, utc(at), notices);
        }
    }

    String viewerNotices(Long reportId, String userId) {
        return viewerRepository.accessNoticesOf(reportId, userId);
    }

    String viewerSrcStamp(Long reportId, String userId) {
        return viewerRepository.srcStampOf(reportId, userId);
    }

    Instant viewerWrittenAt(Long reportId, String userId) {
        return instant(viewerRepository.writtenAtOf(reportId, userId));
    }

    List<String> viewersOf(Long reportId) {
        return viewerRepository.findUserIds(reportId);
    }

    /** 대소문자까지 같은 id 의 칸만. */
    List<Long> reportsViewedBy(String userId) {
        return viewerRepository.findPairsByUserId(userId).stream()
                .filter(pair -> userId.equals(pair[1]))
                .map(pair -> (Long) pair[0])
                .toList();
    }

    void forgetViewersOf(Long reportId) {
        viewerRepository.deleteByReportId(reportId);
    }

    void forgetViewer(Long reportId, String userId) {
        viewerRepository.delete(reportId, userId);
    }

    // ---- 값 칸

    void valueWritten(ValueSlot slot, String srcStamp) {
        if (valueRepository.update(slot.owner(), slot.userId(), slot.datasetIdx(), srcStamp) == 0) {
            valueRepository.insert(slot.owner(), slot.userId(), slot.datasetIdx(), srcStamp);
        }
    }

    String valueSrcStamp(ValueSlot slot) {
        return valueRepository.srcStampOf(slot.owner(), slot.userId(), slot.datasetIdx());
    }

    List<ValueSlot> valuesOf(String owner) {
        return valueSlots(valueRepository.findKeysByOwnerKey(owner));
    }

    /** 대소문자까지 같은 id 의 칸만. */
    List<ValueSlot> valuesOfUser(String userId) {
        return valueSlots(valueRepository.findKeysByUserId(userId)).stream()
                .filter(slot -> userId.equals(slot.userId()))
                .toList();
    }

    void forgetValuesOf(String owner) {
        valueRepository.deleteByOwnerKey(owner);
    }

    void forgetValue(ValueSlot slot) {
        valueRepository.delete(slot.owner(), slot.userId(), slot.datasetIdx());
    }

    private static List<ValueSlot> valueSlots(List<Object[]> keys) {
        return keys.stream().map(k -> new ValueSlot((String) k[0], (String) k[1], (Integer) k[2])).toList();
    }

    static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}
