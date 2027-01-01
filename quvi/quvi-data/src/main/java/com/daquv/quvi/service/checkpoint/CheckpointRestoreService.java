package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 항목 하나를 지난 Version 의 모습으로 되돌린다. 통째 되돌리기는 없다 — 사슬이 하나라 무관한 자원까지 돌아간다.
 *
 * <p>{@link CheckpointVersionService} 와 따로 선 것은 의존 방향 때문이다: 기록은 각 서비스가 부르고, 되돌리기는 그
 * 서비스들을 부른다.
 */
@Service
public class CheckpointRestoreService {

    private final CheckpointVersionService versions;
    private final Map<VersionItemKind, CheckpointRestorer> restorers = new EnumMap<>(VersionItemKind.class);

    public CheckpointRestoreService(CheckpointVersionService versions, List<CheckpointRestorer> restorers) {
        this.versions = versions;
        for (CheckpointRestorer r : restorers) {
            for (VersionItemKind kind : r.kinds()) this.restorers.put(kind, r);
        }
    }

    /** @return 되돌린 뒤 그 항목의 마지막 건. 되돌린 저장이 남긴 경고가 붙는다 */
    @Transactional
    public CheckpointVersionService.EntryView restore(VersionChain chain, String entryId) {
        Entry target = versions.read(chain, entryId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version 을 찾을 수 없습니다: " + entryId));
        // 화면에 보이는 것만 되돌린다 — 남의 Universe 의 항목은 목록에서도 안 보인다.
        versions.detail(chain, entryId);
        Entry latest = versions.latestOfItem(chain, target.key());
        RestoreBlock blocked = CheckpointVersionService.notRestorable(target, latest);
        if (blocked != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, blocked.message());
        }
        CheckpointRestorer restorer = restorers.get(target.kind());
        if (restorer == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, RestoreBlock.KIND.message());
        }
        List<String> warnings = versions.restoring(entryId, target.key(),
                () -> restorer.restore(target.kind(), target.key(), target.after()));
        Entry now = versions.latest(chain, target.key()).orElse(target);
        return versions.detail(chain, now.id()).withWarnings(warnings);
    }

    /** 되돌릴 수 있는 종류마다 되돌리는 쪽이 있는가 — 테스트가 잠근다. */
    public boolean covers(VersionItemKind kind) {
        return restorers.containsKey(kind);
    }
}
