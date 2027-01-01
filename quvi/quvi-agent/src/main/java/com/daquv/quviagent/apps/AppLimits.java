package com.daquv.quviagent.apps;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 번들 하나가 넘지 못하는 크기·개수. 기본값은 새 수치가 아니라 선례다 — 파일·번들 바이트는 업로드 한도 M(10MB, deploy-tuning 의
 * 첨부·문서 한도·{@code quvi.agent.workspace.max-file-bytes}), 파일 개수는 200. 앱 개수에는 선례가 없어 상한을 두지 않는다.
 */
@Component
class AppLimits {

    private final long maxFileBytes;
    private final long maxBundleBytes;
    private final int maxFiles;

    AppLimits(@Value("${quvi.apps.max-file-bytes:10485760}") long maxFileBytes,
              @Value("${quvi.apps.max-bundle-bytes:10485760}") long maxBundleBytes,
              @Value("${quvi.apps.max-files:200}") int maxFiles) {
        this.maxFileBytes = maxFileBytes;
        this.maxBundleBytes = maxBundleBytes;
        this.maxFiles = maxFiles;
    }

    long maxFileBytes() {
        return maxFileBytes;
    }

    long maxBundleBytes() {
        return maxBundleBytes;
    }

    int maxFiles() {
        return maxFiles;
    }
}
