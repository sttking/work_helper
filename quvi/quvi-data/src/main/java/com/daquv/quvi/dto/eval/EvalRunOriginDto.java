package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * run 이 어디서 돌았나 — Branch 면 그 Branch 와 갈라져 나온 commit, main commit 이면 그 commit. 변경 내역을 읽는 사람이
 * "그때로 돌아가려면 어느 commit 으로" 를 답할 근거다.
 *
 * <p>값은 run 이 시작될 때 적어 둔 것이다({@code recorded=true}) — 분기점은 rebase 하면 바뀌고 Branch 는 지워질 수 있어
 * 나중에 Branch 행에서 읽으면 틀린다. 적어 두기 전의 run 은 지금 남은 행에서 읽어 채우고 {@code recorded=false} 로 밝힌다.
 * {@code branchState}·{@code mergedInto*} 는 항상 읽을 때의 값이다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunOriginDto {

    public enum Kind {
        /** main 의 commit 에서 돌았다 — {@code branch*} 는 비고 {@code base*} 가 그 commit 이다. */
        MAIN_COMMIT,
        BRANCH,
        /** 어디서 돌았는지 알 수 없다(run 이 version 을 지목하지 않았고 적어 둔 것도 없다). */
        UNKNOWN
    }

    public enum BranchState {
        OPEN, PR_OPEN, MERGED, CLOSED, DELETED
    }

    private Long runId;
    private Kind kind;
    private boolean recorded;

    private String branchName;
    private Integer branchVersion;
    private Long branchVersionId;
    private BranchState branchState;
    /** merge 된 Branch 가 만든 main commit. */
    private Long mergedIntoVersionId;
    private Integer mergedIntoVersionNumber;

    /** Branch 가 갈라져 나온 commit (main commit 이면 그 commit 자신). */
    private Long baseVersionId;
    private Integer baseVersionNumber;
    /** 분기점이 main 의 commit 이 아니면(다른 Branch 의 commit) 그 이름. main 이면 "main". */
    private String baseBranchName;
}
