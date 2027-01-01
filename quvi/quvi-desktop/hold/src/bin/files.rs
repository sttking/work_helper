//! The file helper (docs/spec/pc_files.md): opens files and folders, tells what each really is, and hands over what is in
//! them through that same opening (PCF-I4). It judges nothing; the app judges what was opened and then asks for the content or
//! closes it. Held, it is started by `quring-hold serve` (PCF-I7).
//!
//! A save is a new file made beside, filled, and put in the old one's place in one step of the system's (`make`, `write`,
//! `place`): whatever breaks off before that step, the old file stands as it was (PCF-I11). A move is one such step too.
//!
//! It also tells the words of an opened file (`look`), for the app to look through before the file leaves the PC (PCF-I6). The app
//! starts a helper of its own for that: a file made to break a reader ends that one (`limit.rs`), and nothing else.
//!
//! One line of JSON a request, one line an answer, in order. It ends when its standard input does.
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::io::{self, BufRead, Write};

#[derive(Deserialize)]
struct Request {
    n: u64,
    #[serde(flatten)]
    action: Action,
}

#[derive(Deserialize)]
#[serde(tag = "do", rename_all = "lowercase")]
enum Action {
    /// `content`: for reading what is in the file; otherwise only what it is, which never fetches an online-only one.
    Open { path: String, content: bool },
    /// What is directly in an opened folder.
    List { h: u64 },
    Read { h: u64, offset: u64, len: u32 },
    /// The words of an opened file, or why there are none (`look::Look`).
    Look { h: u64 },
    /// A new file `name` in the opened folder, or in the folder of the opened file. It is gone when it is closed or the helper
    /// ends before it was placed.
    Make { h: u64, name: String },
    Write { h: u64, offset: u64, data: String },
    /// Gives the made file the name `name` in its folder and closes it. `content` is the fingerprint of all that was written.
    /// Without `over` nothing may stand there.
    Place { h: u64, name: String, content: String, over: Option<Over> },
    /// Gives the opened file the name `name` in the opened folder `into` and closes it. Nothing may stand there.
    Move { h: u64, into: u64, name: String },
    Close { h: u64 },
}

/// The opened file that is replaced, and the fingerprint of what the change was made on.
#[derive(Deserialize)]
struct Over {
    h: u64,
    was: String,
}

/// Why the made file was not placed though nothing failed. The old file stands as it was.
#[derive(Serialize)]
#[serde(rename_all = "lowercase")]
#[cfg_attr(not(windows), allow(dead_code))]
enum Kept {
    /// It is not what the change was made on.
    Changed,
    /// The person marked it read-only.
    Readonly,
    /// It has other names, which would go on leading to the old content.
    Names,
    /// It has what a new file cannot be given: its own permissions, its encryption, what is attached to it.
    Attached,
}

/// Why a file was not moved though nothing failed. It stands where it was.
#[derive(Serialize)]
#[serde(rename_all = "lowercase")]
enum Stays {
    /// The file or the folder is not where it was when it was opened, or another has its name.
    Changed,
    /// The folder is on another drive: the system would only copy it there.
    Drive,
}

/// What an opened file or folder is.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Opened {
    final_path: String,
    /// Null when it has more than one name and they could not be read.
    names: Option<Vec<String>>,
    /// Its own identity and those of the folders above it, but the drive's root. Null on a disk that gives none.
    ids: Option<Vec<String>>,
    /// `ids` ends below the drive's root: a held helper may not look at the folders above what is opened to it.
    above_unread: bool,
    folder: bool,
    size: u64,
    /// Milliseconds since 1970.
    modified: i64,
    online_only: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Entry {
    name: String,
    folder: bool,
    /// It leads elsewhere: a link or a junction.
    link: bool,
    size: u64,
    modified: i64,
}

#[path = "files/limit.rs"]
mod limit;
#[path = "files/look.rs"]
mod look;

const MAX_PART: u32 = 4 * 1024 * 1024;

#[cfg(windows)]
#[path = "../disk.rs"]
mod disk;
#[cfg(windows)]
#[path = "files/windows.rs"]
mod system;
#[cfg(not(windows))]
#[path = "files/unix.rs"]
mod system;

#[derive(Default)]
struct Helper {
    open: HashMap<u64, system::Handle>,
    last: u64,
}

impl Helper {
    fn act(&mut self, action: Action) -> io::Result<Value> {
        match action {
            Action::Open { path, content } => {
                let (handle, opened) = system::open(&path, content)?;
                self.last += 1;
                self.open.insert(self.last, handle);
                let mut v = serde_json::to_value(opened)?;
                v["h"] = json!(self.last);
                Ok(v)
            }
            Action::List { h } => Ok(json!({ "entries": system::list(self.get(h)?)? })),
            Action::Read { h, offset, len } => {
                let bytes = system::read(self.get(h)?, offset, len.min(MAX_PART) as usize)?;
                Ok(json!({ "data": base64(&bytes) }))
            }
            Action::Look { h } => {
                let handle = self.get(h)?;
                Ok(serde_json::to_value(look::look(|offset, len| system::read(handle, offset, len))?)?)
            }
            Action::Make { h, name } => {
                one_name(&name)?;
                let (handle, opened) = system::make(self.get(h)?, &name)?;
                self.last += 1;
                self.open.insert(self.last, handle);
                let mut v = serde_json::to_value(opened)?;
                v["h"] = json!(self.last);
                Ok(v)
            }
            Action::Write { h, offset, data } => {
                system::write(self.get(h)?, offset, &unbase64(&data).ok_or(io::ErrorKind::InvalidInput)?)?;
                Ok(json!({}))
            }
            Action::Place { h, name, content, over } => {
                one_name(&name)?;
                if fingerprint(self.get(h)?)? != content {
                    return Err(io::ErrorKind::InvalidData.into());
                }
                // Closed with this action: some disks replace only a file that nobody has open.
                let over = match over {
                    None => None,
                    Some(o) => Some((self.open.remove(&o.h).ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "not open"))?, o.was)),
                };
                let placed = system::place(self.get(h)?, &name, over)?;
                // Closed at once, placed or not: a program that opens the file is not to find it held.
                self.open.remove(&h);
                Ok(match placed {
                    Ok(opened) => {
                        let mut v = serde_json::to_value(opened)?;
                        v["placed"] = json!(true);
                        v
                    }
                    Err(why) => json!({ "placed": false, "why": why }),
                })
            }
            Action::Move { h, into, name } => {
                one_name(&name)?;
                // Closed with this action, moved or not.
                let old = self.open.remove(&h).ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "not open"))?;
                Ok(match system::move_to(old, self.get(into)?, &name)? {
                    Ok(opened) => {
                        let mut v = serde_json::to_value(opened)?;
                        v["moved"] = json!(true);
                        v
                    }
                    Err(why) => json!({ "moved": false, "why": why }),
                })
            }
            Action::Close { h } => {
                self.open.remove(&h);
                Ok(json!({}))
            }
        }
    }

    fn get(&self, h: u64) -> io::Result<&system::Handle> {
        self.open.get(&h).ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "not open"))
    }

    fn answer(&mut self, line: &str) -> Value {
        let request: Request = match serde_json::from_str(line) {
            Ok(r) => r,
            Err(e) => return json!({ "n": null, "ok": false, "error": e.to_string() }),
        };
        match self.act(request.action) {
            Ok(mut v) => {
                v["n"] = json!(request.n);
                v["ok"] = json!(true);
                v
            }
            // The number only: the system's words may be in any language.
            Err(e) => json!({ "n": request.n, "ok": false, "code": e.raw_os_error(), "error": format!("{:?}", e.kind()) }),
        }
    }
}

/// A name in a folder and nothing that leads out of it, or to a stream of a file.
fn one_name(name: &str) -> io::Result<()> {
    let leads = name.is_empty() || name.chars().all(|c| c == '.') || name.contains(['/', '\\', ':', '\0']);
    if leads { Err(io::ErrorKind::InvalidInput.into()) } else { Ok(()) }
}

fn fingerprint(h: &system::Handle) -> io::Result<String> {
    let mut hash = Sha256::new();
    let mut at = 0;
    loop {
        let part = system::read(h, at, MAX_PART as usize)?;
        if part.is_empty() {
            return Ok(hash.finalize().iter().map(|b| format!("{b:02x}")).collect());
        }
        at += part.len() as u64;
        hash.update(&part);
    }
}

const LETTERS: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

fn unbase64(text: &str) -> Option<Vec<u8>> {
    let mut of = [0xffu8; 256];
    LETTERS.iter().enumerate().for_each(|(i, l)| of[*l as usize] = i as u8);
    let text = text.as_bytes();
    if text.len() % 4 != 0 {
        return None;
    }
    let pad = text.iter().rev().take(2).take_while(|b| **b == b'=').count();
    let mut out = Vec::with_capacity(text.len() / 4 * 3);
    for c in text[..text.len() - pad].chunks(4) {
        let mut n = 0u32;
        for i in 0..4 {
            let v = c.get(i).map_or(0, |b| of[*b as usize]);
            if v == 0xff {
                return None;
            }
            n = n << 6 | v as u32;
        }
        out.extend_from_slice(&n.to_be_bytes()[1..c.len()]);
    }
    Some(out)
}

fn base64(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for c in bytes.chunks(3) {
        let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
        for i in 0..4 {
            out.push(if i <= c.len() { LETTERS[(n >> (18 - 6 * i)) as usize & 63] as char } else { '=' });
        }
    }
    out
}

fn main() -> io::Result<()> {
    let mut helper = Helper::default();
    let mut out = io::stdout().lock();
    writeln!(out, "{}", json!({ "ready": true }))?;
    out.flush()?;
    for line in io::stdin().lock().lines() {
        writeln!(out, "{}", helper.answer(&line?))?;
        out.flush()?;
    }
    Ok(())
}

#[cfg(all(test, unix))]
mod tests {
    //! boundary — what was opened is what is told and read, whatever happens to its name afterwards.
    //!
    //! Rule: PCF-I4, PCF-I5
    use super::*;
    use std::fs;

    struct Made(std::path::PathBuf);
    impl Made {
        fn new(name: &str) -> Self {
            let dir = std::env::temp_dir().join(format!("quring-files-{}-{name}", std::process::id()));
            fs::create_dir_all(&dir).unwrap();
            Made(dir.canonicalize().unwrap())
        }
        fn path(&self, name: &str) -> String {
            self.0.join(name).to_string_lossy().into_owned()
        }
    }
    impl Drop for Made {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    fn ask(h: &mut Helper, v: Value) -> Value {
        h.answer(&v.to_string())
    }

    #[test]
    fn a_file_exchanged_after_it_was_opened_is_not_what_is_read() {
        let made = Made::new("exchanged");
        fs::write(made.path("a.txt"), "first").unwrap();
        let mut h = Helper::default();
        let o = ask(&mut h, json!({ "n": 1, "do": "open", "path": made.path("a.txt"), "content": true }));
        assert_eq!(o["finalPath"], made.path("a.txt"));
        fs::rename(made.path("a.txt"), made.path("b.txt")).unwrap();
        fs::write(made.path("a.txt"), "other").unwrap();
        let r = ask(&mut h, json!({ "n": 2, "do": "read", "h": o["h"], "offset": 0, "len": 100 }));
        assert_eq!((&r["data"], &r["n"]), (&json!(base64(b"first")), &json!(2)));
    }

    #[test]
    fn a_link_is_told_by_where_it_leads() {
        let made = Made::new("link");
        fs::create_dir(made.path("closed")).unwrap();
        fs::write(made.path("closed/a.txt"), "x").unwrap();
        std::os::unix::fs::symlink(made.path("closed"), made.path("open")).unwrap();
        let mut h = Helper::default();
        let o = ask(&mut h, json!({ "n": 1, "do": "open", "path": made.path("open/a.txt"), "content": false }));
        assert_eq!(o["finalPath"], made.path("closed/a.txt"));
        let folder = ask(&mut h, json!({ "n": 2, "do": "open", "path": made.0.to_string_lossy(), "content": false }));
        let l = ask(&mut h, json!({ "n": 3, "do": "list", "h": folder["h"] }));
        let links: Vec<_> = l["entries"].as_array().unwrap().iter().filter(|e| e["link"] == true).map(|e| &e["name"]).collect();
        assert_eq!(links, [&json!("open")]);
    }

    #[test]
    fn a_file_with_a_second_name_says_so() {
        let made = Made::new("names");
        fs::write(made.path("a.txt"), "x").unwrap();
        fs::hard_link(made.path("a.txt"), made.path("b.txt")).unwrap();
        let mut h = Helper::default();
        let o = ask(&mut h, json!({ "n": 1, "do": "open", "path": made.path("a.txt"), "content": false }));
        assert_eq!((&o["ok"], &o["names"]), (&json!(true), &Value::Null));
    }

    #[test]
    fn what_is_not_there_or_closed_is_a_refusal_and_the_helper_goes_on() {
        let mut h = Helper::default();
        assert_eq!(ask(&mut h, json!({ "n": 1, "do": "open", "path": "/no/such", "content": true }))["code"], 2);
        assert_eq!(h.answer("not json")["ok"], false);
        assert_eq!(ask(&mut h, json!({ "n": 2, "do": "read", "h": 7, "offset": 0, "len": 1 }))["ok"], false);
    }

    #[test]
    fn base64_is_the_standard_one() {
        for (raw, coded) in [("", ""), ("f", "Zg=="), ("fo", "Zm8="), ("foo", "Zm9v"), ("foob", "Zm9vYg==")] {
            assert_eq!(base64(raw.as_bytes()), coded);
            assert_eq!(unbase64(coded).as_deref(), Some(raw.as_bytes()));
        }
        assert_eq!([unbase64("Zg="), unbase64("Z=g="), unbase64("Zg*=")], [None, None, None]);
    }

    fn sha(text: &str) -> String {
        Sha256::digest(text).iter().map(|b| format!("{b:02x}")).collect()
    }

    /// Opens `old`, makes a file beside it and writes `new` in it; what `place` needs.
    fn made_beside(h: &mut Helper, old: &str, new: &str) -> (Value, Value) {
        let o = ask(h, json!({ "n": 1, "do": "open", "path": old, "content": true }));
        let t = ask(h, json!({ "n": 2, "do": "make", "h": o["h"], "name": "~save-1.tmp" }));
        assert_eq!(ask(h, json!({ "n": 3, "do": "write", "h": t["h"], "offset": 0, "data": base64(new.as_bytes()) }))["ok"], true);
        (o["h"].clone(), t["h"].clone())
    }

    fn names(made: &Made) -> Vec<String> {
        let mut all: Vec<_> = fs::read_dir(&made.0).unwrap().map(|e| e.unwrap().file_name().into_string().unwrap()).collect();
        all.sort();
        all
    }

    #[test]
    fn a_save_puts_the_whole_new_content_in_the_old_ones_place() {
        let made = Made::new("save");
        fs::write(made.path("a.txt"), "old").unwrap();
        let mut h = Helper::default();
        let (over, new) = made_beside(&mut h, &made.path("a.txt"), "new content");
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "old");
        let p = ask(&mut h, json!({ "n": 4, "do": "place", "h": new, "name": "a.txt", "content": sha("new content"), "over": { "h": over, "was": sha("old") } }));
        assert_eq!((&p["placed"], &p["finalPath"]), (&json!(true), &json!(made.path("a.txt"))));
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "new content");
        assert_eq!(names(&made), ["a.txt"]);
    }

    #[test]
    fn what_the_person_changed_meanwhile_stands() {
        let made = Made::new("meanwhile");
        fs::write(made.path("a.txt"), "old").unwrap();
        let mut h = Helper::default();
        let (over, new) = made_beside(&mut h, &made.path("a.txt"), "new");
        fs::write(made.path("a.txt"), "typed by the person").unwrap();
        let p = ask(&mut h, json!({ "n": 4, "do": "place", "h": new, "name": "a.txt", "content": sha("new"), "over": { "h": over, "was": sha("old") } }));
        assert_eq!((&p["ok"], &p["placed"], &p["why"]), (&json!(true), &json!(false), &json!("changed")));
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "typed by the person");
        assert_eq!(names(&made), ["a.txt"]);
    }

    #[test]
    fn a_file_saved_anew_by_its_program_under_the_same_name_stands_too() {
        let made = Made::new("anew");
        fs::write(made.path("a.txt"), "old").unwrap();
        let mut h = Helper::default();
        let (over, new) = made_beside(&mut h, &made.path("a.txt"), "new");
        fs::write(made.path("b.txt"), "typed").unwrap();
        fs::rename(made.path("b.txt"), made.path("a.txt")).unwrap();
        let p = ask(&mut h, json!({ "n": 4, "do": "place", "h": new, "name": "a.txt", "content": sha("new"), "over": { "h": over, "was": sha("old") } }));
        assert_ne!(p["placed"], json!(true));
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "typed");
    }

    #[test]
    fn a_save_that_breaks_off_leaves_the_old_file_and_nothing_else() {
        let made = Made::new("broken");
        fs::write(made.path("a.txt"), "old").unwrap();
        let mut h = Helper::default();
        let (over, new) = made_beside(&mut h, &made.path("a.txt"), "half of");
        let p = ask(&mut h, json!({ "n": 4, "do": "place", "h": new, "name": "a.txt", "content": sha("half of it"), "over": { "h": over, "was": sha("old") } }));
        assert_eq!(p["ok"], false);
        drop(h);
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "old");
        assert_eq!(names(&made), ["a.txt"]);
    }

    #[test]
    fn a_move_is_the_opened_file_and_never_onto_another() {
        let made = Made::new("move");
        fs::create_dir(made.path("to")).unwrap();
        let mut h = Helper::default();
        let mut moved = |from: &str, name: &str, meanwhile: &dyn Fn()| {
            let f = ask(&mut h, json!({ "n": 1, "do": "open", "path": made.path(from), "content": false }));
            let to = ask(&mut h, json!({ "n": 2, "do": "open", "path": made.path("to"), "content": false }));
            meanwhile();
            ask(&mut h, json!({ "n": 3, "do": "move", "h": f["h"], "into": to["h"], "name": name }))
        };
        fs::write(made.path("a.txt"), "a").unwrap();
        fs::write(made.path("b.txt"), "b").unwrap();
        let m = moved("a.txt", "c.txt", &|| ());
        assert_eq!((&m["moved"], &m["finalPath"]), (&json!(true), &json!(made.path("to/c.txt"))));
        assert_eq!(moved("b.txt", "c.txt", &|| ())["ok"], false);
        assert_eq!(moved("b.txt", "../c.txt", &|| ())["ok"], false);
        let exchanged = moved("b.txt", "d.txt", &|| {
            fs::rename(made.path("b.txt"), made.path("mine.txt")).unwrap();
            fs::write(made.path("b.txt"), "typed").unwrap();
        });
        assert_eq!((&exchanged["moved"], &exchanged["why"]), (&json!(false), &json!("changed")));
        assert_eq!(names(&made), ["b.txt", "mine.txt", "to"]);
        assert_eq!(fs::read_to_string(made.path("to/c.txt")).unwrap(), "a");
        assert_eq!(fs::read_dir(made.path("to")).unwrap().count(), 1);
        let elsewhere = moved("b.txt", "d.txt", &|| fs::rename(made.path("to"), made.path("away")).unwrap());
        assert_eq!((&elsewhere["moved"], &elsewhere["why"]), (&json!(false), &json!("changed")));
        assert_eq!(names(&made), ["away", "b.txt", "mine.txt"]);
        assert_eq!(fs::read_dir(made.path("away")).unwrap().count(), 1);
    }

    #[test]
    fn a_new_file_takes_the_place_of_none() {
        let made = Made::new("create");
        fs::write(made.path("a.txt"), "old").unwrap();
        let mut h = Helper::default();
        let mut create = |name: &str| {
            let f = ask(&mut h, json!({ "n": 1, "do": "open", "path": made.0.to_string_lossy(), "content": false }));
            let t = ask(&mut h, json!({ "n": 2, "do": "make", "h": f["h"], "name": "~save-2.tmp" }));
            ask(&mut h, json!({ "n": 3, "do": "place", "h": t["h"], "name": name, "content": sha(""), "over": null }))
        };
        assert_eq!(create("new.txt")["placed"], true);
        assert_eq!(create("a.txt")["ok"], false);
        assert_eq!(create("../out.txt")["ok"], false);
        assert_eq!(fs::read_to_string(made.path("a.txt")).unwrap(), "old");
        drop(h);
        assert_eq!(names(&made), ["a.txt", "new.txt"]);
    }
}
