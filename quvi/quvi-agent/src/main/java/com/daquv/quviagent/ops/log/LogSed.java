package com.daquv.quviagent.ops.log;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code sed} — 스크립트 하나. 주소({@code N}, {@code N,M}, {@code N,$}, {@code $}, {@code /re/}) 뒤에 {@code p}·
 * {@code d}·{@code s/re/repl/[gip]}. 스크립트가 둘 이상이면 줄마다 적용되는 순서가 달라지므로 받지 않는다.
 */
final class LogSed {

    private static final int LAST = -1;
    private static final Pattern ADDRESS = Pattern.compile(
            "^(?:(\\d+|\\$)(?:,(\\d+|\\$))?|/((?:[^/\\\\]|\\\\.)*)/)?(.*)$", Pattern.DOTALL);
    private static final String USAGE = "sed takes one script: [-n] 'A,Bp' | '/re/p' | 'A,Bd' | '/re/d' | "
            + "'s/re/repl/[gip]' (address is N, N,M, N,$, $ or /re/)";

    private LogSed() {}

    static List<String> run(List<String> lines, List<String> args, LogDeadline deadline) {
        LogOptions o = LogOptions.parse("sed", args, "nE", "e", Map.of("quiet", 'n', "silent", 'n',
                "regexp-extended", 'E', "expression", 'e'), false);
        List<String> scripts = new ArrayList<>(o.all('e'));
        if (scripts.isEmpty() && !o.operands().isEmpty()) {
            scripts.add(o.operands().get(0));
        } else if (!o.operands().isEmpty()) {
            throw new IllegalArgumentException("sed: the input is the log source, so file operands are not supported");
        }
        if (scripts.size() != 1 || o.operands().size() > 1) {
            throw new IllegalArgumentException(USAGE);
        }
        Script script = parse(scripts.get(0));
        boolean quiet = o.has('n');
        if (script.command == 'p' && !quiet) {
            // -n 없이 p 는 일치 줄이 두 번 나온다 — 쓰려는 것이 대개 아니므로 뜻을 분명히 한다.
            throw new IllegalArgumentException("sed: 'p' without -n prints matching lines twice — add -n "
                    + "(sed -n '/re/p')");
        }

        int total = lines.size();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            deadline.check();
            String line = lines.get(i);
            boolean selected = script.selects(i + 1, total, line, deadline);
            switch (script.command) {
                case 'p' -> {
                    if (selected) {
                        out.add(line);
                    }
                }
                case 'd' -> {
                    if (!selected) {
                        out.add(line);
                    }
                }
                default -> {
                    String replaced = selected ? script.substitute(line, deadline) : null;
                    if (replaced != null) {
                        if (!quiet || script.printReplaced) {
                            out.add(replaced);
                        }
                    } else if (!quiet) {
                        out.add(line);
                    }
                }
            }
        }
        return out;
    }

    private static Script parse(String text) {
        Matcher m = ADDRESS.matcher(text.trim());
        if (!m.matches() || m.group(4).isBlank()) {
            throw new IllegalArgumentException(USAGE);
        }
        Script s = new Script();
        if (m.group(3) != null) {
            s.regexAddress = Pattern.compile(m.group(3));
        } else if (m.group(1) != null) {
            s.lineAddress = true;
            s.from = lineNumber(m.group(1));
            s.to = m.group(2) == null ? s.from : lineNumber(m.group(2));
            if (s.from == 0 || s.to != LAST && s.from != LAST && s.to < s.from) {
                throw new IllegalArgumentException("sed: invalid line range in '" + text + "'");
            }
        }
        String command = m.group(4).trim();
        s.command = command.charAt(0);
        switch (s.command) {
            case 'p', 'd' -> {
                if (command.length() != 1) {
                    throw new IllegalArgumentException(USAGE);
                }
            }
            case 's' -> parseSubstitute(s, command);
            default -> throw new IllegalArgumentException("sed: command '" + s.command + "' is not supported — "
                    + USAGE);
        }
        return s;
    }

    private static int lineNumber(String text) {
        return text.equals("$") ? LAST : Integer.parseInt(text);
    }

    private static void parseSubstitute(Script s, String command) {
        if (command.length() < 2) {
            throw new IllegalArgumentException(USAGE);
        }
        char delimiter = command.charAt(1);
        if (Character.isLetterOrDigit(delimiter) || delimiter == '\\') {
            throw new IllegalArgumentException(USAGE);
        }
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 2; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c == '\\' && i + 1 < command.length()) {
                char next = command.charAt(++i);
                if (next != delimiter) {
                    cur.append(c);
                }
                cur.append(next);
            } else if (c == delimiter && parts.size() < 2) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());
        if (parts.size() != 3) {
            throw new IllegalArgumentException(USAGE);
        }
        int flags = 0;
        for (char f : parts.get(2).toCharArray()) {
            switch (f) {
                case 'g' -> s.global = true;
                case 'i', 'I' -> flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
                case 'p' -> s.printReplaced = true;
                default -> throw new IllegalArgumentException("sed: s flag '" + f + "' is not supported (g, i, p)");
            }
        }
        s.pattern = Pattern.compile(parts.get(0), flags);
        s.replacement = parts.get(1);
    }

    private static final class Script {
        char command;
        boolean lineAddress;
        int from;
        int to;
        Pattern regexAddress;
        Pattern pattern;
        String replacement;
        boolean global;
        boolean printReplaced;

        boolean selects(int lineNo, int total, String line, LogDeadline deadline) {
            if (regexAddress != null) {
                return regexAddress.matcher(deadline.guard(line)).find();
            }
            if (!lineAddress) {
                return true;
            }
            int first = from == LAST ? total : from;
            int last = to == LAST ? total : to;
            return lineNo >= first && lineNo <= last;
        }

        /** 일치가 없으면 null. */
        String substitute(String line, LogDeadline deadline) {
            Matcher m = pattern.matcher(deadline.guard(line));
            StringBuilder sb = new StringBuilder();
            int copied = 0;
            boolean replaced = false;
            while (m.find()) {
                sb.append(line, copied, m.start());
                appendReplacement(sb, m);
                copied = m.end();
                replaced = true;
                if (!global) {
                    break;
                }
            }
            return replaced ? sb.append(line, copied, line.length()).toString() : null;
        }

        private void appendReplacement(StringBuilder sb, Matcher m) {
            for (int i = 0; i < replacement.length(); i++) {
                char c = replacement.charAt(i);
                if (c == '&') {
                    sb.append(m.group());
                } else if (c == '\\' && i + 1 < replacement.length()) {
                    char next = replacement.charAt(++i);
                    if (Character.isDigit(next)) {
                        int g = next - '0';
                        if (g > m.groupCount()) {
                            throw new IllegalArgumentException("sed: replacement refers to group \\" + g
                                    + " but the pattern has " + m.groupCount());
                        }
                        String group = m.group(g);
                        sb.append(group == null ? "" : group);
                    } else if (next == 'n') {
                        sb.append('\n');
                    } else if (next == 't') {
                        sb.append('\t');
                    } else {
                        sb.append(next);
                    }
                } else {
                    sb.append(c);
                }
            }
        }
    }
}
