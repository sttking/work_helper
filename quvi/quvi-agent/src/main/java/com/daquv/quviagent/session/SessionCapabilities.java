package com.daquv.quviagent.session;

import java.util.List;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.contract.ServerCapabilities;
import com.daquv.quviagent.sandbox.Executor;

/**
 * 이 배포가 낼 수 있는 것 — 어댑터가 선언한 기능과 샌드박스 단계의 실행기에서 만든다. 샌드박스 단계는 배포가 고른 값이고, 첨부·셸·코드
 * 실행은 이 면이 작업 공간을 붙일 때만 말한다(붙이지 않으면 파일 도구가 서지 않는다). {@code toolStop}(도구 호출 하나 끊기)은 기본
 * 오케스트레이터의 것이다.
 */
final class SessionCapabilities {

    private SessionCapabilities() {
    }

    static ServerCapabilities of(OrchestratorAdapter adapter, String model, Executor executor, boolean workspace) {
        return of(adapter, model, executor, workspace, null, null);
    }

    /**
     * @param dictationMaxSeconds 받아쓰기가 서면 한 녹음의 상한(초, 0 이면 없음), 서지 않으면 null. 그림은 작업 공간이 있을 때만 받는다 — 올린 그림을
     *                            모델이 보는 길이 작업 공간의 {@code view} 다
     * @param person              묻는 사람
     * @param limits              첨부의 상한 — 작업 공간이 있을 때만 알린다
     * @param room                지금 디스크에 더 둘 수 있는 가장 큰 파일. 끝이 없으면 {@link Long#MAX_VALUE}
     * @param voice               듣고 말하는 실시간 음성 연결이 서는지
     * @param canvasMaxTabs       한 대화의 Canvas 가 두는 탭의 수 — 0 이면 제한이 없고, 알리지 않는다
     * @param universeId          새 대화가 설 Universe — 그림 첨부의 하한선이 Universe 마다 다르다. null 이면 그 사람의 기본 Universe
     */
    static ServerCapabilities of(OrchestratorAdapter adapter, String model, Executor executor, boolean workspace,
                                 Integer dictationMaxSeconds, String person) {
        return of(OrchestratorAdapters.of(adapter), model, executor, workspace, dictationMaxSeconds, person, null, null, Long.MAX_VALUE, false, 0);
    }

    /** 기능은 배포의 기본 오케스트레이터의 것이고, 설 수 있는 오케스트레이터의 목록이 함께 간다(AGH-C17). */
    static ServerCapabilities of(OrchestratorAdapters adapters, String model, Executor executor, boolean workspace,
                                 Integer dictationMaxSeconds, String person, Long universeId, AttachmentLimits limits, long room, boolean voice,
                                 int canvasMaxTabs) {
        OrchestratorAdapter adapter = adapters.advertised();
        List<ServerCapabilities.Available> available = adapters.available().stream()
                .map(a -> new ServerCapabilities.Available(wireAdapter(a.id()), workspace && a.takesImages(person, universeId))).toList();
        Capabilities caps = adapter.capabilities();
        boolean code = caps.codeExecution() || workspace && executor.codeExecution();
        return new ServerCapabilities(new ServerCapabilities.Orchestrator(wireAdapter(adapter.id()), model, available),
                new ServerCapabilities.Sandbox(executor.tier().wire()),
                new ServerCapabilities.Features(caps.subagents(), caps.toolInterrupt(),
                        caps.background() || workspace && Executor.SHELL_PROCESS.equals(executor.shell()), workspace, code,
                        workspace ? executor.shell() : null,
                        new ServerCapabilities.Network(adapter.webSearch(), adapter.webFetch()), false,
                        workspace && adapter.takesImages(person, universeId),
                        workspace && adapter.admitsImages(person, universeId),
                        dictationMaxSeconds == null ? null
                                : new ServerCapabilities.Dictation(dictationMaxSeconds == 0 ? null : dictationMaxSeconds.longValue()),
                        workspace && limits != null ? limits.wire(room) : null, voice ? true : null,
                        workspace && canvasMaxTabs > 0 ? canvasMaxTabs : null));
    }

    // 계약의 어댑터 이름은 native|codex|claude 다.
    static String wireAdapter(String id) {
        return "nativeloop".equals(id) ? "native" : id;
    }
}
