package com.daquv.quvi.service.workspace;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.daquv.quvi.agent.common.tool.workspace.WriteFileArgs;

/**
 * 양식의 placements — AskData 답의 행을 모델을 거치지 않고 xlsx 양식의 자리에 놓는다.
 *
 * <p>pivot 은 위치가 아니라 키로 칸을 찾는다: 행 키가 {@code rowOrder} 의 몇 번째인지, 열 키가 {@code columnOrder} 의 몇
 * 번째인지가 칸을 정한다. 결과에 빠진 키가 있을 때 위치로 부으면 그 아래 칸이 조용히 한 줄씩 밀리기 때문이다. 키가 없는 칸은
 * 비운다 — 0 을 채우면 "데이터 없음" 이 "0" 으로 읽힌다.
 */
final class WorkspaceTemplatePlacements {

    // 한 호출의 모든 placement 를 합친 상한 — 양식은 XSSF 로 통째로 메모리에 오른다(SaveResultToFile 의 SXSSF 와 다르다).
    // 칸마다 따로 세면 select 붓기가 max-rows × 열 × placements 수만큼 커진다.
    static final int MAX_CELLS = 100_000;

    // "01"·1·1.0 을 같은 키로 — 양식의 순서 목록과 결과 열의 타입이 다르기 일쑤다(코드가 글자로, 월이 숫자로).
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?");

    private WorkspaceTemplatePlacements() {}

    /**
     * 같은 표를 가리키는 placement 들은 한 번 읽은 행을 나눠 쓴다 — 한 파일의 칸이 한 시점의 행에서 온다.
     *
     * @param overwroteFormulas 덮은 수식 칸을 여기에 더한다
     * @return placement 마다의 보고, 입력 순서대로
     * @throws IllegalArgumentException 인자가 양식·표와 맞지 않는다 — 아무것도 쓰지 않아야 한다
     * @throws WorkspaceResultTable.Unreadable 표를 읽지 못했다
     */
    static List<Map<String, Object>> apply(XSSFWorkbook wb, List<WriteFileArgs.Placement> placements,
                                           WorkspaceResultTable.Source source, Consumer<String> overwroteFormulas) {
        Map<String, WorkspaceResultTable> tables = new HashMap<>();
        List<Map<String, Object>> reports = new ArrayList<>();
        Budget budget = new Budget();
        for (int i = 0; i < placements.size(); i++) {
            WriteFileArgs.Placement p = placements.get(i);
            String path = "placements[" + i + "]";
            if (p == null || p.workflowId() == null || p.workflowId().isBlank() || p.index() == null
                    || p.sheet() == null || p.at() == null) {
                throw new IllegalArgumentException(path + " needs workflowId, index, sheet and at");
            }
            Sheet sheet = WorkspaceTemplateFiller.sheetOf(wb, p.sheet(), path);
            CellReference origin = WorkspaceTemplateFiller.refOf(p.at(), path + ".at");
            WorkspaceResultTable table = tables.computeIfAbsent(p.workflowId() + "#" + p.index(),
                    k -> source.read(p.workflowId(), p.index()));
            List<List<Object>> rows = filter(table, p.where(), path);
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("at", p.sheet() + "!" + p.at());
            report.put("rows", rows.size());
            Writer writer = new Writer(sheet, origin, p.sheet(), overwroteFormulas);
            if (p.pivot() != null) {
                if (p.select() != null && !p.select().isEmpty()) {
                    throw new IllegalArgumentException(path + ": select is for a placement without pivot");
                }
                pivot(table, rows, p.pivot(), writer, budget, path, report);
            } else {
                rectangle(table, rows, p.select(), writer, budget, path, report);
            }
            if (table.truncated() || table.sourceCut()) {
                report.put("truncated", true);
            }
            reports.add(report);
        }
        return reports;
    }

    private static List<List<Object>> filter(WorkspaceResultTable table, Map<String, Object> where, String path) {
        if (where == null || where.isEmpty()) {
            return table.rows();
        }
        List<int[]> columns = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, Object> e : where.entrySet()) {
            columns.add(new int[] {columnOf(table, e.getKey(), path + ".where")});
            keys.add(keyOf(e.getValue()));
        }
        List<List<Object>> out = new ArrayList<>();
        for (List<Object> row : table.rows()) {
            boolean match = true;
            for (int c = 0; c < columns.size() && match; c++) {
                match = Objects.equals(keyOf(cellOf(row, columns.get(c)[0])), keys.get(c));
            }
            if (match) out.add(row);
        }
        return out;
    }

    private static void rectangle(WorkspaceResultTable table, List<List<Object>> rows, List<String> select,
                                  Writer writer, Budget budget, String path, Map<String, Object> report) {
        int[] columns;
        if (select == null || select.isEmpty()) {
            columns = new int[table.columns().size()];
            for (int c = 0; c < columns.length; c++) columns[c] = c;
        } else {
            columns = new int[select.size()];
            for (int c = 0; c < columns.length; c++) columns[c] = columnOf(table, select.get(c), path + ".select");
        }
        budget.take((long) rows.size() * columns.length, path);
        int set = 0;
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < columns.length; c++) {
                writer.put(r, c, cellOf(rows.get(r), columns[c]));
                set++;
            }
        }
        report.put("cellsSet", set);
    }

    private static void pivot(WorkspaceResultTable table, List<List<Object>> rows, WriteFileArgs.Pivot pivot,
                              Writer writer, Budget budget, String path, Map<String, Object> report) {
        if (pivot.rows() == null || pivot.columns() == null || pivot.values() == null) {
            throw new IllegalArgumentException(path + ".pivot needs rows, columns and values");
        }
        int rc = columnOf(table, pivot.rows(), path + ".pivot.rows");
        int cc = columnOf(table, pivot.columns(), path + ".pivot.columns");
        int vc = columnOf(table, pivot.values(), path + ".pivot.values");

        Map<String, Object> rowSeen = new LinkedHashMap<>();
        Map<String, Object> columnSeen = new LinkedHashMap<>();
        Map<List<String>, Object> grid = new HashMap<>();
        for (List<Object> row : rows) {
            Object r = cellOf(row, rc);
            Object c = cellOf(row, cc);
            rowSeen.putIfAbsent(keyOf(r), r);
            columnSeen.putIfAbsent(keyOf(c), c);
            List<String> pair = Arrays.asList(keyOf(r), keyOf(c));
            if (grid.containsKey(pair)) {
                // 두 행을 합치거나 하나를 고르면 양식에 틀린 숫자가 그럴듯하게 선다 — 무엇으로 가를지는 agent 가 안다.
                throw new IllegalArgumentException(path + ": more than one row has " + pivot.rows() + " = " + r + " and "
                        + pivot.columns() + " = " + c + " — add the column that tells them apart to where");
            }
            grid.put(pair, cellOf(row, vc));
        }
        Map<String, Object> rowKeys = orderOf(pivot.rowOrder(), rowSeen, path + ".pivot.rowOrder");
        Map<String, Object> columnKeys = orderOf(pivot.columnOrder(), columnSeen, path + ".pivot.columnOrder");
        budget.take((long) rowKeys.size() * columnKeys.size(), path);
        int set = 0;
        int empty = 0;
        int r = 0;
        for (String rk : rowKeys.keySet()) {
            int c = 0;
            for (String ck : columnKeys.keySet()) {
                List<String> pair = Arrays.asList(rk, ck);
                if (grid.containsKey(pair)) {
                    writer.put(r, c, grid.get(pair));
                    set++;
                } else {
                    writer.put(r, c, null);
                    empty++;
                }
                c++;
            }
            r++;
        }
        report.put("cellsSet", set);
        report.put("emptyCells", empty);
        putKeys(report, "missingRows", rowKeys, rowSeen);
        putKeys(report, "missingColumns", columnKeys, columnSeen);
        putKeys(report, "droppedRows", rowSeen, rowKeys);
        putKeys(report, "droppedColumns", columnSeen, columnKeys);
    }

    /** 순서 목록이 없으면 표에 처음 나온 순서. 키 → 보고에 쓸 원래 값. */
    private static Map<String, Object> orderOf(List<Object> order, Map<String, Object> seen, String path) {
        if (order == null || order.isEmpty()) {
            return seen;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object o : order) {
            if (out.putIfAbsent(keyOf(o), o) != null) {
                throw new IllegalArgumentException(path + " lists " + o + " more than once");
            }
        }
        return out;
    }

    /** {@code from} 에 있고 {@code notIn} 에 없는 키 — 있을 때만 싣는다. */
    private static void putKeys(Map<String, Object> report, String name, Map<String, Object> from,
                                Map<String, Object> notIn) {
        List<Object> out = new ArrayList<>();
        int more = 0;
        for (Map.Entry<String, Object> e : from.entrySet()) {
            if (notIn.containsKey(e.getKey())) continue;
            if (out.size() < WorkspaceTemplateFiller.MAX_LISTED) out.add(e.getValue());
            else more++;
        }
        if (more > 0) out.add("… " + more + " more");
        if (!out.isEmpty()) report.put(name, out);
    }

    private static int columnOf(WorkspaceResultTable table, String name, String path) {
        List<WorkspaceResultTable.Column> columns = table.columns();
        for (int c = 0; c < columns.size(); c++) {
            if (columns.get(c).name().equals(name)) return c;
        }
        for (int c = 0; c < columns.size(); c++) {
            if (name != null && name.equals(columns.get(c).label())) return c;
        }
        for (int c = 0; c < columns.size(); c++) {
            if (columns.get(c).name().equalsIgnoreCase(name)) return c;
        }
        List<String> names = new ArrayList<>();
        for (WorkspaceResultTable.Column c : columns) {
            names.add(c.label() == null || c.label().isBlank() ? c.name() : c.name() + " (" + c.label() + ")");
        }
        throw new IllegalArgumentException(path + ": no column '" + name + "' in that result — its columns are " + names);
    }

    private static Object cellOf(List<Object> row, int column) {
        return column < row.size() ? row.get(column) : null;
    }

    static String keyOf(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (NUMBER.matcher(s).matches()) {
            try {
                return new BigDecimal(s).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException e) {
                return s;
            }
        }
        return s;
    }

    /** 칸을 쓰기 전에 센다 — 넘으면 그 placement 는 한 칸도 쓰지 않고 호출 전체를 거절한다. */
    private static final class Budget {
        private long used;

        void take(long cells, String path) {
            used += cells;
            if (used > MAX_CELLS) {
                throw new IllegalArgumentException(path + ": placements would fill " + used + " cells in this call (at most "
                        + MAX_CELLS + ") — narrow them with where, select, rowOrder or columnOrder, or fill the form over "
                        + "several calls with the written file as the next template");
            }
        }
    }

    private record Writer(Sheet sheet, CellReference origin, String sheetName, Consumer<String> overwroteFormulas) {
        void put(int dr, int dc, Object value) {
            int r = origin.getRow() + dr;
            int c = origin.getCol() + dc;
            Row row = sheet.getRow(r);
            if (row == null) row = sheet.createRow(r);
            Cell cell = row.getCell(c);
            if (cell == null) cell = row.createCell(c);
            if (cell.getCellType() == CellType.FORMULA) {
                overwroteFormulas.accept(sheetName + "!" + new CellReference(r, c).formatAsString(false));
            }
            WorkspaceTemplateFiller.setValue(cell, value);
        }
    }
}
