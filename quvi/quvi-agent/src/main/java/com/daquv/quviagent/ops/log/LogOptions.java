package com.daquv.quviagent.ops.log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * GetAgentLog command 의 한 stage 가 받은 인자를 bash 처럼 읽는다 — {@code -in} 같은 묶음, {@code -A5}·{@code -A 5} 같은
 * 값 붙임, {@code --} 이후의 operand. 허용하지 않은 옵션은 허용 목록을 담아 거절한다.
 */
final class LogOptions {

    /** {@code -5} 처럼 숫자만 있는 옵션이 담기는 키. */
    static final char NUMBER = '#';

    private final Set<Character> flags;
    private final Map<Character, List<String>> values;
    private final List<String> operands;

    private LogOptions(Set<Character> flags, Map<Character, List<String>> values, List<String> operands) {
        this.flags = flags;
        this.values = values;
        this.operands = operands;
    }

    boolean has(char flag) {
        return flags.contains(flag);
    }

    /** 같은 옵션이 여러 번이면 마지막 값. 없으면 null. */
    String value(char option) {
        List<String> all = values.get(option);
        return all == null ? null : all.get(all.size() - 1);
    }

    List<String> all(char option) {
        return values.getOrDefault(option, List.of());
    }

    List<String> operands() {
        return operands;
    }

    /**
     * @param switches   값을 받지 않는 옵션 문자들
     * @param withValue  값을 받는 옵션 문자들
     * @param longNames  {@code --name} → 옵션 문자
     * @param allowNumber {@code -5} 꼴을 {@link #NUMBER} 로 받는다
     */
    static LogOptions parse(String command, List<String> args, String switches, String withValue,
            Map<String, Character> longNames, boolean allowNumber) {
        Set<Character> flags = new LinkedHashSet<>();
        Map<Character, List<String>> values = new LinkedHashMap<>();
        List<String> operands = new ArrayList<>();
        boolean optionsDone = false;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (optionsDone || !a.startsWith("-") || a.equals("-")) {
                operands.add(a);
                continue;
            }
            if (a.equals("--")) {
                optionsDone = true;
                continue;
            }
            if (a.startsWith("--")) {
                int eq = a.indexOf('=');
                String name = eq < 0 ? a.substring(2) : a.substring(2, eq);
                Character c = longNames.get(name);
                if (c == null) {
                    throw reject(command, a, switches, withValue);
                }
                if (withValue.indexOf(c) >= 0) {
                    String v = eq >= 0 ? a.substring(eq + 1) : valueAfter(command, args, ++i, a);
                    values.computeIfAbsent(c, k -> new ArrayList<>()).add(v);
                } else {
                    flags.add(c);
                }
                continue;
            }
            if (allowNumber && a.matches("-\\d+")) {
                values.computeIfAbsent(NUMBER, k -> new ArrayList<>()).add(a.substring(1));
                continue;
            }
            for (int j = 1; j < a.length(); j++) {
                char c = a.charAt(j);
                if (withValue.indexOf(c) >= 0) {
                    String attached = a.substring(j + 1);
                    String v = attached.isEmpty() ? valueAfter(command, args, ++i, a) : attached;
                    values.computeIfAbsent(c, k -> new ArrayList<>()).add(v);
                    break;
                }
                if (switches.indexOf(c) < 0) {
                    throw reject(command, "-" + c, switches, withValue);
                }
                flags.add(c);
            }
        }
        return new LogOptions(flags, values, operands);
    }

    private static String valueAfter(String command, List<String> args, int at, String option) {
        if (at >= args.size()) {
            throw new IllegalArgumentException(command + ": option " + option + " needs a value");
        }
        return args.get(at);
    }

    private static IllegalArgumentException reject(String command, String option, String switches, String withValue) {
        StringBuilder allowed = new StringBuilder();
        for (char c : (switches + withValue).toCharArray()) {
            allowed.append(allowed.length() == 0 ? "" : " ").append('-').append(c);
        }
        return new IllegalArgumentException(command + ": option not allowed: " + option
                + (allowed.length() == 0 ? " (this command takes no options)" : " (allowed: " + allowed + ")"));
    }
}
