package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * diff — 두 파일의 줄 차이(Myers). 기본 꼴과 {@code -u}(unified). 헤더에 수정 시각은 싣지 않는다.
 *
 * <p>Myers 는 편집 거리 D 에 대해 D² 의 기억을 쓴다 — 그래서 D 에 상한을 두고, 넘으면 조각으로 나눠 비교하라고 알린다.
 */
final class DiffCommand implements ShellCommand {

    static final int MAX_EDIT_DISTANCE = 2000;

    private static final int EQ = 0;
    private static final int DEL = 1;
    private static final int INS = 2;

    @Override
    public int run(ShellIo io) throws IOException {
        ShellOpts o = ShellOpts.parse(io.args(), "uq", "U", "unified?", "brief>q");
        if (o.operands().size() != 2) throw ShellError.usage("give two files: diff [-u] OLD NEW");
        boolean unified = o.has('u') || o.has('U') || o.has("unified");
        int context = 3;
        if (o.has('U')) context = (int) Math.max(0, Math.min(1000, ShellOpts.number("-U", o.value('U'))));
        if (o.has("unified") && !o.value("unified").isEmpty()) {
            context = (int) Math.max(0, Math.min(1000, ShellOpts.number("--unified", o.value("unified"))));
        }
        String nameA = o.operands().get(0);
        String nameB = o.operands().get(1);
        for (String name : o.operands()) {
            if (!name.equals("-")) {
                String path = io.resolve(name);
                if (path.isEmpty() || io.fs().isDirectory(path)) {
                    throw ShellError.usage("comparing directories is not supported here — diff two files");
                }
            }
        }
        String textA;
        String textB;
        try {
            textA = io.readText(nameA);
            textB = io.readText(nameB);
        } catch (ShellError e) {
            throw new ShellError(e.getMessage(), 2);
        }
        ShellText.Lines a = ShellText.lines(textA);
        ShellText.Lines b = ShellText.lines(textB);
        Map<String, Integer> ids = new HashMap<>();
        int[] ia = ids(a, ids);
        int[] ib = ids(b, ids);
        List<int[]> ops = script(ia, ib, io);
        boolean changed = false;
        for (int[] op : ops) changed |= op[0] != EQ;
        if (!changed) return 0;
        if (o.has('q')) {
            io.stdout().println("Files " + nameA + " and " + nameB + " differ");
            return 1;
        }
        Printer printer = new Printer(io, a, b);
        if (unified) {
            printer.unified(ops, nameA, nameB, context);
        } else {
            printer.normal(ops);
        }
        return 1;
    }

    // 줄바꿈 없는 마지막 줄은 같은 글의 줄바꿈 있는 줄과 다른 줄로 센다(GNU 와 같다).
    private static int[] ids(ShellText.Lines lines, Map<String, Integer> ids) {
        int n = lines.lines().size();
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            String key = lines.lines().get(i) + (i == n - 1 && !lines.newlineAtEnd() ? "\u0000" : "\n");
            out[i] = ids.computeIfAbsent(key, k -> ids.size());
        }
        return out;
    }

    /** @return {종류, a 위치, b 위치} 의 앞에서 뒤로 — 한 변경 덩어리 안에서는 지운 줄이 넣은 줄보다 먼저 */
    static List<int[]> script(int[] a, int[] b, ShellIo io) {
        int pre = 0;
        while (pre < a.length && pre < b.length && a[pre] == b[pre]) pre++;
        int suf = 0;
        while (suf < a.length - pre && suf < b.length - pre && a[a.length - 1 - suf] == b[b.length - 1 - suf]) suf++;
        List<int[]> ops = new ArrayList<>();
        for (int i = 0; i < pre; i++) ops.add(new int[] {EQ, i, i});
        ops.addAll(myers(a, pre, a.length - pre - suf, b, pre, b.length - pre - suf, io));
        for (int k = 0; k < suf; k++) ops.add(new int[] {EQ, a.length - suf + k, b.length - suf + k});
        // 덩어리마다 지운 줄을 앞으로.
        List<int[]> out = new ArrayList<>(ops.size());
        int i = 0;
        while (i < ops.size()) {
            if (ops.get(i)[0] == EQ) {
                out.add(ops.get(i++));
                continue;
            }
            int j = i;
            while (j < ops.size() && ops.get(j)[0] != EQ) j++;
            for (int k = i; k < j; k++) if (ops.get(k)[0] == DEL) out.add(ops.get(k));
            for (int k = i; k < j; k++) if (ops.get(k)[0] == INS) out.add(ops.get(k));
            i = j;
        }
        return out;
    }

    private static List<int[]> myers(int[] a, int ao, int n, int[] b, int bo, int m, ShellIo io) {
        List<int[]> rev = new ArrayList<>();
        int max = n + m;
        if (max == 0) return rev;
        int offset = max + 1;
        int[] v = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        int found = -1;
        outer:
        for (int d = 0; d <= max; d++) {
            if (d > MAX_EDIT_DISTANCE) {
                throw new ShellError("the files differ in more than " + MAX_EDIT_DISTANCE
                        + " lines — compare smaller pieces (head, tail, sed -n 'A,Bp' into files)", 2);
            }
            io.tick();
            trace.add(Arrays.copyOfRange(v, offset - d, offset + d + 1));
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1]) ? v[offset + k + 1] : v[offset + k - 1] + 1;
                int y = x - k;
                while (x < n && y < m && a[ao + x] == b[bo + y]) {
                    x++;
                    y++;
                }
                v[offset + k] = x;
                if (x >= n && y >= m) {
                    found = d;
                    break outer;
                }
            }
        }
        int x = n;
        int y = m;
        for (int d = found; d > 0; d--) {
            int[] vs = trace.get(d);
            int k = x - y;
            int prevK = k == -d || (k != d && vs[k - 1 + d] < vs[k + 1 + d]) ? k + 1 : k - 1;
            int prevX = vs[prevK + d];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                x--;
                y--;
                rev.add(new int[] {EQ, ao + x, bo + y});
            }
            if (x == prevX) {
                y--;
                rev.add(new int[] {INS, -1, bo + y});
            } else {
                x--;
                rev.add(new int[] {DEL, ao + x, -1});
            }
        }
        while (x > 0 && y > 0) {
            x--;
            y--;
            rev.add(new int[] {EQ, ao + x, bo + y});
        }
        List<int[]> out = new ArrayList<>(rev.size());
        for (int i = rev.size() - 1; i >= 0; i--) out.add(rev.get(i));
        return out;
    }

    private static final class Printer {
        private final ShellIo io;
        private final ShellText.Lines a;
        private final ShellText.Lines b;

        Printer(ShellIo io, ShellText.Lines a, ShellText.Lines b) {
            this.io = io;
            this.a = a;
            this.b = b;
        }

        private void line(String prefix, ShellText.Lines file, int index) {
            io.stdout().println(prefix + file.lines().get(index));
            if (index == file.lines().size() - 1 && !file.newlineAtEnd()) io.stdout().println("\\ No newline at end of file");
        }

        private static String range(int start, int end) {
            return start == end ? String.valueOf(start) : start + "," + end;
        }

        void normal(List<int[]> ops) {
            int aPos = 0;
            int bPos = 0;
            int i = 0;
            while (i < ops.size()) {
                io.tick();
                if (ops.get(i)[0] == EQ) {
                    aPos++;
                    bPos++;
                    i++;
                    continue;
                }
                List<Integer> dels = new ArrayList<>();
                List<Integer> ins = new ArrayList<>();
                while (i < ops.size() && ops.get(i)[0] != EQ) {
                    if (ops.get(i)[0] == DEL) dels.add(ops.get(i)[1]);
                    else ins.add(ops.get(i)[2]);
                    i++;
                }
                String head;
                if (ins.isEmpty()) {
                    head = range(aPos + 1, aPos + dels.size()) + "d" + bPos;
                } else if (dels.isEmpty()) {
                    head = aPos + "a" + range(bPos + 1, bPos + ins.size());
                } else {
                    head = range(aPos + 1, aPos + dels.size()) + "c" + range(bPos + 1, bPos + ins.size());
                }
                io.stdout().println(head);
                for (int d : dels) line("< ", a, d);
                if (!dels.isEmpty() && !ins.isEmpty()) io.stdout().println("---");
                for (int k : ins) line("> ", b, k);
                aPos += dels.size();
                bPos += ins.size();
            }
        }

        void unified(List<int[]> ops, String nameA, String nameB, int context) {
            io.stdout().println("--- " + nameA);
            io.stdout().println("+++ " + nameB);
            List<Integer> changes = new ArrayList<>();
            for (int i = 0; i < ops.size(); i++) if (ops.get(i)[0] != EQ) changes.add(i);
            int c = 0;
            while (c < changes.size()) {
                io.tick();
                int start = Math.max(0, changes.get(c) - context);
                int lastChange = changes.get(c);
                while (c + 1 < changes.size() && changes.get(c + 1) - lastChange <= 2 * context + 1) {
                    lastChange = changes.get(++c);
                }
                c++;
                int end = Math.min(ops.size(), lastChange + 1 + context);
                int aBefore = 0;
                int bBefore = 0;
                for (int i = 0; i < start; i++) {
                    if (ops.get(i)[0] != INS) aBefore++;
                    if (ops.get(i)[0] != DEL) bBefore++;
                }
                int aCount = 0;
                int bCount = 0;
                for (int i = start; i < end; i++) {
                    if (ops.get(i)[0] != INS) aCount++;
                    if (ops.get(i)[0] != DEL) bCount++;
                }
                io.stdout().println("@@ -" + span(aBefore, aCount) + " +" + span(bBefore, bCount) + " @@");
                for (int i = start; i < end; i++) {
                    int[] op = ops.get(i);
                    switch (op[0]) {
                        case EQ -> line(" ", a, op[1]);
                        case DEL -> line("-", a, op[1]);
                        default -> line("+", b, op[2]);
                    }
                }
            }
        }

        private static String span(int before, int count) {
            int start = count == 0 ? before : before + 1;
            return count == 1 ? String.valueOf(start) : start + "," + count;
        }
    }
}
