package com.daquv.quvi.service.workspace.shell;

import java.time.Duration;

/**
 * 한 번의 {@link Shell#run} 에 거는 한도 — 프로세스·컨테이너 격리가 없으니 이 값들이 곧 격리다.
 *
 * @param maxOutputChars agent 에게 돌려줄 출력의 최대 글자 수. 넘으면 앞부분만 남기고 잘린 사실을 적는다
 * @param maxStreamChars 명령 하나가 한 번에 쥐는 글(파일 하나, 파이프 하나, heredoc, 리다이렉트 하나)의 최대 글자 수
 * @param regexSteps     run 전체에서 정규식이 글자를 읽는 횟수의 상한 — 역추적 폭주를 끊는다
 * @param timeout        run 전체의 시간 한도
 * @param maxWriteBytes  run 전체에서 쓰는(만들기·덮어쓰기·옮겨 오기) 바이트의 합 — 반복문이 공유 디스크를 채우지 못하게
 * @param maxWriteFiles  run 전체에서 쓰는 서로 다른 파일·디렉터리의 수
 */
public record ShellLimits(int maxOutputChars, long maxStreamChars, long regexSteps, Duration timeout,
                          long maxWriteBytes, int maxWriteFiles) {

    public ShellLimits {
        if (maxOutputChars < 1 || maxStreamChars < 1 || regexSteps < 1 || timeout == null || timeout.isNegative()
                || maxWriteBytes < 1 || maxWriteFiles < 1) {
            throw new IllegalArgumentException("shell limits must be positive");
        }
    }
}
