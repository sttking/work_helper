package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** glob({@code * ? [...]}) — 낱말 펼치기, find -name, grep --include 가 함께 쓴다. */
final class ShellGlob {

    private ShellGlob() {}

    /** @param active 글자마다 glob 문자로 읽을지 — 따옴표 안의 글자는 false. null 이면 모두 true */
    static boolean hasMeta(String s, boolean[] active) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c == '*' || c == '?' || c == '[') && (active == null || active[i])) return true;
        }
        return false;
    }

    /** @param slashMatches {@code *}·{@code ?} 가 {@code /} 도 받는지 — find -path 는 받고, 이름 하나는 안 받는다 */
    static Pattern compile(String glob, boolean[] active, boolean slashMatches, boolean ignoreCase) {
        StringBuilder re = new StringBuilder();
        int n = glob.length();
        int i = 0;
        while (i < n) {
            char c = glob.charAt(i);
            if (active != null && !active[i]) {
                ShellRegex.quote(re, c);
                i++;
                continue;
            }
            switch (c) {
                case '*' -> re.append(slashMatches ? ".*" : "[^/]*");
                case '?' -> re.append(slashMatches ? "." : "[^/]");
                case '[' -> {
                    int end = ShellRegex.bracket(glob, i, re, true);
                    if (end > 0) {
                        i = end;
                        continue;
                    }
                    re.append("\\[");
                }
                case '\\' -> {
                    if (i + 1 < n) i++;
                    ShellRegex.quote(re, glob.charAt(i));
                }
                default -> ShellRegex.quote(re, c);
            }
            i++;
        }
        return Pattern.compile(re.toString(), Pattern.DOTALL
                | (ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0));
    }

    static boolean matches(String glob, String name, ShellBudget budget) {
        return matches(compile(glob, null, false, false), name, budget);
    }

    /** 이름·경로는 여기로만 맞춘다 — {@code *} 가 여럿이면 이름 하나로도 역추적이 폭주한다. */
    static boolean matches(Pattern glob, String name, ShellBudget budget) {
        return glob.matcher(budget.guard(name)).matches();
    }

    /**
     * 작업 공간에서 glob 을 펼친다. 맞는 것이 없거나 작업 공간 밖을 가리키면 빈 목록 — 호출자가 낱말을 그대로 둔다(bash 기본).
     *
     * @return 사람이 쓴 꼴을 살린 경로(예: {@code ./a.txt}, {@code sub/b.csv}), 정렬해서
     */
    static List<String> expand(ShellFs fs, String cwd, String pattern, boolean[] active, ShellBudget budget)
            throws IOException {
        if (pattern.startsWith("/")) return List.of();
        List<String[]> current = new ArrayList<>();
        current.add(new String[] {"", cwd});
        String[] segments = pattern.split("/", -1);
        int lastSegment = segments.length - 1;
        while (lastSegment > 0 && segments[lastSegment].isEmpty()) lastSegment--;
        int offset = 0;
        for (int k = 0; k <= lastSegment; k++) {
            String seg = segments[k];
            boolean[] mask = active == null ? null : Arrays.copyOfRange(active, offset, offset + seg.length());
            offset += seg.length() + 1;
            if (seg.isEmpty()) continue;
            boolean last = k == lastSegment;
            List<String[]> next = new ArrayList<>();
            if (!hasMeta(seg, mask)) {
                for (String[] e : current) {
                    String shown = ShellPaths.joinDisplay(e[0], seg);
                    String resolved = resolveQuietly(cwd, shown);
                    if (resolved != null && (last ? fs.exists(resolved) : fs.isDirectory(resolved))) {
                        next.add(new String[] {shown, resolved});
                    }
                }
            } else {
                Pattern p;
                try {
                    p = compile(seg, mask, false, false);
                } catch (ShellError e) {
                    return List.of();
                }
                boolean dotOk = seg.startsWith(".");
                for (String[] e : current) {
                    if (!fs.isDirectory(e[1])) continue;
                    for (String child : fs.children(e[1])) {
                        budget.tick();
                        if (child.startsWith(".") && !dotOk) continue;
                        if (!matches(p, child, budget)) continue;
                        String resolved = ShellPaths.join(e[1], child);
                        if (!last && !fs.isDirectory(resolved)) continue;
                        next.add(new String[] {ShellPaths.joinDisplay(e[0], child), resolved});
                    }
                }
            }
            current = next;
            if (current.isEmpty()) return List.of();
        }
        boolean trailingSlash = pattern.endsWith("/");
        List<String> out = new ArrayList<>();
        for (String[] e : current) {
            if (trailingSlash) {
                if (fs.isDirectory(e[1])) out.add(e[0] + "/");
            } else {
                out.add(e[0]);
            }
        }
        out.sort(null);
        return out;
    }

    private static String resolveQuietly(String cwd, String path) {
        try {
            return ShellPaths.resolve(cwd, path);
        } catch (ShellError e) {
            return null;
        }
    }
}
