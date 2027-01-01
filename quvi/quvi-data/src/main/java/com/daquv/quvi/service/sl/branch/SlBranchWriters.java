package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SlBranchWriterId;
import com.daquv.quvi.repository.SlBranchWriterRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * branch 에 쓴 사람 중 그 branch 를 만든 사람이 아닌 이들 — PR 의 제안자에 든다. 한 사람이 한 행이다
 * ({@code quvi_sl_branch_writer} 의 기본키 = version × 사람): 둘이 같은 branch 에 처음 쓰는 순간이 겹쳐도 서로를 덮지 않는다.
 *
 * <p>계약: 기록은 자기 트랜잭션에 커밋된다 — 쓰기가 실패해도 남는다. 덜 남는 쪽은 자기 변경을 자기가 승인하는 길이고,
 * 더 남는 쪽은 승인할 수 있는 사람이 하나 줄 뿐이다.
 */
@Component
public class SlBranchWriters {

    private final SlBranchWriterRepository writers;

    SlBranchWriters(SlBranchWriterRepository writers) {
        this.writers = writers;
    }

    /** 지금 요청한 사람이 이 branch 에 쓴다. main·PR·닫힌 version 과 사람이 없는 경로는 남기지 않는다. */
    public void recordCurrentWriter(LayerVersion version) {
        String writer = AuthContext.getCurrentUserIdOrNull();
        if (writer == null || writer.equals(version.getCreatedBy())
                || version.getStatus() != LayerVersionStatus.ACTIVE
                || LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName())) {
            return;
        }
        Long versionId = version.getVersionId();
        SlBranchWriterId id = new SlBranchWriterId(versionId, writer);
        if (writers.existsById(id)) {
            return;
        }
        try {
            writers.insert(versionId, writer);
        } catch (DataIntegrityViolationException e) {
            // 같은 사람의 동시 첫 쓰기가 같은 행을 두 번 넣으면 하나가 키 충돌로 진다 — 행이 섰으면 된 것이다.
            // 키 충돌과 그 밖의 무결성 실패는 행이 섰는지로 가른다.
            if (!writers.existsById(id)) {
                throw e;
            }
        }
    }

    Set<String> writersOf(Long versionId) {
        return new LinkedHashSet<>(writers.findUserIdsByVersionId(versionId));
    }

    public void deleteForVersion(Long versionId) {
        writers.deleteByVersionId(versionId);
    }
}
