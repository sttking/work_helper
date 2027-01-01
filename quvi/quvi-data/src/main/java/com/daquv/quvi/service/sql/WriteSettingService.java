package com.daquv.quvi.service.sql;

import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * DB Source 의 쓰기 설정 — 켜진 DB Source 에서만 읽기 전용이 아닌 문장을 사람에게 물어 실행한다. 꺼짐이 기본이다.
 *
 * <p>⛔ 읽지 못한 설정을 켜짐으로 접지 말 것 — 틀려서 넓어지는 쪽이다. 실행 경로가 묻는 {@link #opens} 는 어떤 실패도 닫힘이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WriteSettingService {

    private final DbSourceRepository dbSourceRepository;
    private final CheckpointVersionService versions;

    /** 이 DB Source 로 쓰기를 물어도 되는가. 없는·비활성 DB Source, 꺼진 설정, 읽지 못한 설정은 모두 false 다. */
    @Transactional(readOnly = true)
    public boolean opens(Long dbSourceId) {
        if (dbSourceId == null) {
            return false;
        }
        try {
            // 실행마다 저장소에서 읽는다 — 다른 instance 에서 끈 사실이 재기동 전까지 닿지 않으면 꺼진 DB Source 에 쓰기가 나간다.
            DbSource row = dbSourceRepository.findById(dbSourceId).orElse(null);
            return row != null && row.isActive() && Boolean.TRUE.equals(row.getWritesEnabled())
                    && cannotWriteReason(row) == null;
        } catch (RuntimeException unreadable) {
            log.warn("[Writes] dbSourceId={} 의 쓰기 설정을 읽지 못했다 — 쓰기를 열지 않는다: {}", dbSourceId,
                    unreadable.toString());
            return false;
        }
    }

    /** 저장된 켜짐 — 없는 DB Source 는 false. 화면·설정 영역이 보여 줄 값이고, 실행 경로는 {@link #opens} 를 묻는다. */
    @Transactional(readOnly = true)
    public boolean current(Long dbSourceId) {
        if (dbSourceId == null) {
            return false;
        }
        return dbSourceRepository.findById(dbSourceId).map(r -> Boolean.TRUE.equals(r.getWritesEnabled()))
                .orElse(false);
    }

    /** @throws BusinessException 켤 수 없는 DB Source(쓰기를 한 트랜잭션으로 돌릴 수 없는 연결·파일 기반)를 켤 때. 끄는 것은 언제나 된다 */
    @Transactional
    public void save(Long dbSourceId, boolean enabled) {
        if (dbSourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장된 DB Source 에만 설정할 수 있습니다.");
        }
        DbSource row = dbSourceRepository.findById(dbSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (enabled) {
            String cannot = cannotWriteReason(row);
            if (cannot != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "쓰기를 켤 수 없습니다 — " + cannot);
            }
        }
        boolean before = Boolean.TRUE.equals(row.getWritesEnabled());
        row.applyWrites(enabled);
        dbSourceRepository.save(row);
        recordChange(row, before, enabled);
    }

    /**
     * 쓰기가 켜진 DB Source 를 켤 수 없는 모습으로 바꾸는 수정을 거부한다. {@code edited} 는 수정이 반영된 모습이다 — 켜진 채 남으면
     * 화면은 켜짐을 보이는데 쓰기는 하나도 열리지 않는다.
     */
    public void rejectEditThatStrandsSetting(DbSource edited) {
        if (!Boolean.TRUE.equals(edited.getWritesEnabled())) {
            return;
        }
        String cannot = cannotWriteReason(edited);
        if (cannot != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 수정을 저장하지 않았습니다 — 쓰기가 켜져 있습니다. " + cannot + " 쓰기를 먼저 끄십시오.");
        }
    }

    private static String cannotWriteReason(DbSource source) {
        DbTransport.Support transaction = source.transport().support(DbTransport.Operation.WRITE_TRANSACTION);
        if (!transaction.available()) {
            return transaction.reason();
        }
        if (source.usesFilePathCoordinate()) {
            return "파일 기반 데이터 소스(" + source.getDbType() + ")는 읽기 전용으로 엽니다.";
        }
        return null;
    }

    private void recordChange(DbSource row, boolean before, boolean after) {
        String label = DbSourceService.labelsOf(dbSourceRepository.findAll())
                .getOrDefault(row.getId(), "#" + row.getId());
        versions.record(VersionItem.of(VersionItemKind.WRITES, "db:" + row.getId() + ":writes", versionLabel(label)),
                stateOf(before), stateOf(after));
    }

    /** 이력이 이 설정을 부르는 이름 — 이력을 읽을 때 카탈로그의 지금 줄로 다시 짓는 데도 쓴다. */
    public static String versionLabel(String sourceLine) {
        return sourceLine + " · Writes";
    }

    private static Map<String, Object> stateOf(boolean enabled) {
        return VersionState.of("enabled", enabled);
    }
}
