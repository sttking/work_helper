package com.daquv.quviagent.sandbox;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 컨테이너를 만들고 들어가는 {@code docker} 인자. 컨테이너의 벽은 전부 여기서 정해진다 — 시험이 이 목록을 본다.
 *
 * <p>벽: 네트워크 없음(배포가 이름 준 네트워크 하나만 예외), 읽기 전용 루트, 작업 공간 볼륨 하나만(쓰기 가능 — 사람이 올린 원본만 root 소유의 읽기
 * 전용 파일이다, {@link #WRITE_SCRIPT}), 모든 권한 회수, 호스트 docker 소켓·호스트 경로 마운트 없음.
 */
final class ContainerArgs {

    static final String LABEL_SESSION = "quring.agent.sandbox.session";
    static final String LABEL_IMAGE = "quring.agent.sandbox.image";
    static final String LABEL_LAYOUT = "quring.agent.sandbox.layout";
    /** 자기 도구를 쓰는 오케스트레이터의 컨테이너면 {@link #KIND_OWN}, 표준이면 라벨이 없다. */
    static final String LABEL_KIND = "quring.agent.sandbox.kind";
    static final String KIND_OWN = "own";
    /** 볼륨 배치나 컨테이너가 받는 환경 변수의 이름이 바뀌면 올린다 — 다른 배치로 만든 컨테이너는 다음 구간에 바뀐다. */
    static final String LAYOUT = "4";

    static final String WORK_DIR = "/work";
    /** 홈(도구·캐시)과 오케스트레이터의 로그인 디렉토리가 놓이는 볼륨 안의 자리 — 작업 공간 목록에 오르지 않는다. */
    static final String ORCHESTRATOR_DIR = ".orchestrator";
    static final String HOME_DIR = WORK_DIR + "/" + ORCHESTRATOR_DIR + "/home";
    static final String OUTPUT_DIR = "outputs";
    // ClaudeAdapter 가 사이드카의 소켓을 두는 자리.
    private static final String SIDECAR_DIR = "/tmp/quring-sidecar";

    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern UNSAFE = Pattern.compile("[^A-Za-z0-9_.-]");

    private static final String EXEC_ID = "QUVI_EXEC_ID";
    // 훑는 사이 새로 갈라진 프로세스가 있을 수 있어 한 번도 안 걸릴 때까지 되풀이한다. 처음부터 안 걸리면 명령이 아직 뜨는 중일 수
    // 있으니 잠깐 더 본다.
    static final String KILL_SCRIPT = """
            found=0
            for round in 1 2 3 4 5 6; do
              hit=0
              for dir in /proc/[0-9]*; do
                while IFS= read -r -d '' var; do
                  if [ "$var" = "$1" ]; then kill -KILL "${dir#/proc/}"; hit=1; break; fi
                done 2>/dev/null < "$dir/environ"
              done 2>/dev/null
              if [ "$hit" = 1 ]; then found=1; elif [ "$found" = 1 ]; then exit 0; fi
              sleep 0.3
            done
            """;

    // 모델이 부른 셸의 자식을 알아보는 표시 — 표준 컨테이너의 명령은 EXEC_ID 를, Codex 의 셸은 CODEX_* 를 물려받고, Claude 의 셸은
    // quring-command 가 oom_score_adj 를 500 으로 올린다. 오케스트레이터와 이미지의 프로세스에는 어느 것도 없다. 서브에이전트는 제 프로세스가
    // 없어, 사이드카가 백그라운드 작업이 도는 동안 $2 에 제 pid 를 적어 둔다(sidecar/claude 의 daemon.ts).
    static final String BACKGROUND_SCRIPT = """
            for dir in "$1"/[0-9]*; do
              arg=
              IFS= read -r -d '' arg < "$dir/cmdline"
              [ -n "$arg" ] || continue
              score=0
              read -r score < "$dir/oom_score_adj"
              if [ "$score" -ge 500 ]; then echo found; exit 0; fi
              while IFS= read -r -d '' var; do
                case "$var" in QUVI_EXEC_ID=*|CODEX_CI=*|CODEX_THREAD_ID=*) echo found; exit 0;; esac
              done < "$dir/environ"
            done 2>/dev/null
            for file in "$2"/*.work; do
              pid=
              read -r pid < "$file"
              [ -n "$pid" ] || continue
              script=
              { IFS= read -r -d '' exe; IFS= read -r -d '' script; } < "$1/$pid/cmdline"
              if [ "${script##*/}" = daemon.js ]; then echo found; exit 0; fi
            done 2>/dev/null
            echo none
            """;

    // $3 에 적힌 계정이 $4 와 다르면 $2 를 스크립트로 돌리는 프로세스를 끝내고, 다 끝난 것을 보고서야 $4 를 적고 0 으로 끝난다. 적힌 것이 없는데 그
    // 프로세스가 있으면 어느 계정의 것인지 모른다 — $5 가 비어 있지 않을 때만 끝내고, 두면 적지도 않는다. TERM 은 한 번만 보낸다 — 사이드카는 첫
    // 신호에 자기 Claude 를 먼저 끝내고(5초까지), 둘째 신호에는 그것을 두고 바로 죽는다.
    static final String END_KEEPER_SCRIPT = """
            on=$(cat "$3" 2>/dev/null)
            [ "$on" != "$4" ] || exit 0
            for round in $(seq 0 100); do
              found=
              for dir in "$1"/[0-9]*; do
                script=
                { IFS= read -r -d '' exe; IFS= read -r -d '' script; } < "$dir/cmdline"
                [ "$script" = "$2" ] || continue
                found=1
                [ -n "$on$5" ] || exit 0
                case "$round" in 0) kill -TERM "${dir##*/}";; 80) kill -KILL "${dir##*/}";; esac
              done 2>/dev/null
              [ -n "$found" ] || { mkdir -p "${3%/*}" && printf '%s' "$4" > "$3"; exit; }
              sleep 0.1
            done
            exit 1
            """;

    // docker exec 는 컨테이너의 프록시 변수를 물려받는데, 오케스트레이터의 컨테이너에서는 제공자만 나르는 프록시다 — 셸의 명령은 이미지의 로컬
    // 프록시를 쓴다. 조건은 사이드카(env.ts)·orchestrator/codex 와 같다.
    private static final String SHELL_PROXY = """
            if [ -n "$QUVI_NET_PROXY" ] && [ -n "$QUVI_NET_UPSTREAM" ]; then
              export HTTPS_PROXY="$QUVI_NET_PROXY" HTTP_PROXY="$QUVI_NET_PROXY"
              export https_proxy="$QUVI_NET_PROXY" http_proxy="$QUVI_NET_PROXY"
            fi
            """;

    // 명령은 exec 이 끝나도 남도록 세션을 따로 갖고, 종료 코드는 다 쓴 뒤에 제 이름을 얻는다 — 반쯤 쓴 파일을 끝으로 읽지 않는다.
    static final String LEAVE_SCRIPT = SHELL_PROXY + """
            IFS= read -r -d '' SCRIPT
            mkdir -p "$1" && printf '%s' "$SCRIPT" > "$1/script" || exit 1
            echo 500 2>/dev/null > /proc/self/oom_score_adj || :
            setsid bash -c '
              bash "$1/script" > "$1/output" 2>&1 < /dev/null
              echo "$?" > "$1/exit.part" && mv "$1/exit.part" "$1/exit"
            ' command "$1" > /dev/null 2>&1 < /dev/null &
            """;

    // 첫 줄이 상태이고 나머지가 출력의 끝이다. 프로세스를 찾는 사이에 끝났을 수 있어 종료 코드는 찾은 뒤에 읽는다.
    static final String LEFT_SCRIPT = """
            running=
            if [ ! -f "$1/exit" ]; then
              for dir in /proc/[0-9]*; do
                while IFS= read -r -d '' var; do
                  if [ "$var" = "$2" ]; then running=1; break 2; fi
                done < "$dir/environ"
              done 2>/dev/null
            fi
            if [ -f "$1/exit" ]; then echo "exited $(cat "$1/exit")"
            elif [ -n "$running" ]; then echo running
            else echo gone
            fi
            tail -c "$3" "$1/output" 2>/dev/null || :
            """;

    /** {@link #execScript} 의 명령이 끝났다는 표시 — 표준오류에 이것이 없으면 docker 의 종료 코드는 명령의 것이 아닐 수 있다. */
    static final String ENDED = "quvi-exec-ended";

    // 명령의 표준오류는 표준출력에 섞고, docker exec 의 표준오류에는 끝난 표시와 docker 클라이언트의 말만 남긴다. 표시를 쓰는 fd 3 은 명령에
    // 물려주지 않는다. timeout 은 이 안에서 돈다 — 밖에서 돌면 이 셸이 먼저 죽어 표시도 -k 도 없어진다.
    private static final String END_SCRIPT = "exec 3>&2 2>/dev/null; \"$@\" 2>&1 3>&-; code=$?; printf '%s' " + ENDED
            + " >&3; exit $code";

    private static final Pattern COMMAND_ID = Pattern.compile("[A-Za-z0-9-]+");

    private ContainerArgs() {
    }

    /** 턴이 끝나도 돌게 둔 명령의 스크립트·출력·종료 코드가 놓이는 곳 — 볼륨이라 컨테이너가 다시 떠도 남는다. */
    static String leftDir(String commandId) {
        if (!COMMAND_ID.matcher(commandId).matches()) {
            throw new IllegalArgumentException("not a command id: " + commandId);
        }
        return HOME_DIR + "/.quring-commands/" + commandId;
    }

    /** 표준입력의 스크립트를 띄워 두고 곧 끝나는 {@code docker exec} — {@link #killScript} 가 같은 id 로 끝낸다. */
    static List<String> leaveScript(String name, String commandId) {
        return List.of("exec", "-i", "-w", WORK_DIR, "-e", EXEC_ID + "=" + commandId, name, "bash", "-c", LEAVE_SCRIPT,
                "leave", leftDir(commandId));
    }

    /** @param tailBytes 출력의 끝에서 싣는 만큼 */
    static List<String> leftScript(String name, String commandId, int tailBytes) {
        return List.of("exec", name, "bash", "-c", LEFT_SCRIPT, "left", leftDir(commandId), EXEC_ID + "=" + commandId,
                String.valueOf(tailBytes));
    }

    /** 대화의 컨테이너 이름이자 볼륨 이름 — docker 가 받는 글자만 남기고, 잘려도 다른 대화와 겹치지 않게 전체의 해시를 붙인다. */
    static String name(String sessionId) {
        String safe = UNSAFE.matcher(sessionId).replaceAll("-");
        if (safe.length() > 40) {
            safe = safe.substring(0, 40);
        }
        return "quvi-sbx-" + safe + "-" + hash(sessionId);
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 대화의 작업 공간을 담는 이름 있는 볼륨 — 데몬 쪽의 것이고 호스트 경로를 가리키지 않는다. 파일은 tar 스트림으로 들고 난다. */
    static List<String> volumeCreate(String name, String sessionId) {
        return List.of("volume", "create", "--driver", "local", "--label", LABEL_SESSION + "=" + sessionId, name);
    }

    /**
     * 볼륨에 파일을 쓰는 한 번짜리 컨테이너 — 모델의 코드가 아니라 이 JVM 이 정한 스크립트만 돈다. 샌드박스 컨테이너는 볼륨을
     * 읽기 전용으로(outputs/ 만 쓰기로) 마운트하므로 올린 파일은 이 컨테이너가 넣는다. 벽은 같고(네트워크 없음, 읽기 전용 루트,
     * 권한 회수, 자원 상한) 소유자를 맞추고 파일을 덮는 데 드는 권한 셋만 돌려받는다. 표준입력은 지울
     * 이름의 목록(한 줄에 하나)과 바로 이어지는 파일의 tar 다.
     *
     * @param removeListBytes 표준입력 앞머리에서 지울 이름의 목록이 차지하는 바이트 수 — 없으면 0
     */
    static List<String> volumeWrite(String volume, SandboxSettings s, long uid, long gid, int removeListBytes) {
        List<String> a = new ArrayList<>(List.of("run", "--rm", "-i", "--network", "none", "--read-only", "--cap-drop",
                "ALL", "--cap-add", "CHOWN", "--cap-add", "DAC_OVERRIDE", "--cap-add", "FOWNER", "--security-opt",
                "no-new-privileges", "--user", "0:0"));
        if (s.pidsLimit() > 0) {
            a.addAll(List.of("--pids-limit", String.valueOf(s.pidsLimit())));
        }
        if (!s.memory().isEmpty()) {
            a.addAll(List.of("--memory", s.memory(), "--memory-swap", s.memory()));
        }
        if (!s.cpus().isEmpty()) {
            a.addAll(List.of("--cpus", s.cpus()));
        }
        a.addAll(List.of("--tmpfs", "/tmp:rw,nosuid,size=" + s.tmpSize(), "--mount",
                "type=volume,src=" + volume + ",dst=" + WORK_DIR, "--entrypoint", "sh", s.image(), "-c", WRITE_SCRIPT,
                "sh", String.valueOf(uid), String.valueOf(gid), String.valueOf(removeListBytes)));
        return a;
    }

    /**
     * 문서 하나를 바꾸고 사라지는 컨테이너 — 대화의 볼륨도 무엇도 마운트하지 않는다. 문서는 표준입력으로, 결과는 표준출력으로 간다. 문서는
     * 남이 만든 것이고 LibreOffice 가 이 안에서 여니, 벽은 대화의 컨테이너보다 좁다: 배포가 네트워크를 이름 줬어도 여기는 없다.
     *
     * @param memory 상한 — 배포가 샌드박스의 상한을 정하지 않았어도 여기는 있다
     */
    static List<String> convertDocument(SandboxSettings s, String memory, String script, List<String> scriptArgs) {
        List<String> a = new ArrayList<>(List.of("run", "--rm", "-i", "--init", "--network", "none", "--read-only", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--user", "65534:65534", "--pids-limit", "256",
                "--memory", memory, "--memory-swap", memory));
        if (!s.cpus().isEmpty()) {
            a.addAll(List.of("--cpus", s.cpus()));
        }
        // tmpfs 는 위의 메모리 상한 안에서 센다.
        a.addAll(List.of("--tmpfs", "/tmp:rw,nosuid,nodev,noexec,size=512m", "-w", "/tmp", "--entrypoint", "sh", s.image(), "-c",
                script, "sh"));
        a.addAll(scriptArgs);
        return a;
    }

    // 열지 못하는 폴더에서 find 는 1 로 끝난다 — 들어가지 않고 크기 자리에 '-' 를 단 줄로 낸다. 그러고도 1 이면(도는 사이 바뀐 것)
    // 이름이 빈 줄로 목록이 온전하지 않다고 적는다. 다른 코드는 실패 그대로다.
    private static final String LIST_TOLERATES = " || { r=$?; [ $r -eq 1 ] || exit $r; printf '\\0-\\0-\\0'; }";

    // 올린 원본(root 소유)과 outputs/ 만 센다 — 볼륨에 깔린 도구·캐시를 명령마다 훑지 않는다.
    private static final String LIST_COMMAND =
            "find /work -ignore_readdir_race \\( \\( -type d \\( ! -readable -o ! -executable \\) -o -path '/work/" + OUTPUT_DIR
                    + "/*' -type f ! -readable \\) -printf '%P\\0-\\0-\\0' -prune \\) -o \\( -user root -o -path '/work/" + OUTPUT_DIR
                    + "/*' \\) -type f -printf '%P\\0%s\\0%T@\\0'" + LIST_TOLERATES;

    // 로그인 디렉토리는 컨테이너 사용자의 것이라 위의 목록에 없다. 이름은 작업 공간 기준이다.
    private static final String LIST_LOGIN_COMMAND = "[ -d \"$1\" ] || exit 0; find \"$1\" -ignore_readdir_race "
            + "\\( -type d \\( ! -readable -o ! -executable \\) -o -type f ! -readable \\) -printf '%p\\0-\\0-\\0' -prune "
            + "-o -type f -printf '%p\\0%s\\0%T@\\0'" + LIST_TOLERATES;

    // /work 는 root 소유의 sticky(1777)다 — 컨테이너 사용자는 뿌리에 무엇이든 만들되 root 소유의 올린 원본은 고치지도 지우지도
    // 옮기지도 못한다. 사용자 소유인 곳은 outputs/ 와 홈이다. outputs/ 가 링크로 바뀌어 있으면 걷는다 — 모델이 쓰는 자리라 링크로 다른
    // 곳을 가리킬 수 있다. 지울 이름은 링크를 거치지 않는 정규 경로일 때만 지운다. 그 목록은 이 컨테이너만의 /tmp 에
    // 둔다 — 볼륨에 두면 컨테이너 사용자가 같은 이름으로 써 둔 목록을 root 로 따르게 된다. 끝은 볼륨의 파일 목록이다.
    private static final String WRITE_SCRIPT = String.join("\n",
            "set -e",
            "chown root:root /work",
            "chmod 1777 /work",
            "if [ -L /work/" + OUTPUT_DIR + " ]; then rm -f /work/" + OUTPUT_DIR + "; fi",
            "mkdir -p /work/" + OUTPUT_DIR + " " + HOME_DIR,
            "chown \"$1:$2\" /work/" + OUTPUT_DIR + " /work/" + ORCHESTRATOR_DIR + " " + HOME_DIR,
            "find /work/" + OUTPUT_DIR + " -ignore_readdir_race -type l -delete",
            "removed=$(mktemp)",
            "head -c \"$3\" > \"$removed\"",
            "tar -xf - -C /work",
            "while IFS= read -r n; do",
            "  p=\"/work/$n\"",
            "  if [ \"$(realpath -m -- \"$p\")\" = \"$p\" ]; then rm -f -- \"$p\"; fi",
            "done < \"$removed\"",
            LIST_COMMAND);

    /** 컨테이너 안에서 볼륨의 파일 목록을 뽑는다 — NUL 로 끊은 이름·크기·수정 시각의 반복. 크기가 {@code -} 면 읽지 못한 자리다. */
    static List<String> execList(String name) {
        return List.of("exec", "-w", WORK_DIR, name, "sh", "-c", LIST_COMMAND);
    }

    /** 오케스트레이터의 로그인 디렉토리({@code .orchestrator/<leaf>}) 안의 파일 목록 — 형식은 {@link #execList} 와 같다. */
    static List<String> execListLogin(String name, String leaf) {
        return List.of("exec", "-w", WORK_DIR, name, "sh", "-c", LIST_LOGIN_COMMAND, "list", ORCHESTRATOR_DIR + "/" + leaf);
    }

    static final int NO_FILE = 44;

    // 표준입력으로 여는 것은 '-' 로 시작하는 이름을 옵션으로 읽지 않게 하려는 것이다. 읽는 사이 자란 파일도 상한에서 끊는다.
    private static final String READ_COMMAND = "[ -f \"$1\" ] && [ -r \"$1\" ] || exit " + NO_FILE
            + "; s=$(wc -c < \"$1\") || exit " + NO_FILE + "; echo $s; [ \"$s\" -gt \"$2\" ] || head -c \"$2\" < \"$1\"";

    /** 표준입력의 이름({@code outputs/...}, 한 줄에 하나)의 파일을 tar 로 표준출력에 낸다. */
    static List<String> execTake(String name) {
        return List.of("exec", "-i", "-w", WORK_DIR, name, "tar", "-c", "-f", "-", "--no-recursion",
                "--verbatim-files-from", "-T", "-");
    }

    /** 파일 하나의 크기를 첫 줄에, 크기가 {@code maxBytes} 이하면 내용을 그 뒤에 내는 {@code docker exec}. 읽을 파일이 없으면 {@value #NO_FILE} 로 끝난다. */
    static List<String> execRead(String name, String path, long maxBytes) {
        return List.of("exec", "-w", WORK_DIR, name, "sh", "-c", READ_COMMAND, "read", path, String.valueOf(maxBytes));
    }

    /** 컨테이너가 그 배치로 만들어졌는가를 가르는 표 — 네트워크나 패키지 미러가 다르면 다른 배치다(환경이 다르다). */
    static String layoutOf(SandboxSettings s) {
        String layout = s.network().isEmpty() ? LAYOUT : LAYOUT + "@" + s.network();
        layout = s.packageMirror().isEmpty() ? layout : layout + "#" + s.packageMirror();
        layout = s.netRelayUrl().isEmpty() ? layout : layout + "~net:" + s.netRelayUrl() + "|" + s.netDirect();
        return s.remoteDoorUrl().isEmpty() ? layout : layout + "~remote:" + s.remoteDoorUrl();
    }

    /** 프로필 환경으로 뜨는 컨테이너는 그 환경의 지문까지 배치에 든다 — 프로필이 바뀌면 컨테이너가 바뀐다. */
    static String layoutOf(SandboxSettings s, SandboxEnvironment e) {
        if (e.standard()) {
            return layoutOf(s);
        }
        // 원격 호출의 문을 받지 못하고 만들어진 프로필 컨테이너를 바꾸려는 표다 — LAYOUT 을 올리면 모든 대화의 컨테이너가 바뀐다.
        return layoutOf(s) + "%" + e.fingerprint() + (s.remoteDoorReady() ? "+remote" : "");
    }

    /**
     * 자기 도구를 쓰는 오케스트레이터의 컨테이너가 배치 — 이미지·제공자 프록시·프로필의 환경변수가 다르면 컨테이너를 바꾼다(볼륨은 유지).
     * 프로필의 이미지는 쓰지 않는다: 이 컨테이너의 이미지는 오케스트레이터의 것이다.
     */
    static String layoutOfOwn(SandboxSettings s, SandboxEnvironment e) {
        Map<String, String> env = ownProfileEnv(e);
        return layoutOf(s) + "!own3:" + s.orchestratorImage() + "|" + s.providerProxy() + "|" + ownNoProxy(s)
                + (env.isEmpty() ? "" : "%" + new SandboxEnvironment(e.profile(), "", env).fingerprint());
    }

    static String layoutOfOwn(SandboxSettings s) {
        return layoutOfOwn(s, SandboxEnvironment.standard(s));
    }

    // 오케스트레이터가 실행되고 제공자에 닿는 길과 누구의 계정으로 말하는가를 정하는 이름 — 프로필의 이미지에 맞춰 적은 값이 오면 오케스트레이터가
    // 뜨지 못하거나 다른 계정으로 말한다.
    private static final Pattern OWN_KEEPS = Pattern.compile("(?i)PATH|LD_.*|NODE_OPTIONS|(HTTPS?|NO|ALL)_PROXY"
            + "|(ANTHROPIC|CLAUDE|OPENAI|CODEX)_.*");

    /** 프로필의 환경변수 가운데 자기 도구를 쓰는 오케스트레이터의 컨테이너가 받는 것. */
    static Map<String, String> ownProfileEnv(SandboxEnvironment e) {
        Map<String, String> out = new TreeMap<>(e.env());
        out.keySet().removeIf(n -> OWN_KEEPS.matcher(n).matches());
        return out;
    }

    static List<String> run(String name, String sessionId, SandboxSettings s, String user) {
        return run(name, sessionId, s, SandboxEnvironment.standard(s), user);
    }

    static List<String> run(String name, String sessionId, SandboxSettings s, SandboxEnvironment e, String user) {
        return run(name, sessionId, s, e, user, false);
    }

    /**
     * @param own 자기 도구를 쓰는 오케스트레이터의 컨테이너 — 벽은 같고(SBX-I3), 볼륨이 통째로 쓰기 가능한 작업 디렉토리이며, 제공자로 가는
     *            프록시가 환경에 든다. 이미지는 오케스트레이터의 것이다
     */
    static List<String> run(String name, String sessionId, SandboxSettings s, SandboxEnvironment e, String user,
                            boolean own) {
        return run(name, sessionId, s, e, user, own, "");
    }

    /**
     * @param netToken 대화의 PC 경유 토큰 — 비면 PC 경유 길을 걸지 않는다. 표준 이미지와 오케스트레이터 이미지의 컨테이너에 건다: 프로필
     *                 이미지는 로컬 프록시를 갖는지 알 수 없어, 프록시 환경만 걸면 밖으로 나가는 모든 연결이 닫힌 포트로 간다
     */
    static List<String> run(String name, String sessionId, SandboxSettings s, SandboxEnvironment e, String user,
                            boolean own, String netToken) {
        return run(name, sessionId, s, e, user, own, netToken, "");
    }

    /**
     * @param remoteToken 대화의 원격 호출 값 — 비면 원격 호출의 문을 걸지 않는다. 프로필 이미지의 컨테이너에도 건다: {@code ssh}·{@code scp}·
     *                    {@code secret} 을 담은 이미지면 이 값이 있어야 돌고, 담지 않은 이미지에서는 읽는 것이 없다(SBX-I18)
     */
    static List<String> run(String name, String sessionId, SandboxSettings s, SandboxEnvironment e, String user,
                            boolean own, String netToken, String remoteToken) {
        String image = own ? s.orchestratorImage() : e.image();
        List<String> a = new ArrayList<>(List.of("run", "-d", "--name", name, "--init", "--stop-timeout", "5"));
        a.addAll(List.of("--label", LABEL_SESSION + "=" + sessionId, "--label", LABEL_IMAGE + "=" + image,
                "--label", LABEL_LAYOUT + "=" + (own ? layoutOfOwn(s, e) : layoutOf(s, e))));
        if (own) {
            a.addAll(List.of("--label", LABEL_KIND + "=" + KIND_OWN));
        }
        // 네트워크는 없거나, 배포가 이름 준 하나뿐이다 — 그 네트워크가 도구 서버 말고 닿는 곳이 없어야 한다는 것은 배포의 일이다.
        a.addAll(List.of("--network", s.network().isEmpty() ? "none" : s.network(), "--read-only", "--cap-drop", "ALL", "--security-opt",
                "no-new-privileges"));
        if (s.pidsLimit() > 0) {
            a.addAll(List.of("--pids-limit", String.valueOf(s.pidsLimit())));
        }
        if (!s.memory().isEmpty()) {
            // 스왑을 같은 값으로 막아 메모리 상한이 디스크로 새지 않게 한다.
            a.addAll(List.of("--memory", s.memory(), "--memory-swap", s.memory()));
        }
        if (!s.cpus().isEmpty()) {
            a.addAll(List.of("--cpus", s.cpus()));
        }
        a.addAll(List.of("--user", user, "--tmpfs", "/tmp:rw,nosuid,size=" + s.tmpSize(), "-e",
                "HOME=" + HOME_DIR, "-w", WORK_DIR));
        // 모델의 셸이 쓰라고 주는 이름 — 오케스트레이터는 자기 환경을 이름의 목록으로 거르므로(AGH-I22) 무엇이 셸의 것인지 함께 알려 준다.
        Set<String> shell = new LinkedHashSet<>();
        if (own) {
            // 제공자에 닿는 길은 이 프록시다 — 프록시는 제공자 호스트로만 전달한다.
            // MCP 릴레이·패키지 미러·직접 허용 호스트는 프록시를 거치지 않고 벽이 열어 둔 길로 직접 닿는다.
            String noProxy = ownNoProxy(s);
            for (String key : List.of("HTTPS_PROXY", "HTTP_PROXY", "https_proxy", "http_proxy")) {
                a.addAll(List.of("-e", key + "=" + s.providerProxy()));
            }
            a.addAll(List.of("-e", "NO_PROXY=" + noProxy, "-e", "no_proxy=" + noProxy));
            // 프록시 변수는 그대로 제공자의 것이다. 로컬 프록시를 가진 이미지가 오케스트레이터를 띄울 때 자기 것으로 바꾸고, 그 프록시는 제공자 프록시에
            // 먼저 묻고 그것이 나르지 않는 연결을 표준 컨테이너와 같은 길로 보낸다(나갈 수 있는지는 벽이 정한다) — 프록시가 없는 옛 이미지에서도
            // 제공자에는 닿는다.
            a.addAll(List.of("-e", "QUVI_NET_DIRECT=" + noProxy, "-e", "QUVI_NET_UPSTREAM=" + s.providerProxy()));
            if (s.netViaPcReady() && !netToken.isEmpty()) {
                a.addAll(List.of("-e", "QUVI_NET_RELAY_URL=" + s.netRelayUrl(), "-e", "QUVI_NET_TOKEN=" + netToken));
            }
        } else if (e.standard() && s.netViaPcReady() && !netToken.isEmpty()) {
            a.addAll(netViaPc(s, netToken));
        }
        if (s.remoteDoorReady() && !remoteToken.isEmpty()) {
            a.addAll(List.of("-e", REMOTE_URL + "=" + s.remoteDoorUrl(), "-e", REMOTE_TOKEN + "=" + remoteToken));
            shell.addAll(List.of(REMOTE_URL, REMOTE_TOKEN));
        }
        if (!s.packageMirror().isEmpty()) {
            // 패키지는 이 미러로만 받는다 — direct 로 돌아가는 길이 없다. 미러는 go 의 checksum DB 를 중계하지 않아 그 검증은 하지 못한다(GONOSUMDB).
            a.addAll(List.of("-e", "GOPROXY=" + s.packageMirror() + "/go", "-e", "GONOSUMDB=*", "-e", "npm_config_registry=" + s.packageMirror() + "/npm/", "-e",
                    "PIP_INDEX_URL=" + s.packageMirror() + "/pypi/simple", "-e", "PIP_TRUSTED_HOST=" + hostOf(s.packageMirror())));
            shell.addAll(List.of("GOPROXY", "GONOSUMDB", "npm_config_registry", "PIP_INDEX_URL", "PIP_TRUSTED_HOST"));
        }
        // 프로필의 환경변수는 마지막에 와서 같은 이름이면 앞선 값을 덮는다 — 이름은 프로필을 저장할 때 걸러졌다(SandboxProfiles).
        Map<String, String> profile = own ? ownProfileEnv(e) : e.env();
        profile.forEach((n, v) -> a.addAll(List.of("-e", n + "=" + v)));
        shell.addAll(profile.keySet());
        if (own && !shell.isEmpty()) {
            a.addAll(List.of("-e", SHELL_ENV + "=" + String.join(",", shell)));
        }
        // 볼륨이 통째로 쓰기 가능한 작업 디렉토리다 — 사람에게 가는 길은 outputs/ 를 꺼내는 것 하나다(SBX-I12).
        a.addAll(List.of("--mount", "type=volume,src=" + name + ",dst=" + WORK_DIR));
        a.add(image);
        return a;
    }

    /** 컨테이너의 환경변수 가운데 모델의 셸이 쓰는 것의 이름들(쉼표) — Claude 사이드카가 읽는다. */
    static final String SHELL_ENV = "QUVI_SHELL_ENV";

    /** 샌드박스의 {@code ssh}·{@code scp}·{@code secret} 이 읽는 이름 — 문의 주소, 대화의 값, 그 턴의 원격 서버(RD-C2). */
    static final String REMOTE_URL = "QUVI_REMOTE_URL";
    static final String REMOTE_TOKEN = "QUVI_REMOTE_TOKEN";
    static final String REMOTE_DIRS = "QUVI_REMOTE_DIRS";

    /**
     * 한 턴의 원격 서버를 스크립트 앞에 싣는 줄 — 컨테이너의 환경은 만들 때 정해지지만 대화의 원격 서버는 턴마다 바뀐다. 붙은 것이 없으면
     * 이름을 지운다. 값은 작은따옴표 하나로 감싼다: 별칭·호스트·디렉토리에는 제어 문자가 없고, 작은따옴표는 닫고 다시 연다.
     */
    static String remoteDirsLine(String json) {
        if (json == null || json.isEmpty()) {
            return "unset " + REMOTE_DIRS + "\n";
        }
        return "export " + REMOTE_DIRS + "='" + json.replace("'", "'\\''") + "'\n";
    }

    /** 자기 도구를 쓰는 오케스트레이터 컨테이너가 프록시를 거치지 않고 직접 닿아야 하는 호스트 목록. */
    static String ownNoProxy(SandboxSettings s) {
        Set<String> direct = new LinkedHashSet<>(List.of("localhost", "127.0.0.1"));
        for (String host : new String[] {hostOf(s.orchestratorRelayUrl()), hostOf(s.packageMirror()),
                hostOf(s.netRelayUrl().replaceFirst("^ws", "http")), hostOf(s.remoteDoorUrl())}) {
            if (!host.isEmpty()) {
                direct.add(host);
            }
        }
        for (String host : s.netDirect().split(",")) {
            if (!host.isBlank()) {
                direct.add(host.trim());
            }
        }
        return String.join(",", direct);
    }

    /** 로컬 프록시의 주소 — 컨테이너 안의 프록시 프로그램이 듣는 곳이다({@code quring-net-proxy}). */
    static final String NET_PROXY = "http://127.0.0.1:18480";

    /**
     * PC 경유 길 — 로컬 프록시를 클라이언트에 알리고, 프록시에는 문의 주소·토큰·늘 직접 닿을 호스트를 준다. 공인 주소는 프록시가 직접 연결하고
     * 비공인 주소만 문으로 간다. 미러·문 자신·원격 호출의 문·배포가 적은 이름은 프록시를 거치지 않는다(벽이 이미 열어 둔 곳이다).
     */
    static List<String> netViaPc(SandboxSettings s, String netToken) {
        List<String> direct = new ArrayList<>(List.of("localhost", "127.0.0.1"));
        for (String host : new String[] {hostOf(s.packageMirror()), hostOf(s.netRelayUrl().replaceFirst("^ws", "http")),
                hostOf(s.remoteDoorUrl())}) {
            if (!host.isEmpty()) {
                direct.add(host);
            }
        }
        for (String host : s.netDirect().split(",")) {
            if (!host.isBlank()) {
                direct.add(host.trim());
            }
        }
        String noProxy = String.join(",", direct);
        List<String> a = new ArrayList<>();
        for (String key : List.of("HTTPS_PROXY", "HTTP_PROXY", "https_proxy", "http_proxy")) {
            a.addAll(List.of("-e", key + "=" + NET_PROXY));
        }
        a.addAll(List.of("-e", "NO_PROXY=" + noProxy, "-e", "no_proxy=" + noProxy, "-e", "QUVI_NET_DIRECT=" + noProxy, "-e",
                "QUVI_NET_RELAY_URL=" + s.netRelayUrl(), "-e", "QUVI_NET_TOKEN=" + netToken));
        return a;
    }

    /**
     * 스크립트 하나를 돌리는 {@code docker exec}. 스크립트는 인자가 아니라 표준입력으로 간다(길이 한도) — 컨테이너 안의 {@code timeout}
     * 이 시간이 지나면 프로세스를 끝낸다(도커 클라이언트를 끊어서는 컨테이너 안의 프로세스가 끝나지 않는다). 명령의 출력은 표준오류까지
     * 표준출력으로 나오고, 명령이 끝나면 표준오류에 {@link #ENDED} 가 나온다.
     *
     * @param execId         이 실행 하나의 이름 — {@link #killScript} 가 이것으로 프로세스를 찾는다
     * @param timeoutSeconds 0 이하면 시간 제한이 없다
     */
    static List<String> execScript(String name, String execId, long timeoutSeconds) {
        List<String> a = new ArrayList<>(List.of("exec", "-i", "-w", WORK_DIR, "-e", EXEC_ID + "=" + execId, name,
                "bash", "-c", END_SCRIPT, "run"));
        if (timeoutSeconds > 0) {
            a.addAll(List.of("timeout", "-k", "2", String.valueOf(timeoutSeconds)));
        }
        a.addAll(List.of("bash", "-c", SHELL_PROXY + "IFS= read -r -d '' SCRIPT; eval \"$SCRIPT\""));
        return a;
    }

    /** {@link #execScript} 로 띄운 명령 하나를 컨테이너 안에서 끝내는 {@code docker exec} — 같은 {@code execId} 를 물려받은 프로세스 전부다. */
    static List<String> killScript(String name, String execId) {
        return List.of("exec", name, "bash", "-c", KILL_SCRIPT, "kill", EXEC_ID + "=" + execId);
    }

    /** 끝난 턴이 남긴 백그라운드 작업이 있으면 {@code found}, 없으면 {@code none} 을 내는 {@code docker exec}. */
    static List<String> backgroundScript(String name) {
        return List.of("exec", name, "bash", "-c", BACKGROUND_SCRIPT, "background", "/proc", SIDECAR_DIR);
    }

    /**
     * 다른 계정으로 뜬 {@code keeper} 를 끝낸다. 어느 계정으로 떴는지는 컨테이너에 적어 둔다 — 다음 말은 그것을 띄운 적 없는 인스턴스가 받을 수 있다.
     *
     * @param keeper  {@link OrchestratorHome#keeper}
     * @param mark    컨테이너 안에서 계정을 적는 파일
     * @param account 이제 열 계정의 디렉토리 — 그 해시만 컨테이너에 간다
     * @param known   적힌 것이 없어도 다른 계정의 것임을 안다
     */
    static List<String> endKeeper(String name, String keeper, String mark, String account, boolean known) {
        return List.of("exec", name, "bash", "-c", END_KEEPER_SCRIPT, "end-keeper", "/proc", keeper, mark, hash(account),
                known ? "known" : "");
    }

    /**
     * 통로 프로세스를 컨테이너 안에 띄우는 {@code docker exec -i}. 환경은 이름만 싣는다({@code -e NAME}) — 값은 도커 클라이언트의
     * 환경에서 가고 이 인자에는 없다.
     */
    static List<String> execChannel(String name, Map<String, String> env, List<String> command) {
        List<String> a = new ArrayList<>(List.of("exec", "-i", "-w", WORK_DIR));
        for (String key : env.keySet()) {
            if (!ENV_NAME.matcher(key).matches() || key.startsWith("DOCKER_")) {
                throw new IllegalArgumentException("컨테이너 환경에 둘 수 없는 이름: " + key);
            }
            a.add("-e");
            a.add(key);
        }
        a.add(name);
        a.addAll(command);
        return a;
    }

    static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
