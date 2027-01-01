package com.daquv.quviagent.workspace.fileextract;

import org.apache.poi.openxml4j.util.ZipSecureFile;

/**
 * OOXML(docx/xlsx = zip) 압축 폭탄 상한. POI 의 상한은 <b>JVM 전역</b>이라 한 번만 건다.
 *
 * <p>업로드 게이트({@code quvi.agent.workspace.max-file-bytes}, 기본 10MB)는 <i>압축된</i> 크기만 본다.
 * 압축비 상한이 없으면 그 10MB 가 풀리면서 힙을 통째로 먹는다. POI 기본값도 비율은 막지만
 * 엔트리 크기 상한이 4GB 라 사실상 없는 것과 같다 — 그래서 둘 다 명시한다.
 */
public final class ZipBombGuard {

    /** 업로드 캡 10MB 에 실무 압축비 상한을 곱한 자리. 정상 문서가 이걸 넘으면 그건 정상이 아니다. */
    private static final long MAX_ENTRY_BYTES = 128L * 1024 * 1024;

    /** 100:1 초과 압축은 거부. POI 기본값과 같지만, 기본값이 바뀌어도 우리 계약은 안 바뀌게 못 박는다. */
    private static final double MIN_INFLATE_RATIO = 0.01d;

    private static volatile boolean applied;

    private ZipBombGuard() {
    }

    /** OOXML 을 열기 전에 부른다. 여러 번 불러도 안전하다. 기동 때 한 번 걸리지만, Spring 밖(단위 테스트 등)에서 여는 자리를 위해 여는 자리마다 부른다. */
    public static void apply() {
        if (applied) {
            return;
        }
        synchronized (ZipBombGuard.class) {
            if (applied) {
                return;
            }
            ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
            ZipSecureFile.setMinInflateRatio(MIN_INFLATE_RATIO);
            applied = true;
        }
    }

    public static long maxEntryBytes() {
        return MAX_ENTRY_BYTES;
    }

    public static double minInflateRatio() {
        return MIN_INFLATE_RATIO;
    }
}
