package com.daquv.quviagent.sandbox;

/**
 * 샌드박스 안에서 읽은 파일 하나.
 *
 * @param size  파일의 크기
 * @param bytes 내용. 크기가 달라고 한 상한을 넘으면 null
 */
public record SandboxFile(long size, byte[] bytes) {
}
