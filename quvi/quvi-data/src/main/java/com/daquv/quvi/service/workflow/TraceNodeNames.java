package com.daquv.quvi.service.workflow;

/** tool-calling loop 의 Node 이름은 "base - tool" 로 저장된다(예: "orchestrator - ExecuteSql"). */
public final class TraceNodeNames {

    private static final String LOOP_SEPARATOR = " - ";

    private TraceNodeNames() {
    }

    public static String baseName(String nodeName) {
        if (nodeName == null) {
            return "";
        }
        int at = nodeName.indexOf(LOOP_SEPARATOR);
        return at < 0 ? nodeName : nodeName.substring(0, at);
    }
}
