package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** 고객의 docker 로 가는 유일한 문 — {@code docker <args>} 한 번. 호스트 docker 소켓을 컨테이너에 주는 길은 여기에 없다. */
public interface Docker {

    /** @throws IOException docker 를 부르지 못했거나 시간이 지났다. 명령이 0 이 아닌 코드로 끝난 것은 예외가 아니다 */
    DockerResult run(List<String> args, Duration timeout) throws IOException;

    /**
     * 표준입력을 쓰는 한 번의 실행({@code docker exec -i}) — 입력을 다 보내고 출력을 한도까지 읽는다. 표준오류는
     * {@link DockerResult#errors} 에 따로 담긴다 — docker 클라이언트가 스스로 하는 말이 명령의 출력에 섞이지 않는다.
     *
     * @param maxOutputChars 이만큼만 담는다. 그 뒤로는 세기만 하고 {@link DockerResult#outputChars} 에 전체를 적는다
     */
    DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) throws IOException;

    /**
     * 바이트 스트림을 주고받는 한 번의 실행 — 작업 파일을 tar 로 넣고 꺼내는 길이다. 표준출력은 {@code stdout} 으로 가고
     * 표준오류는 {@link DockerResult#output} 에 담긴다(한도까지).
     *
     * @throws IOException {@code stdout} 이 던진 것을 포함해 실행을 마치지 못했다
     */
    DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout) throws IOException;

    /** 클라이언트 프로세스의 환경 — 접속에 필요한 것만 담긴다. 통로 프로세스가 같은 데몬을 보게 하는 데 쓴다. */
    Map<String, String> clientEnv();
}
