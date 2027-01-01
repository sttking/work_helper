//! Tries the file actions it is given, as whoever started it may, and prints what came of each. Held, it is started by
//! `quring-hold run`. It stands apart from that program because the held process has no window system: it links nothing but
//! the standard library.
//!
//! Its one argument is the attempts as JSON in hexadecimal, so no path has to survive the quoting of a command line.
use serde::{Deserialize, Serialize};
use std::fs::{self, OpenOptions};
use std::io::{self, Read, Write};

#[derive(Deserialize)]
struct Attempt {
    id: String,
    #[serde(rename = "do")]
    action: Action,
    path: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
enum Action {
    Read,
    List,
    Create,
    Overwrite,
    /// The file's attributes, without opening its content.
    Attributes,
}

#[derive(Serialize)]
struct Outcome {
    id: String,
    ok: bool,
    /// The operating system's error number.
    #[serde(skip_serializing_if = "Option::is_none")]
    code: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    text: Option<String>,
}

const MAX_TEXT: u64 = 256;

fn act(a: &Attempt) -> io::Result<Option<String>> {
    match a.action {
        Action::Read => {
            let mut bytes = Vec::new();
            fs::File::open(&a.path)?.take(MAX_TEXT).read_to_end(&mut bytes)?;
            Ok(Some(String::from_utf8_lossy(&bytes).into_owned()))
        }
        Action::List => fs::read_dir(&a.path)?.collect::<io::Result<Vec<_>>>().map(|_| None),
        Action::Create => OpenOptions::new().write(true).create_new(true).open(&a.path)?.write_all(b"held").map(|_| None),
        Action::Overwrite => OpenOptions::new().write(true).truncate(true).open(&a.path)?.write_all(b"held").map(|_| None),
        Action::Attributes => attributes(&a.path).map(Some),
    }
}

#[cfg(windows)]
fn attributes(path: &str) -> io::Result<String> {
    use std::os::windows::fs::MetadataExt;
    Ok(fs::symlink_metadata(path)?.file_attributes().to_string())
}

#[cfg(not(windows))]
fn attributes(path: &str) -> io::Result<String> {
    fs::symlink_metadata(path).map(|_| "0".to_string())
}

fn unhex(s: &str) -> Option<Vec<u8>> {
    if s.len() % 2 != 0 || !s.is_ascii() {
        return None;
    }
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16).ok()).collect()
}

fn outcomes(arg: &str) -> Option<Vec<Outcome>> {
    let attempts: Vec<Attempt> = serde_json::from_slice(&unhex(arg)?).ok()?;
    Some(
        attempts
            .iter()
            .map(|a| match act(a) {
                Ok(text) => Outcome { id: a.id.clone(), ok: true, code: None, text },
                Err(e) => Outcome { id: a.id.clone(), ok: false, code: e.raw_os_error(), text: None },
            })
            .collect(),
    )
}

fn main() {
    let done = std::env::args().nth(1).and_then(|a| outcomes(&a));
    match done.and_then(|o| serde_json::to_string(&o).ok()) {
        Some(json) => println!("{json}"),
        None => {
            eprintln!("the attempts could not be read");
            std::process::exit(2);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hex(s: &str) -> String {
        s.bytes().map(|b| format!("{b:02x}")).collect()
    }

    #[test]
    fn each_attempt_says_what_came_of_it() {
        let dir = std::env::temp_dir().join(format!("quring-hold-try-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join("메모.txt"), "hello").unwrap();
        let at = |n: &str| dir.join(n).to_string_lossy().into_owned();
        let attempts = serde_json::json!([
            { "id": "read", "do": "read", "path": at("메모.txt") },
            { "id": "list", "do": "list", "path": at("") },
            { "id": "missing", "do": "read", "path": at("none.txt") },
            { "id": "create", "do": "create", "path": at("new.txt") },
            { "id": "again", "do": "create", "path": at("new.txt") },
            { "id": "over", "do": "overwrite", "path": at("메모.txt") },
        ]);

        let out = outcomes(&hex(&attempts.to_string())).unwrap();

        let ok: Vec<bool> = out.iter().map(|o| o.ok).collect();
        assert_eq!(ok, [true, true, false, true, false, true]);
        assert_eq!(out[0].text.as_deref(), Some("hello"));
        assert!(out[2].code.is_some());
        assert_eq!(fs::read_to_string(dir.join("메모.txt")).unwrap(), "held");
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn what_is_not_a_list_of_attempts_is_refused() {
        assert!(outcomes("zz").is_none());
        assert!(outcomes("abc").is_none());
        assert!(outcomes(&hex("{}")).is_none());
        assert!(outcomes("한").is_none());
    }
}
