package com.daquv.quviagent.ops;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.function.IntSupplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.contract.NativeApi.AppVersions;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.nativeapp.NativeVersions;
import com.daquv.quviagent.pccall.CheckPcFolderHoldTool;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.pccall.PcFileTools;
import com.daquv.quviagent.runtime.tool.ToolHandler;

/** 턴마다 그 사람 자신의 데스크톱 앱에 닿는 도구를 짓는다. */
@Component
public class DesktopLogTools {

    public static final Set<String> NAMES = Set.of(GetDesktopAppLogTool.NAME, CheckPcFolderHoldTool.NAME);

    private final DesktopLogs logs;
    private final NativeLinks links;
    // 호출의 대기열은 대화 면에 기대므로 부를 때 찾는다.
    private final ObjectProvider<PcCalls> calls;
    private final NativeVersions versions;
    private final PcFileTools files;

    DesktopLogTools(DesktopLogs logs, NativeLinks links, ObjectProvider<PcCalls> calls, NativeVersions versions, PcFileTools files) {
        this.files = files;
        this.versions = versions;
        this.logs = logs;
        this.links = links;
        this.calls = calls;
    }

    /** 그 사람의 PC 파일에 닿는 도구 — 여기의 다른 도구와 달리 턴마다 서거나 서지 않는다. */
    public PcFileTools files() {
        return files;
    }

    public static List<ToolDefinition> definitions() {
        return List.of(GetDesktopAppLogTool.definition(), CheckPcFolderHoldTool.definition());
    }

    // 릴리스 출처를 읽지 못해도 로그는 읽힌다.
    private String newest() {
        try {
            AppVersions latest = versions.latest();
            return latest.desktop() == null ? null : latest.desktop().version();
        } catch (IOException e) {
            return null;
        }
    }

    public List<ToolHandler> handlers(String person, String sessionId, IntSupplier budgetChars) {
        return List.of(new GetDesktopAppLogTool(logs, links, this::newest, person, budgetChars),
                new CheckPcFolderHoldTool(calls::getObject, links, person, sessionId));
    }
}
