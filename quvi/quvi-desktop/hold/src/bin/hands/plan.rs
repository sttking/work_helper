//! What a request says and what follows from it without a PC: which windows are open to the agent, where a point of a picture is
//! on the screen, which keys a name means, and the picture's file.
#![cfg_attr(not(windows), allow(dead_code))]

use serde::{Deserialize, Serialize};
use std::{
    sync::mpsc::Receiver,
    time::{Duration, Instant},
};

/// x, y, width, height in pixels of the screen.
pub type Rect = [i32; 4];

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
pub struct Request {
    /// The process of the app that asks: its own windows are never pressed or typed into.
    pub app: u32,
    pub look: Option<Look>,
    pub steps: Vec<Step>,
    /// The picture the steps' points are in.
    pub area: Option<Area>,
    /// The window the steps are for: brought to the front first.
    pub window: Option<String>,
    pub policy: Policy,
    /// The longest side of a picture.
    pub most: u32,
    /// `GetTickCount` of the last input an earlier run made: that one was not the person's.
    pub mine: u32,
    /// Windows that show a closed place are neither used nor in a picture: the app judges each path it is asked about.
    pub places: bool,
}

/// The app's answer: for each path that was asked about, whether it is in a closed place.
#[derive(Debug, Deserialize)]
pub struct Judged {
    /// Of the question it answers.
    pub no: u32,
    pub closed: Vec<bool>,
}

/// The answer to the question `no`. What comes in for an earlier one, which was no longer waited for, is passed over.
pub fn answer_to(no: u32, answers: &Receiver<Judged>, within: Duration) -> Option<Vec<bool>> {
    let until = Instant::now() + within;
    loop {
        let judged = answers.recv_timeout(until.saturating_duration_since(Instant::now())).ok()?;
        if judged.no == no {
            return Some(judged.closed);
        }
    }
}

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
pub struct Look {
    pub window: Option<String>,
    /// From 1; none is the one the window in front stands on.
    pub screen: Option<usize>,
    /// A part of an earlier picture, larger: x, y, width, height in that picture.
    pub part: Option<Part>,
}

#[derive(Debug, Deserialize)]
pub struct Part {
    pub of: Area,
    pub at: [f64; 4],
}

/// Where a picture was taken: enough to find a point of it on the screen again.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Area {
    pub window: Option<String>,
    /// The window or the screen it was taken of, as it stood then.
    pub frame: Rect,
    /// What the picture shows.
    pub rect: Rect,
    /// The picture's own size.
    pub size: [u32; 2],
}

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
pub struct Policy {
    /// None listed: every window is open.
    pub allow: Vec<String>,
    pub block: Vec<String>,
    pub hide_app: bool,
}

#[derive(Debug, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case")]
pub enum Step {
    Move { x: f64, y: f64 },
    Click { x: f64, y: f64 },
    DoubleClick { x: f64, y: f64 },
    RightClick { x: f64, y: f64 },
    Drag { x: f64, y: f64, to_x: f64, to_y: f64 },
    /// In notches of the wheel; down and right are positive.
    Scroll { x: f64, y: f64, #[serde(default)] down: i32, #[serde(default)] right: i32 },
    Type { text: String },
    Key { keys: String },
    Wait { ms: u64 },
}

impl Policy {
    /// `titles`: the window's own and that of the window it belongs to.
    pub fn open(&self, program: &str, titles: &[&str]) -> bool {
        let named = |entry: &String| {
            let entry = entry.trim().to_lowercase();
            if entry.is_empty() {
                false
            } else if entry.ends_with(".exe") {
                program.to_lowercase() == entry
            } else {
                titles.iter().any(|t| t.to_lowercase().contains(&entry))
            }
        };
        !self.block.iter().any(named) && (self.allow.is_empty() || self.allow.iter().any(named))
    }
}

impl Area {
    /// None: the point is not in the picture, or the window is another size than it was, so that what the picture showed is elsewhere.
    pub fn on_screen(&self, x: f64, y: f64, now: Rect) -> Option<(i32, i32)> {
        let [w, h] = self.size.map(f64::from);
        if now[2..] != self.frame[2..] || !(0.0..w).contains(&x) || !(0.0..h).contains(&y) {
            return None;
        }
        // The middle of what the picture's pixel shows.
        let at = |p: f64, of: f64, from: i32, long: i32, was: i32, is: i32| {
            let inside = ((p.floor() + 0.5) * f64::from(long) / of).floor() as i32;
            from - was + is + inside.clamp(0, long - 1)
        };
        Some((at(x, w, self.rect[0], self.rect[2], self.frame[0], now[0]), at(y, h, self.rect[1], self.rect[3], self.frame[1], now[1])))
    }

    /// The part `at` of the picture as the rectangle of the screen to show; none where there is nothing of it.
    pub fn part(&self, at: [f64; 4], now: Rect) -> Option<Rect> {
        let [w, h] = self.size.map(f64::from);
        let (left, top) = (at[0].max(0.0), at[1].max(0.0));
        let (right, bottom) = ((at[0] + at[2]).min(w) - 1.0, (at[1] + at[3]).min(h) - 1.0);
        let (from, to) = (self.on_screen(left, top, now)?, self.on_screen(right, bottom, now)?);
        (to.0 - from.0 >= 8 && to.1 - from.1 >= 8).then(|| [from.0, from.1, to.0 - from.0 + 1, to.1 - from.1 + 1])
    }
}

/// What a name of keys means: those held, then the one pressed. A letter or a sign is left for the PC's keyboard to find.
#[derive(Debug, PartialEq)]
pub enum Key {
    Code(u16),
    Sign(char),
}

pub const WIN: u16 = 0x5B;

pub fn keys(name: &str) -> Option<Vec<Key>> {
    // "ctrl++" is Ctrl and the plus sign.
    let name = name.trim();
    let mut parts: Vec<&str> = match name.strip_suffix('+') {
        Some(rest) => rest.trim_end_matches('+').split('+').filter(|p| !p.is_empty()).chain(["plus"]).collect(),
        None => name.split('+').collect(),
    };
    let last = parts.pop()?;
    let mut out = Vec::new();
    for held in parts {
        out.push(Key::Code(match held.trim().to_lowercase().as_str() {
            "ctrl" | "control" => 0x11,
            "alt" | "option" => 0x12,
            "shift" => 0x10,
            "win" | "windows" | "super" | "meta" | "cmd" => WIN,
            _ => return None,
        }));
    }
    let last = last.trim();
    let mut signs = last.chars();
    if let (Some(sign), None) = (signs.next(), signs.next()) {
        out.push(Key::Sign(sign));
        return Some(out);
    }
    let lower = last.to_lowercase();
    if let Some(n) = lower.strip_prefix('f').and_then(|n| n.parse::<u16>().ok()) {
        return (1..=24).contains(&n).then(|| {
            out.push(Key::Code(0x6F + n));
            out
        });
    }
    out.push(match lower.as_str() {
        "plus" => Key::Sign('+'),
        "enter" | "return" => Key::Code(0x0D),
        "tab" => Key::Code(0x09),
        "esc" | "escape" => Key::Code(0x1B),
        "space" => Key::Code(0x20),
        "backspace" => Key::Code(0x08),
        "delete" | "del" => Key::Code(0x2E),
        "insert" | "ins" => Key::Code(0x2D),
        "home" => Key::Code(0x24),
        "end" => Key::Code(0x23),
        "pageup" | "page_up" | "pgup" => Key::Code(0x21),
        "pagedown" | "page_down" | "pgdn" => Key::Code(0x22),
        "left" | "arrowleft" => Key::Code(0x25),
        "up" | "arrowup" => Key::Code(0x26),
        "right" | "arrowright" => Key::Code(0x27),
        "down" | "arrowdown" => Key::Code(0x28),
        "printscreen" => Key::Code(0x2C),
        "capslock" => Key::Code(0x14),
        "menu" | "contextmenu" => Key::Code(0x5D),
        "hangul" => Key::Code(0x15),
        "hanja" => Key::Code(0x19),
        "ctrl" | "control" => Key::Code(0x11),
        "alt" => Key::Code(0x12),
        "shift" => Key::Code(0x10),
        "win" | "windows" | "super" | "meta" => Key::Code(WIN),
        _ => return None,
    });
    Some(out)
}

/// Keys Windows itself takes, whatever window is in front: they are how another window is reached from the app's own.
pub fn for_windows(keys: &[Key]) -> bool {
    let has = |code| keys.contains(&Key::Code(code));
    has(WIN) || has(0x12) && (has(0x09) || has(0x1B)) || has(0x11) && has(0x1B)
}

/// The full paths a text names. Where one ends cannot be told, so each of its possible ends is one: a title goes on after it
/// ("C:\\a - Notepad"), and in what is typed (`any_space`) a space may end it.
pub fn paths_in(text: &str, any_space: bool) -> Vec<String> {
    let all: Vec<char> = decoded(text).chars().map(|c| if c == '/' { '\\' } else { c }).collect();
    let at = |i: usize| all.get(i).copied().unwrap_or('\0');
    let mut out: Vec<String> = Vec::new();
    for i in 0..all.len() {
        let after = i > 0 && at(i - 1).is_alphanumeric();
        let drive = !after && at(i).is_ascii_alphabetic() && at(i + 1) == ':' && at(i + 2) == '\\';
        let share = (i == 0 || at(i - 1) != '\\' && at(i - 1) != ':') && at(i) == '\\' && at(i + 1) == '\\' && (at(i + 2).is_alphanumeric() || at(i + 2) == '?');
        if !drive && !share {
            continue;
        }
        let from = if share { i + 4 } else { i + 3 };
        let end = (from..all.len()).find(|n| all[*n].is_control() || "\"<>|*".contains(all[*n]) || all[*n] == '?').unwrap_or(all.len());
        let mut add = |to: usize| {
            let path = all[i..to.max(from).min(all.len())].iter().collect::<String>().trim_end().to_owned();
            if !out.contains(&path) {
                out.push(path);
            }
        };
        add(end);
        for n in from..end {
            let c = all[n];
            let gap = c == ' ' && (any_space || "-\u{2013}\u{2014}[(\u{b7}\u{2022}:".contains(at(n + 1)));
            if gap || ")],;'".contains(c) {
                add(n);
            }
        }
    }
    out
}

/// `%20` as in an address of a browser.
fn decoded(text: &str) -> String {
    if !text.to_lowercase().contains("file:") {
        return text.to_owned();
    }
    let b = text.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        let hex = (b[i] == b'%').then(|| text.get(i + 1..i + 3).and_then(|h| u8::from_str_radix(h, 16).ok())).flatten();
        out.push(hex.unwrap_or(b[i]));
        i += if hex.is_some() { 3 } else { 1 };
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// The full paths a program was started with, less the program itself.
pub fn paths_of(command: &str) -> Vec<String> {
    let (mut words, mut word, mut quoted) = (Vec::new(), String::new(), false);
    for c in command.chars() {
        match c {
            '"' => quoted = !quoted,
            c if c.is_whitespace() && !quoted => words.push(std::mem::take(&mut word)),
            c => word.push(c),
        }
    }
    words.push(word);
    let mut out: Vec<String> = words.iter().skip(1).flat_map(|w| paths_in(w, false)).collect();
    // Notepad is given a name with spaces without quotes.
    out.extend(paths_in(words.iter().skip(1).filter(|w| !w.is_empty()).cloned().collect::<Vec<_>>().join(" ").as_str(), false));
    out.dedup();
    out
}

/// Whether anything of a window is to be seen beside those before it.
pub fn seen(of: Rect, before: &[Rect]) -> bool {
    let mut left = vec![of];
    for b in before {
        left = left.into_iter().flat_map(|r| less(r, *b)).collect();
    }
    !left.is_empty()
}

fn less(r: Rect, b: Rect) -> Vec<Rect> {
    let ([x, y, w, h], [bx, by, bw, bh]) = (r, b);
    let (right, bottom) = (x + w, y + h);
    let (l, t, rr, bb) = (bx.max(x), by.max(y), (bx + bw).min(right), (by + bh).min(bottom));
    if l >= rr || t >= bb {
        return vec![r];
    }
    [[x, y, w, t - y], [x, bb, w, bottom - bb], [x, t, l - x, bb - t], [rr, t, right - rr, bb - t]].into_iter().filter(|p| p[2] > 0 && p[3] > 0).collect()
}

/// Pixels of the screen, blue first and four bytes each, as Windows gives them.
pub struct Pixels {
    pub wide: usize,
    pub high: usize,
    pub bytes: Vec<u8>,
}

impl Pixels {
    pub fn cover(&mut self, x: i32, y: i32, wide: i32, high: i32, from: Option<&Pixels>) {
        let across = x.clamp(0, self.wide as i32) as usize..(x.saturating_add(wide)).clamp(0, self.wide as i32) as usize;
        for row in y.clamp(0, self.high as i32) as usize..(y.saturating_add(high)).clamp(0, self.high as i32) as usize {
            let at = (row * self.wide + across.start) * 4..(row * self.wide + across.end.max(across.start)) * 4;
            match from {
                Some(p) => self.bytes[at.clone()].copy_from_slice(&p.bytes[at]),
                None => self.bytes[at].fill(0x80),
            }
        }
    }

    pub fn blank(&self) -> bool {
        self.bytes.chunks_exact(4).all(|p| p[..3] == [0, 0, 0])
    }

    /// The picture at most `most` long, each of its pixels the mean of those it stands for, and its size.
    pub fn png(&self, most: u32) -> (Vec<u8>, [u32; 2]) {
        let long = self.wide.max(self.high).max(1);
        let most = if most == 0 { long } else { (most as usize).min(long) };
        let (w, h) = ((self.wide * most / long).max(1), (self.high * most / long).max(1));
        let mut rows = Vec::with_capacity((w * 3 + 1) * h);
        for y in 0..h {
            let (top, bottom) = (y * self.high / h, ((y + 1) * self.high / h).max(y * self.high / h + 1));
            // Each byte as its difference from the pixel to the left: smaller, and quick.
            rows.push(1);
            let mut before = [0u8; 3];
            for x in 0..w {
                let (left, right) = (x * self.wide / w, ((x + 1) * self.wide / w).max(x * self.wide / w + 1));
                let mut sum = [0usize; 3];
                for row in top..bottom {
                    for p in self.bytes[(row * self.wide + left) * 4..(row * self.wide + right) * 4].chunks_exact(4) {
                        for (s, b) in sum.iter_mut().zip([p[2], p[1], p[0]]) {
                            *s += usize::from(b);
                        }
                    }
                }
                let of = (bottom - top) * (right - left);
                let now = sum.map(|s| ((s + of / 2) / of) as u8);
                rows.extend(now.iter().zip(before).map(|(n, b)| n.wrapping_sub(b)));
                before = now;
            }
        }
        let mut out = b"\x89PNG\r\n\x1a\n".to_vec();
        let mut head = [w as u32, h as u32].iter().flat_map(|n| n.to_be_bytes()).collect::<Vec<_>>();
        head.extend([8, 2, 0, 0, 0]);
        chunk(&mut out, b"IHDR", &head);
        chunk(&mut out, b"IDAT", &packed(&rows));
        chunk(&mut out, b"IEND", &[]);
        (out, [w as u32, h as u32])
    }
}

fn packed(rows: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let mut z = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::new(4));
    z.write_all(rows).and_then(|()| z.finish()).unwrap_or_default()
}

fn chunk(out: &mut Vec<u8>, kind: &[u8; 4], data: &[u8]) {
    out.extend((data.len() as u32).to_be_bytes());
    let mut sum = flate2::Crc::new();
    sum.update(kind);
    sum.update(data);
    out.extend(kind);
    out.extend(data);
    out.extend(sum.sum().to_be_bytes());
}

#[cfg(test)]
mod tests {
    use super::*;

    // Rule: PCU-C6
    #[test]
    fn a_window_is_open_unless_a_list_says_otherwise() {
        let p = |allow: &[&str], block: &[&str]| Policy { allow: allow.iter().map(|s| s.to_string()).collect(), block: block.iter().map(|s| s.to_string()).collect(), hide_app: false };
        assert!(p(&[], &[]).open("a.exe", &["anything"]));
        assert!(!p(&[], &["KakaoTalk.exe"]).open("kakaotalk.EXE", &["chat"]));
        assert!(!p(&[], &["인터넷뱅킹"]).open("chrome.exe", &["우리 인터넷뱅킹 - Chrome"]));
        assert!(p(&["excel.exe"], &[]).open("EXCEL.EXE", &["book"]) && !p(&["excel.exe"], &[]).open("chrome.exe", &["excel.exe"]));
        assert!(!p(&["chrome.exe"], &["bank"]).open("chrome.exe", &["menu", "My Bank"]), "what is blocked stays so inside what is allowed");
    }

    // Rule: PCU-I10
    #[test]
    fn a_point_of_the_picture_is_where_it_was_seen() {
        let a = Area { window: Some("1".into()), frame: [100, 50, 2000, 1000], rect: [100, 50, 2000, 1000], size: [1000, 500] };
        assert_eq!(a.on_screen(0.0, 0.0, a.frame), Some((101, 51)));
        assert_eq!(a.on_screen(999.0, 499.0, a.frame), Some((2099, 1049)));
        assert_eq!(a.on_screen(10.0, 10.0, [400, 0, 2000, 1000]), Some((421, 21)), "the window was moved");
        assert_eq!(a.on_screen(10.0, 10.0, [100, 50, 1900, 1000]), None, "it has another size, so the picture is old");
        for (x, y) in [(-1.0, 0.0), (1000.0, 0.0), (0.0, 500.0), (f64::NAN, 0.0)] {
            assert_eq!(a.on_screen(x, y, a.frame), None);
        }
        let part = Area { rect: a.part([500.0, 250.0, 100.0, 50.0], a.frame).unwrap(), size: [200, 100], ..a.clone() };
        assert_eq!(part.rect, [1101, 551, 199, 99]);
        assert_eq!(part.on_screen(0.0, 0.0, [0, 0, 2000, 1000]), Some((1001, 501)), "a point of a part follows the window too");
        assert_eq!(a.part([10.0, 10.0, 2.0, 2.0], a.frame), None);
    }

    #[test]
    fn keys_are_read_by_their_names() {
        use Key::*;
        assert_eq!(keys("Ctrl+Shift+s"), Some(vec![Code(0x11), Code(0x10), Sign('s')]));
        assert_eq!(keys("ctrl++"), Some(vec![Code(0x11), Sign('+')]));
        assert_eq!(keys("+"), Some(vec![Sign('+')]));
        assert_eq!(keys("alt+F4"), Some(vec![Code(0x12), Code(0x73)]));
        assert_eq!(keys("f"), Some(vec![Sign('f')]));
        for bad in ["", "ctrl+", "s+ctrl", "f25", "ctrl+nothing"] {
            assert!(keys(bad).is_none_or(|k| bad == "ctrl+" && k == [Code(0x11), Sign('+')]), "{bad}");
        }
        let own = |name| for_windows(&keys(name).unwrap());
        assert!(own("win") && own("win+r") && own("alt+tab") && own("ctrl+esc"));
        assert!(!own("ctrl+s") && !own("enter") && !own("alt+f4") && !own("esc"));
    }

    #[test]
    fn a_picture_is_made_smaller_and_what_is_covered_is_not_in_it() {
        use std::io::Read;
        let mut p = Pixels { wide: 4, high: 2, bytes: [10u8, 20, 30, 0].repeat(8) };
        let whole = Pixels { wide: 4, high: 2, bytes: p.bytes.clone() };
        p.cover(2, -5, 50, 50, None);
        p.cover(3, 0, 1, 2, Some(&whole));
        let (png, size) = p.png(2);
        assert_eq!(size, [2, 1]);
        let from = png.windows(4).position(|w| w == b"IDAT").unwrap() + 4;
        let mut rows = Vec::new();
        flate2::read::ZlibDecoder::new(&png[from..]).read_to_end(&mut rows).unwrap();
        assert_eq!(rows, [1, 30, 20, 10, 79 - 30, 74 - 20, 69 - 10]);
    }

    // Rule: PCU-I13
    #[test]
    fn the_paths_a_text_names_are_found() {
        let has = |text: &str, any, path: &str| assert!(paths_in(text, any).iter().any(|p| p == path), "{path} in {text}: {:?}", paths_in(text, any));
        has(r"C:\made up\closed", false, r"C:\made up\closed");
        has(r"주소: C:\made up\closed", false, r"C:\made up\closed");
        has(r"C:\made up\closed - Notepad++ [Administrator]", false, r"C:\made up\closed");
        has(r"*D:\a\b.txt (read only) - Editor", false, r"D:\a\b.txt");
        has(r"cd /d C:\made\closed && dir", true, r"C:\made\closed");
        has("file:///C:/made%20up/closed/a.txt", false, r"C:\made up\closed\a.txt");
        has(r"\\server\share\closed", false, r"\\server\share\closed");
        has(r"\\?\C:\made\closed", true, r"C:\made\closed");
        for none in ["a.txt - Notepad", "12:30", "https://example.com/a", "abc:\\x", ""] {
            assert!(paths_in(none, false).is_empty(), "{none}: {:?}", paths_in(none, false));
        }
        assert!(paths_of(r#""C:\Program Files\edit.exe" /p "D:\my docs\a.txt""#).contains(&r"D:\my docs\a.txt".to_owned()));
        assert!(paths_of(r"C:\Windows\notepad.exe D:\my docs\a.txt").contains(&r"D:\my docs\a.txt".to_owned()));
        assert!(paths_of(r"C:\made\closed\run.exe").is_empty());
    }

    // Rule: PCU-I13
    #[test]
    fn an_answer_that_came_too_late_is_not_taken_for_the_next_one() {
        let (tell, told) = std::sync::mpsc::channel();
        assert_eq!(answer_to(1, &told, Duration::from_millis(1)), None);
        tell.send(Judged { no: 1, closed: vec![false] }).unwrap();
        assert_eq!(answer_to(2, &told, Duration::from_millis(1)), None);
        tell.send(Judged { no: 1, closed: vec![false] }).unwrap();
        tell.send(Judged { no: 3, closed: vec![true] }).unwrap();
        assert_eq!(answer_to(3, &told, Duration::from_secs(5)), Some(vec![true]));
    }

    // Rule: PCU-I13
    #[test]
    fn a_window_is_seen_unless_others_stand_before_all_of_it() {
        let w = [0, 0, 100, 100];
        assert!(seen(w, &[]) && seen(w, &[[0, 0, 100, 99]]) && seen(w, &[[200, 0, 100, 100]]));
        assert!(!seen(w, &[[-5, -5, 60, 200], [55, 0, 50, 100]]));
        assert!(seen(w, &[[-5, -5, 60, 200], [56, 0, 50, 100]]));
    }

    #[test]
    fn a_request_the_app_writes_is_read() {
        let r: Request = serde_json::from_str(r#"{"app":7,"steps":[{"do":"double_click","x":1,"y":2},{"do":"drag","x":1,"y":2,"to_x":3,"to_y":4},{"do":"scroll","x":1,"y":2,"down":3},{"do":"key","keys":"enter"}],"policy":{"block":["a.exe"]},"most":1568}"#).unwrap();
        assert!(matches!(r.steps[..], [Step::DoubleClick { .. }, Step::Drag { .. }, Step::Scroll { down: 3, right: 0, .. }, Step::Key { .. }]));
        assert!(serde_json::from_str::<Request>(r#"{"steps":[{"do":"run","x":1}]}"#).is_err());
    }
}
