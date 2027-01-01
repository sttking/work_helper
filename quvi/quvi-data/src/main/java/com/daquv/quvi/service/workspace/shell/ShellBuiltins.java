package com.daquv.quvi.service.workspace.shell;

import java.util.Map;

/** 내장 명령 목록. cd·exit 는 해석기 상태를 바꾸므로 여기 없이 해석기가 직접 다룬다. */
final class ShellBuiltins {

    private ShellBuiltins() {}

    static void registerAll(Map<String, ShellCommand> commands) {
        FileCommands.register(commands);
        TextCommands.register(commands);
        commands.put("grep", new GrepCommand());
        commands.put("sed", new SedCommand());
        commands.put("diff", new DiffCommand());
    }
}
