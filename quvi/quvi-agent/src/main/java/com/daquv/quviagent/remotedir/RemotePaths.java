package com.daquv.quviagent.remotedir;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.daquv.quviagent.words.Words;

/**
 * An {@code scp} path as the sandbox typed it, against the remote server's start directory — q-play's {@code remotePaths.ts}, to the word. What is
 * refused here is what leaves the directory as written; the app refuses again once the host has resolved both, symbolic links
 * included (RD-I11).
 */
final class RemotePaths {

    /** A resolved path, or why there is none — words the agent is shown as they are. */
    record Resolved(String path, String refused) {
    }

    // Control characters (C0 but tab, DEL, C1) — never part of a directory or a path (the app's own rule).
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0a-\\x1f\\x7f-\\x9f]");

    private record Parts(char root, List<String> parts) {
    }

    private RemotePaths() {
    }

    /**
     * A relative path is under {@code dir}, an absolute or {@code ~} one is as it is — and refused when it leaves {@code dir} as written
     * ({@code ..} past it, or another place on the same root). A path on the other root (an absolute path in a {@code ~} directory, or
     * the reverse) cannot be told here: the app refuses it once the host has resolved both.
     */
    static Resolved resolve(String dir, String raw) {
        if (raw == null || raw.isEmpty() || CONTROL.matcher(raw).find()) {
            return new Resolved(null, Words.say("remote.badPath", "path", quoted(raw)));
        }
        if (raw.startsWith("~") && !raw.equals("~") && !raw.startsWith("~/")) {
            return new Resolved(null, Words.say("remote.othersHome", "home", raw.split("/", -1)[0]));
        }
        Parts base = partsOf(dir);
        if (base == null) {
            return new Resolved(null, Words.say("remote.badDir", "dir", quoted(dir)));
        }
        boolean rooted = raw.startsWith("/") || raw.startsWith("~");
        Parts p = partsOf(rooted ? raw : joined(base.root(), base.parts()) + "/" + raw);
        Resolved outside = new Resolved(null, Words.say("remote.pathOutside", "path", raw, "dir", dir));
        if (p == null) {
            return outside;
        }
        if (p.root() == base.root()) {
            if (p.parts().size() < base.parts().size()) {
                return outside;
            }
            for (int i = 0; i < base.parts().size(); i++) {
                if (!p.parts().get(i).equals(base.parts().get(i))) {
                    return outside;
                }
            }
        }
        return new Resolved(joined(p.root(), p.parts()), null);
    }

    /** Why {@code path} names no file to write ({@code dir/}, {@code .}, {@code ..}, {@code ~}), or null when it names one. */
    static String notAFile(String path) {
        String name = path.endsWith("/") ? "" : path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.equals("~")) {
            return Words.say("remote.notAFile", "path", quoted(path));
        }
        return null;
    }

    // A location split into its root ('/' or '~') and its parts, '.' dropped and '..' taken back — null when '..' leaves the root.
    private static Parts partsOf(String p) {
        char root = p.startsWith("/") ? '/' : '~';
        String rest = root == '/' ? p : p.substring(1);
        List<String> parts = new ArrayList<>();
        for (String seg : rest.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                if (parts.isEmpty()) {
                    return null;
                }
                parts.remove(parts.size() - 1);
            } else {
                parts.add(seg);
            }
        }
        return new Parts(root, parts);
    }

    private static String joined(char root, List<String> parts) {
        if (root == '/') {
            return "/" + String.join("/", parts);
        }
        return parts.isEmpty() ? "~" : "~/" + String.join("/", parts);
    }

    // JSON.stringify of a string, as q-play's words print it.
    private static String quoted(String s) {
        if (s == null) {
            return "undefined";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
