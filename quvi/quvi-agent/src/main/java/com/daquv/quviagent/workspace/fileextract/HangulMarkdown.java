package com.daquv.quviagent.workspace.fileextract;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 한글 문서의 문단과 표를 markdown 으로 쌓는다 — hwp 와 hwpx 가 함께 쓴다. 본문도 표의 칸 하나도 이것 하나다.
 *
 * <p>칸이 하나뿐인 표는 테두리 상자로 쓴 것이라 안의 글을 그대로 낸다. 합친 칸의 글은 왼쪽 위 자리에 한 번만 나온다. 칸 안의 표는
 * markdown 에 없는 모양이라 행을 {@code <br>}, 칸을 {@code /} 로 잇는다.
 */
final class HangulMarkdown {

    /** 글이 상한에 닿았다 — 앞부분은 쓸 수 있다. */
    static final class Full extends RuntimeException {
        Full() {
            super(null, null, false, false);
        }
    }

    /** 한 문서가 만드는 글자의 합 — 칸 안에 표가 겹친 문서는 같은 글을 겹마다 옮겨 적으므로 옮길 때마다 센다. */
    static final class Budget {
        private long left;

        Budget(long chars) {
            this.left = chars;
        }

        void take(long chars) {
            left -= chars;
            if (left < 0) {
                throw new Full();
            }
        }
    }

    static final class Table {
        private final Map<Integer, Map<Integer, HangulMarkdown>> rows = new TreeMap<>();
        private int cells;

        void cell(int row, int column, HangulMarkdown content) {
            rows.computeIfAbsent(row, r -> new TreeMap<>()).put(column, content);
            cells++;
        }
    }

    // 한글이 만드는 표의 열은 이보다 훨씬 적다 — 깨진 파일의 열 번호가 빈 칸을 수만 개 세우지 못하게.
    private static final int MAX_COLUMNS = 512;
    private static final int INNER_COST = 16;

    /** @param table 표의 행들. 문단이면 null */
    private record Block(String text, List<List<String>> table) {}

    private final Budget budget;
    private final List<Block> blocks = new ArrayList<>();
    private final StringBuilder line = new StringBuilder();

    HangulMarkdown(Budget budget) {
        this.budget = budget;
    }

    /** 칸·머리말·각주처럼 안에 놓인 글의 자리 — 비어 있어도 힙을 쓰므로 글자처럼 센다. */
    HangulMarkdown inner() {
        budget.take(INNER_COST);
        return new HangulMarkdown(budget);
    }

    void text(CharSequence s) {
        budget.take(s.length());
        line.append(s);
    }

    void append(HangulMarkdown other) {
        other.endParagraph();
        blocks.addAll(other.blocks);
    }

    void endParagraph() {
        String said = line.toString().strip();
        line.setLength(0);
        if (!said.isEmpty()) {
            blocks.add(new Block(said, null));
        }
    }

    /** 문단 가운데 놓인 표도 제 줄에 선다 — 앞에 쌓인 글은 앞 문단이 된다. */
    void table(Table table) {
        endParagraph();
        if (table.cells == 0) {
            return;
        }
        if (table.cells == 1) {
            blocks.addAll(table.rows.values().iterator().next().values().iterator().next().blocks);
            return;
        }
        int columns = 0;
        for (Map<Integer, HangulMarkdown> row : table.rows.values()) {
            for (int column : row.keySet()) {
                if (column < MAX_COLUMNS) {
                    columns = Math.max(columns, column + 1);
                }
            }
        }
        List<List<String>> rows = new ArrayList<>();
        for (Map<Integer, HangulMarkdown> row : table.rows.values()) {
            budget.take(columns);
            List<String> cells = new ArrayList<>();
            for (int column = 0; column < columns; column++) {
                HangulMarkdown content = row.get(column);
                String said = content == null ? "" : content.inline();
                budget.take(said.length());
                cells.add(said);
            }
            if (cells.stream().anyMatch(c -> !c.isEmpty())) {
                rows.add(cells);
            }
        }
        if (!rows.isEmpty()) {
            blocks.add(new Block(null, rows));
        }
    }

    /** 표의 한 칸에 들어갈 한 줄. */
    private String inline() {
        endParagraph();
        List<String> lines = new ArrayList<>();
        for (Block block : blocks) {
            if (block.table == null) {
                lines.add(block.text.replace("\n", "<br>"));
            } else {
                for (List<String> row : block.table) {
                    lines.add(String.join(" / ", row.stream().filter(c -> !c.isEmpty()).toList()));
                }
            }
        }
        return String.join("<br>", lines);
    }

    @Override
    public String toString() {
        endParagraph();
        StringBuilder out = new StringBuilder();
        for (Block block : blocks) {
            if (block.table == null) {
                out.append(block.text).append("\n\n");
                continue;
            }
            for (int i = 0; i < block.table.size(); i++) {
                List<String> row = block.table.get(i);
                out.append('|');
                row.forEach(cell -> out.append(' ').append(cell.replace("|", "\\|")).append(" |"));
                out.append('\n');
                if (i == 0) {
                    out.append('|').append(" --- |".repeat(row.size())).append('\n');
                }
            }
            out.append('\n');
        }
        return out.toString().strip();
    }
}
