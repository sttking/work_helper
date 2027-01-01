package com.daquv.quviagent.sandbox;

/**
 * @param output      stdout·stderr 를 일어난 순서대로 섞은 글, 한도에서 자른 것
 * @param outputChars 자르기 전 전체 글자 수
 * @param truncated   잘렸으면 true — 그때 output 끝 줄이 잘린 사실과 좁히는 법을 적는다
 */
public record ExecResult(String output, int exitCode, long outputChars, boolean truncated) {
}
