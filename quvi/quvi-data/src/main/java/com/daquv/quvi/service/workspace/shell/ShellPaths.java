package com.daquv.quvi.service.workspace.shell;

import java.util.ArrayDeque;
import java.util.Deque;

/** agent 가 쓴 경로 → 작업 공간 기준 정규 경로. 작업 공간 밖으로 나가는 모든 꼴을 여기서 막는다. */
final class ShellPaths {

    static final String DEV_NULL = "/dev/null";

    private ShellPaths() {}

    /** @param cwd 정규 경로({@code ""} = 뿌리) */
    static String resolve(String cwd, String path) {
        if (path.isEmpty()) {
            throw new ShellError("'': No such file or directory");
        }
        if (path.indexOf('\\') >= 0) {
            throw new ShellError(path + ": backslashes are not path separators here — use /");
        }
        if (path.indexOf('\0') >= 0) {
            throw new ShellError("a path cannot contain a NUL character");
        }
        if (path.startsWith("/")) {
            throw new ShellError(path + ": paths are relative to the workspace — drop the leading /");
        }
        if (path.startsWith("~")) {
            throw new ShellError(path + ": paths are relative to the workspace — there is no home directory (~)");
        }
        Deque<String> parts = new ArrayDeque<>();
        if (!cwd.isEmpty()) {
            for (String p : cwd.split("/")) parts.addLast(p);
        }
        for (String p : path.split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) {
                if (parts.isEmpty()) {
                    throw new ShellError(path + ": leaves the workspace — paths are relative to the workspace");
                }
                parts.removeLast();
                continue;
            }
            parts.addLast(p);
        }
        return String.join("/", parts);
    }

    static String join(String dir, String name) {
        return dir.isEmpty() ? name : dir + "/" + name;
    }

    /** 사람이 쓴 꼴을 살려 잇는다 — {@code .} 아래는 {@code ./a}, {@code d/} 아래는 {@code d/a}. */
    static String joinDisplay(String shown, String name) {
        if (shown.isEmpty()) return name;
        return shown.endsWith("/") ? shown + name : shown + "/" + name;
    }

    static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    static String parent(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /** @return {@code inner} 가 {@code outer} 자신이거나 그 아래면 true */
    static boolean within(String inner, String outer) {
        return outer.isEmpty() || inner.equals(outer) || inner.startsWith(outer + "/");
    }
}
