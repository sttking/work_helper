//! The words of a file (docs/spec/pc_files.md PCF-I6), for the app to look through. It judges nothing: it tells the words, the
//! sensitivity labels written in the file, and whether there was something in it that it could not read. What breaks a limit
//! here is `unreadable`: a file is never told as read when it was read in part.
//!
//! Cells of a table are parted by a tab and rows by a line end, so that a number can be told by the word above it.
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::io;
use std::time::{Duration, Instant};

#[path = "look/hwp.rs"]
mod hwp;
#[path = "look/pdf.rs"]
mod pdf;
#[path = "look/plain.rs"]
mod plain;
#[path = "look/zipped.rs"]
mod zipped;

const MAX_FILE: usize = 256 * 1024 * 1024;
/// What all parts of a file may unpack to.
const MAX_UNPACKED: u64 = if cfg!(test) { 8 } else { 256 } * 1024 * 1024;
/// The app judges the words where its windows run, some 0.3 seconds a megabyte at worst.
const MAX_TEXT: usize = if cfg!(test) { 1 } else { 8 } * 1024 * 1024;
/// The app ends the helper a little later (src/main/pcFiles/lookText.ts), for a reader that does not come back to ask.
const MAX_TIME: Duration = Duration::from_secs(20);
/// A picture with fewer letters than this around it is taken for a scan with a page number or a title.
const FEW_LETTERS: usize = 100;

/// Whether a part with this ending, in small letters, is a picture.
fn picture(end: &str) -> bool {
    matches!(end, "png" | "jpg" | "jpeg" | "jfif" | "bmp" | "dib" | "tif" | "tiff" | "gif" | "emf" | "wmf" | "heic" | "webp" | "wdp" | "svg" | "pcx")
}

/// Why a file's words are not told.
#[derive(Debug, PartialEq)]
pub enum No {
    /// Behind a password, or encrypted by a document-protection program.
    Locked,
    Unreadable,
}

type Read<T> = Result<T, No>;

#[derive(Serialize, Default, Debug, PartialEq)]
pub struct Label {
    id: String,
    /// The name the file gives it; many programs write none.
    name: Option<String>,
}

#[derive(Serialize)]
pub struct Look {
    /// `text`, `locked` or `unreadable`.
    state: &'static str,
    text: String,
    labels: Vec<Label>,
    /// Something in it was not read: a scanned page, a file inside it of a form not known.
    partial: bool,
    /// Of the whole file as it was read here.
    sha256: String,
}

/// What is gathered from one file, within the limits.
pub struct Words {
    text: String,
    labels: Vec<Label>,
    partial: bool,
    unpacked: u64,
    until: Instant,
}

impl Words {
    fn new() -> Self {
        Words { text: String::new(), labels: Vec::new(), partial: false, unpacked: 0, until: Instant::now() + MAX_TIME }
    }

    fn say(&mut self, s: &str) -> Read<()> {
        if self.text.len() + s.len() > MAX_TEXT {
            return Err(No::Unreadable);
        }
        self.text.push_str(s);
        Ok(())
    }

    /// Ends the word (`' '`) or the line, unless one was just ended.
    fn part(&mut self, by: char) -> Read<()> {
        if self.text.is_empty() || self.text.ends_with(['\n', by]) || (by == ' ' && self.text.ends_with('\t')) {
            return Ok(());
        }
        self.say(by.encode_utf8(&mut [0; 4]))
    }

    fn unpack(&mut self, bytes: usize) -> Read<()> {
        self.unpacked += bytes as u64;
        if self.unpacked > MAX_UNPACKED || Instant::now() > self.until {
            return Err(No::Unreadable);
        }
        Ok(())
    }

    fn letters_from(&self, at: usize) -> usize {
        self.text[at..].chars().filter(|c| c.is_alphanumeric()).take(FEW_LETTERS).count()
    }
}

/// Heads of the files that document-protection programs write.
const PROTECTED: [&[u8]; 3] = [b"\x9b\x20DRMONE", b"SCDSA00", b"<## NASCA DRM FILE"];

fn words_of(bytes: &[u8], words: &mut Words, depth: u32) -> Read<()> {
    if PROTECTED.iter().any(|h| bytes.starts_with(h)) {
        return Err(No::Locked);
    }
    if bytes.starts_with(b"PK\x03\x04") {
        zipped::read(bytes, words, depth)
    } else if bytes.starts_with(b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1") {
        hwp::read(bytes, words)
    } else if bytes[..bytes.len().min(1024)].windows(5).any(|w| w == b"%PDF-") {
        pdf::read(bytes, words)
    } else {
        plain::read(bytes, words)
    }
}

pub fn look(read: impl Fn(u64, usize) -> io::Result<Vec<u8>>) -> io::Result<Look> {
    const PART: usize = 1024 * 1024;
    let mut hash = Sha256::new();
    let mut bytes = Vec::new();
    let mut offset = 0;
    loop {
        let part = read(offset, PART)?;
        if part.is_empty() {
            break;
        }
        hash.update(&part);
        offset += part.len() as u64;
        if offset <= MAX_FILE as u64 {
            bytes.extend_from_slice(&part);
        }
    }
    let mut words = Words::new();
    let read = if offset > MAX_FILE as u64 { Err(No::Unreadable) } else { words_of(&bytes, &mut words, 0) };
    let sha256 = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
    Ok(match read {
        Ok(()) => Look { state: "text", text: words.text, labels: words.labels, partial: words.partial, sha256 },
        // A label is told even so; the words read up to there are not, for they could be taken for all of them.
        Err(no) => {
            let state = if no == No::Locked { "locked" } else { "unreadable" };
            Look { state, text: String::new(), labels: words.labels, partial: true, sha256 }
        }
    })
}

#[cfg(all(test, unix))]
#[path = "look/tests.rs"]
mod tests;
