package com.daquv.quvi.service.workspace.shell;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * 쓰기마다 run 의 쓰기 예산({@link ShellBudget#write})을 먼저 쓰는 {@link ShellFs}. 명령마다 세지 않고 여기서 세야
 * 리다이렉트·{@code cp -r}·{@code sed -i}·새로 붙는 명령이 모두 같은 한도 아래 든다.
 */
final class BudgetedShellFs implements ShellFs {

    private final ShellFs fs;
    private final ShellBudget budget;

    BudgetedShellFs(ShellFs fs, ShellBudget budget) {
        this.fs = fs;
        this.budget = budget;
    }

    @Override
    public boolean exists(String path) {
        return fs.exists(path);
    }

    @Override
    public boolean isDirectory(String path) {
        return fs.isDirectory(path);
    }

    @Override
    public List<String> children(String dir) throws IOException {
        return fs.children(dir);
    }

    @Override
    public byte[] read(String path) throws IOException {
        return fs.read(path);
    }

    @Override
    public long size(String path) throws IOException {
        return fs.size(path);
    }

    @Override
    public Instant modified(String path) throws IOException {
        return fs.modified(path);
    }

    @Override
    public void write(String path, byte[] bytes) throws IOException {
        budget.write(path, bytes.length);
        fs.write(path, bytes);
    }

    @Override
    public void mkdirs(String dir) throws IOException {
        if (!fs.exists(dir)) budget.write(dir, 0);
        fs.mkdirs(dir);
    }

    // 옮긴 파일은 디스크를 늘리지 않지만, 호출 뒤 새 파일로 보여 다시 읽힌다(csv 지키기·syntaxErrors) — 그 일도 한도 안에 든다.
    @Override
    public void move(String from, String to) throws IOException {
        if (fs.exists(from)) count(from, to);
        fs.move(from, to);
    }

    private void count(String from, String to) throws IOException {
        budget.tick();
        if (fs.isDirectory(from)) {
            budget.write(to, 0);
            for (String child : fs.children(from)) count(ShellPaths.join(from, child), ShellPaths.join(to, child));
        } else {
            budget.write(to, fs.size(from));
        }
    }

    @Override
    public void delete(String path) throws IOException {
        fs.delete(path);
    }
}
