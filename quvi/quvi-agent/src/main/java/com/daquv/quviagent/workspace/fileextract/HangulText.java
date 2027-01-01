package com.daquv.quviagent.workspace.fileextract;

/**
 * @param refused 열 수 없는 문서면 그 사유, 아니면 null
 * @param limit   상한에 걸려 읽기를 멈췄으면 그 사유, 아니면 null. null 이 아니면 {@code text} 는 앞부분뿐이다
 */
record HangulText(String text, String refused, String limit) {}
