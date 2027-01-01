package com.daquv.quviagent.adapter;

import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

/**
 * 세션이 쓰는 작업 공간(첨부·결과 파일·셸). 어댑터는 이것이 있고 켜져 있을 때만 {@code Bash}·{@code WriteFile} 을 모델에게 보인다.
 * 셸이 어디서 도는지는 {@code executor}(샌드박스 단계)가 정한다.
 *
 * <p>계약: 파일은 {@code (userId, 대화 id)} 로 가른다 — {@code userId} 는 대화를 연 사람이다. 구체 서비스를 받는 것은 글 뽑기
 * ({@link WorkspaceExtracts#sync})가 세션 디렉토리를 직접 읽기 때문이다.
 */
public record Workspace(SessionWorkspaceService files, WorkspaceExtracts extracts, String userId,
                        Executor executor) {

    /** 단계 0 — 셸은 JVM 안의 해석기다. */
    public Workspace(SessionWorkspaceService files, WorkspaceExtracts extracts, String userId) {
        this(files, extracts, userId, files == null ? null : new InterpreterExecutor(files));
    }

    public static Workspace none() {
        return new Workspace(null, null, null, null);
    }

    /** 도구를 낼 수 있는가 — 서비스가 있고 이 배포에서 켜져 있다. */
    public boolean isAvailable() {
        return files != null && extracts != null && userId != null && executor != null && files.isActive();
    }

    /**
     * 그 사람이 일으킨 턴이 쓰는 작업 공간 — 대화를 연 사람이 아니면 {@link #none()} 이다.
     *
     * @param person 턴을 일으킨 사람. 사람이 없는 턴이면 null 이고 대화를 연 사람의 턴으로 본다
     */
    public Workspace inTurnOf(String person) {
        // 그 턴의 데이터는 그 사람의 권한으로 읽은 것이라, 한 작업 공간을 함께 쓰면 두 사람의 권한이 섞인다.
        return person == null || person.equals(userId) ? this : none();
    }
}
