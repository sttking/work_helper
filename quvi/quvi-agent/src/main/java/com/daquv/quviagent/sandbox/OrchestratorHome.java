package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * 오케스트레이터 계정의 로그인 디렉토리 — agent 쪽에 있고 컨테이너에는 tar 로만 오간다(SBX-I12). 무엇이 들고 무엇이 돌아오는지는 그
 * 오케스트레이터를 아는 쪽이 정한다.
 *
 * <p>계약: 들어가는 목록은 이 대화의 것만이다 — 같은 디렉토리를 쓰는 다른 대화의 기록은 컨테이너에 가지 않는다. 돌아오는 파일은 모델의 코드가 쓸 수
 * 있는 것이라 {@link #takesBack} 이 이름을 정한 만큼만 받는다.
 */
public interface OrchestratorHome {

    /** agent 쪽의 디렉토리 — 계정의 것이다. */
    Path hostDir();

    /** 컨테이너 안의 이 디렉토리 — {@code /work/.orchestrator/} 아래 한 칸이다. */
    String containerDir();

    /** 채널을 열기 전에 컨테이너에 넣을 파일 — {@link #hostDir} 기준 상대 이름('/' 구분). 일반 파일만이다. */
    List<String> filesIn() throws IOException;

    /** 컨테이너에서 돌아와도 되는 이름인가 — {@link #hostDir} 기준 상대 이름. 로그인 파일과 이 대화의 기록만 참이다. */
    boolean takesBack(String name);

    /**
     * 통로가 끝나도 컨테이너에 남아 이 계정으로 세션을 쥐는 프로세스의 스크립트 — 컨테이너 안의 절대 경로다. 남는 것이 없으면 null.
     */
    default String keeper() {
        return null;
    }
}
