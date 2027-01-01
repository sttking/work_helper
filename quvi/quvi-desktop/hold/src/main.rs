//! `quring-hold probe` says whether this PC can hold a program (PCF-I7), and starts nothing.
//! `quring-hold run` reads from its standard input what to open and what to deny, runs `quring-hold-try` beside it held to
//! that, and prints what came of the attempts. No network is granted. No folder's permission is changed.
//! `quring-hold serve` takes one line that says what to open and what to deny, and starts `quring-files` beside it held to
//! that: the rest of the standard input and all of the output are that program's. When it could not be started so held, the
//! answer is `{"ready":false}` and nothing runs.
//! `quring-hold pc` says where this PC keeps its own folders, its drives and its names, and starts nothing.
//! `quring-hold shell <program> <arguments>` runs a command out of the places that `close` closed; `open` takes that back, and
//! `reach` says whether such a command would open a file (keep/mod.rs).
//! `quring-hold bin` reads a file's path and identity from its standard input and puts it in the recycle bin; `unbin` takes it back.
//!
//! Every answer is one line of JSON. The diagnostic data MXC sends is left out of the build (Dockerfile).

#[cfg(windows)]
mod held {
    use mxc_sdk::v1::{self, policy::FilesystemPolicy, ContainerRequest, Containment, WaitResult};
    use serde::Deserialize;
    use serde_json::{json, Value};
    use std::io::Read;
    use std::os::windows::io::AsHandle;

    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase", deny_unknown_fields)]
    struct Hold {
        read_only: Vec<String>,
        read_write: Vec<String>,
        denied: Vec<String>,
        /// The attempts for `quring-hold-try`, as it takes them.
        attempts: String,
    }

    pub fn probe() -> Value {
        match v1::probe(None) {
            Ok(p) => json!({
                "ok": true,
                "holds": p.probes.base_container_api_present && p.probes.base_container_supports_deny_paths,
                "present": p.probes.base_container_api_present,
                "deniesPaths": p.probes.base_container_supports_deny_paths,
                "why": p.error,
            }),
            Err(e) => json!({ "ok": false, "error": e.to_string() }),
        }
    }

    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase", deny_unknown_fields)]
    struct Kept {
        read_only: Vec<String>,
        /// The one folder a save writes in.
        #[serde(default)]
        read_write: Vec<String>,
        denied: Vec<String>,
    }

    /// One line, and not a byte after it: what follows is the held program's.
    fn first_line() -> Result<String, String> {
        let input = std::io::stdin().as_handle().try_clone_to_owned().map_err(|e| e.to_string())?;
        let mut input = std::fs::File::from(input);
        let mut line = Vec::new();
        let mut byte = [0];
        while input.read(&mut byte).map_err(|e| e.to_string())? == 1 && byte[0] != b'\n' {
            line.push(byte[0]);
        }
        String::from_utf8(line).map_err(|e| e.to_string())
    }

    /// Returns the held program's exit code, once it ended.
    pub fn serve() -> Result<i32, String> {
        let kept: Kept = serde_json::from_str(&first_line()?).map_err(|e| e.to_string())?;
        let here = std::env::current_exe().map_err(|e| e.to_string())?;
        let folder = here.parent().ok_or("no folder")?.to_string_lossy().into_owned();
        let mut readonly_paths = kept.read_only;
        // Its own folder lies in the application data, which is denied; the closer path counts.
        readonly_paths.push(folder.clone());
        let request = ContainerRequest {
            containment: Containment::Process,
            filesystem: Some(FilesystemPolicy { readonly_paths, readwrite_paths: kept.read_write, denied_paths: kept.denied, ..Default::default() }),
            working_directory: Some(folder.clone()),
            ..ContainerRequest::new(format!("\"{folder}\\quring-files.exe\""))
        };
        let mut options = v1::SpawnExtendedOptions::default();
        options.stdio = v1::SpawnStdio::Inherit;
        let mut held = v1::spawn_with_extended_options(request, options).map_err(|e| e.to_string())?;
        match held.wait().map_err(|e| e.to_string())? {
            WaitResult::Exited(code) => Ok(code as i32),
            WaitResult::TimedOut => Ok(1),
        }
    }

    pub fn run() -> Value {
        match held() {
            Ok(v) => v,
            Err(e) => json!({ "ok": false, "error": e }),
        }
    }

    fn held() -> Result<Value, String> {
        let mut text = String::new();
        std::io::stdin().read_to_string(&mut text).map_err(|e| e.to_string())?;
        let hold: Hold = serde_json::from_str(&text).map_err(|e| e.to_string())?;
        if hold.attempts.is_empty() || !hold.attempts.bytes().all(|b| b.is_ascii_hexdigit()) {
            return Err("the attempts are not hexadecimal".into());
        }
        let here = std::env::current_exe().map_err(|e| e.to_string())?;
        let folder = here.parent().ok_or("no folder")?.to_string_lossy().into_owned();
        let mut read_only = hold.read_only;
        // The held program itself has to be readable to start.
        read_only.push(folder.clone());
        let request = ContainerRequest {
            containment: Containment::Process,
            filesystem: Some(FilesystemPolicy {
                readonly_paths: read_only,
                readwrite_paths: hold.read_write,
                denied_paths: hold.denied,
                ..Default::default()
            }),
            working_directory: Some(folder.clone()),
            timeout_ms: Some(60_000),
            ..ContainerRequest::new(format!("\"{folder}\\quring-hold-try.exe\" {}", hold.attempts))
        };
        let done = v1::run(request, Default::default()).map_err(|e| e.to_string())?;
        let code = match done.outcome {
            WaitResult::Exited(code) => code,
            WaitResult::TimedOut => return Err("the held program did not end in time".into()),
        };
        let out = String::from_utf8_lossy(&done.stdout);
        match serde_json::from_str::<Value>(out.trim()) {
            Ok(outcomes) if code == 0 => Ok(json!({ "ok": true, "outcomes": outcomes, "warnings": done.warnings })),
            _ => Err(format!(
                "the held program ended with {code:#x}: {}",
                String::from_utf8_lossy(&done.stderr).chars().take(400).collect::<String>()
            )),
        }
    }
}

#[cfg(windows)]
mod bin;
#[cfg(windows)]
mod disk;
#[cfg(windows)]
mod keep;
#[cfg(windows)]
mod pc;

#[cfg(windows)]
fn answer(verb: &str) -> Option<serde_json::Value> {
    match verb {
        "serve" => match held::serve() {
            Ok(code) => std::process::exit(code),
            Err(e) => Some(serde_json::json!({ "ready": false, "error": e })),
        },
        "shell" => match keep::shell(&std::env::args().skip(2).collect::<Vec<_>>()) {
            Ok(code) => std::process::exit(code),
            Err(e) => {
                eprintln!("quring-hold: the command was not started: {e}");
                std::process::exit(1);
            }
        },
        "close" => Some(keep::close()),
        "open" => Some(keep::open()),
        "reach" => Some(keep::reach()),
        "pc" => Some(pc::pc()),
        "probe" => Some(held::probe()),
        "run" => Some(held::run()),
        "bin" => Some(bin::put()),
        "unbin" => Some(bin::back()),
        _ => None,
    }
}

#[cfg(not(windows))]
fn answer(_verb: &str) -> Option<serde_json::Value> {
    None
}

fn main() {
    match std::env::args().nth(1).and_then(|v| answer(&v)) {
        Some(v) => println!("{v}"),
        None => {
            eprintln!("usage: quring-hold probe | run | serve | shell | close | open | reach | pc | bin | unbin");
            std::process::exit(2);
        }
    }
}
