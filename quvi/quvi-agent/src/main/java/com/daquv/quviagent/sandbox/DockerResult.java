package com.daquv.quviagent.sandbox;

/**
 * @param output      표준출력(한도까지). {@link Docker#run} 은 표준오류도 섞고, {@link Docker#stream} 은 표준오류만 담는다
 * @param outputChars 한도로 자르기 전의 글자 수
 * @param timedOut    시간이 지나 끝냈다
 * @param errors      {@link Docker#exec} 의 표준오류(한도까지). 다른 부름은 비어 있다
 */
public record DockerResult(int exitCode, String output, long outputChars, boolean timedOut, String errors) {

    public DockerResult(int exitCode, String output, long outputChars, boolean timedOut) {
        this(exitCode, output, outputChars, timedOut, "");
    }

    public boolean ok() {
        return exitCode == 0 && !timedOut;
    }
}
