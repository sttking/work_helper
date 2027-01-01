package com.daquv.quvi.service.workspace.shell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * GNU 식 옵션 해석 — 묶음({@code -rn}), 붙은 값({@code -n5}, {@code -k2,3}), 긴 옵션({@code --include=*.csv}),
 * {@code --} 이후는 피연산자, 옵션은 피연산자 뒤에 와도 된다. 모르는 옵션은 지원 목록을 적은 usage 오류.
 */
final class ShellOpts {

    private final Map<String, List<String>> values = new LinkedHashMap<>();
    private final List<String> operands = new ArrayList<>();

    private ShellOpts() {}

    /**
     * @param flags  값 없는 짧은 옵션 글자들
     * @param valued 값을 받는 짧은 옵션 글자들
     * @param longs  {@code "name"}(값 없음), {@code "name="}(값 필수), {@code "name?"}(값 있어도 없어도),
     *               {@code "name>x"}(짧은 x 의 다른 이름)
     */
    static ShellOpts parse(List<String> args, String flags, String valued, String... longs) {
        Map<String, String> longSpecs = new HashMap<>();
        for (String spec : longs) {
            int gt = spec.indexOf('>');
            if (gt > 0) {
                longSpecs.put(spec.substring(0, gt), ">" + spec.substring(gt + 1));
            } else if (spec.endsWith("=") || spec.endsWith("?")) {
                longSpecs.put(spec.substring(0, spec.length() - 1), spec.substring(spec.length() - 1));
            } else {
                longSpecs.put(spec, "");
            }
        }
        ShellOpts opts = new ShellOpts();
        boolean onlyOperands = false;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (onlyOperands || a.length() < 2 || a.charAt(0) != '-') {
                opts.operands.add(a);
                continue;
            }
            if (a.equals("--")) {
                onlyOperands = true;
                continue;
            }
            if (a.startsWith("--")) {
                int eq = a.indexOf('=');
                String name = a.substring(2, eq < 0 ? a.length() : eq);
                String spec = longSpecs.get(name);
                if (spec == null) throw unsupported("--" + name, flags, valued, longSpecs);
                String key = name;
                boolean takesValue = spec.equals("=");
                if (spec.startsWith(">")) {
                    key = spec.substring(1);
                    takesValue = valued.contains(key);
                }
                if (takesValue) {
                    String v;
                    if (eq >= 0) {
                        v = a.substring(eq + 1);
                    } else if (i + 1 < args.size()) {
                        v = args.get(++i);
                    } else {
                        throw ShellError.usage("option --" + name + " needs a value");
                    }
                    opts.put(key, v);
                } else if (spec.equals("?")) {
                    opts.put(key, eq >= 0 ? a.substring(eq + 1) : "");
                } else {
                    if (eq >= 0) throw ShellError.usage("option --" + name + " takes no value");
                    opts.put(key, "");
                }
                continue;
            }
            for (int j = 1; j < a.length(); j++) {
                char c = a.charAt(j);
                if (valued.indexOf(c) >= 0) {
                    String v;
                    if (j + 1 < a.length()) {
                        v = a.substring(j + 1);
                    } else if (i + 1 < args.size()) {
                        v = args.get(++i);
                    } else {
                        throw ShellError.usage("option -" + c + " needs a value");
                    }
                    opts.put(String.valueOf(c), v);
                    break;
                }
                if (flags.indexOf(c) < 0) throw unsupported("-" + c, flags, valued, longSpecs);
                opts.put(String.valueOf(c), "");
            }
        }
        return opts;
    }

    private static ShellError unsupported(String option, String flags, String valued, Map<String, String> longs) {
        TreeSet<String> supported = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (char c : (flags + valued).toCharArray()) supported.add("-" + c);
        for (Map.Entry<String, String> e : longs.entrySet()) {
            if (!e.getValue().startsWith(">")) supported.add("--" + e.getKey());
        }
        return ShellError.usage("option " + option + " is not supported here — supported: " + String.join(" ", supported));
    }

    private void put(String key, String value) {
        values.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    boolean has(String key) {
        return values.containsKey(key);
    }

    boolean has(char key) {
        return has(String.valueOf(key));
    }

    /** 마지막으로 준 값, 없으면 null. */
    String value(char key) {
        return value(String.valueOf(key));
    }

    String value(String key) {
        List<String> v = values.get(key);
        return v == null ? null : v.get(v.size() - 1);
    }

    List<String> values(String key) {
        return values.getOrDefault(key, List.of());
    }

    List<String> operands() {
        return operands;
    }

    static long number(String option, String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw ShellError.usage("invalid number for " + option + ": '" + value + "'");
        }
    }
}
