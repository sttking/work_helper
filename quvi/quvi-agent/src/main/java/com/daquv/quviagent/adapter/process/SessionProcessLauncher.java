package com.daquv.quviagent.adapter.process;

import java.io.IOException;

/** {@link SessionProcess} 를 띄우는 곳. 단계에 따라 구현이 다르다(로컬 프로세스, 컨테이너 안의 exec). */
@FunctionalInterface
public interface SessionProcessLauncher {

    SessionProcess start(ProcessSpec spec) throws IOException;
}
