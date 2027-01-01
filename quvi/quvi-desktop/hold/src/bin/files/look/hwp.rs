//! Containers of the old kind (compound files): Hangul's .hwp (version 5) is read; Office's of before 2007 are not; an Office
//! file with a password is one of these with the encrypted file in it.
use super::{No, Read, Words};
use std::io::{Cursor, Read as _};

const PARA_HEADER: u32 = 66;
const PARA_TEXT: u32 = 67;
const LIST_HEADER: u32 = 72;
const TABLE: u32 = 77;

pub fn read(bytes: &[u8], words: &mut Words) -> Read<()> {
    let mut file = cfb::CompoundFile::open(Cursor::new(bytes)).map_err(|_| No::Unreadable)?;
    if file.is_stream("/EncryptedPackage") {
        return Err(No::Locked);
    }
    let mut head = Vec::new();
    file.open_stream("/FileHeader").and_then(|s| s.take(256).read_to_end(&mut head)).map_err(|_| No::Unreadable)?;
    if !head.starts_with(b"HWP Document File") || head.len() < 40 {
        return Err(No::Unreadable);
    }
    let flags = u32::from_le_bytes(head[36..40].try_into().unwrap());
    let is = |bit: u32| flags & 1 << bit != 0;
    // A password; its own protection; a certificate's encryption and protection.
    if is(1) || is(4) || is(8) || is(10) {
        return Err(No::Locked);
    }
    // Made for distribution: its words are elsewhere and scrambled.
    if is(2) {
        return Err(No::Unreadable);
    }
    let packed = is(0);
    let before = words.text.len();
    let mut sections = 0;
    while file.is_stream(format!("/BodyText/Section{sections}")) {
        let stream = file.open_stream(format!("/BodyText/Section{sections}")).map_err(|_| No::Unreadable)?;
        let mut body = Vec::new();
        // One past the limit is enough to know that it is broken.
        let most = super::MAX_UNPACKED + 1;
        let read = if packed { flate2::read::DeflateDecoder::new(stream).take(most).read_to_end(&mut body) } else { stream.take(most).read_to_end(&mut body) };
        read.map_err(|_| No::Unreadable)?;
        words.unpack(body.len())?;
        section(&body, words)?;
        sections += 1;
    }
    if sections == 0 {
        return Err(No::Unreadable);
    }
    if let Ok(put_in) = file.read_storage("/BinData") {
        for name in put_in.map(|e| e.name().to_ascii_lowercase()) {
            // Beside pictures there are objects: a sheet, a chart, a paper of another program.
            let picture = super::picture(name.rsplit('.').next().unwrap_or(""));
            words.partial |= !picture || words.letters_from(before) < super::FEW_LETTERS;
        }
    }
    Ok(())
}

fn section(body: &[u8], words: &mut Words) -> Read<()> {
    let u16_at = |at: usize| body.get(at..at + 2).map(|b| u16::from_le_bytes([b[0], b[1]]));
    let u32_at = |at: usize| body.get(at..at + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]));
    // The tables around, each by its level and the row last seen.
    let mut tables: Vec<(u32, Option<u16>)> = Vec::new();
    let mut at = 0;
    while at < body.len() {
        let head = u32_at(at).ok_or(No::Unreadable)?;
        let (tag, level) = (head & 0x3ff, head >> 10 & 0x3ff);
        let mut size = (head >> 20) as usize;
        at += 4;
        if size == 0xfff {
            size = u32_at(at).ok_or(No::Unreadable)? as usize;
            at += 4;
        }
        let end = at.checked_add(size).filter(|e| *e <= body.len()).ok_or(No::Unreadable)?;
        match tag {
            TABLE => tables.push((level, None)),
            LIST_HEADER => {
                if let Some(table) = tables.last_mut().filter(|t| t.0 == level && size >= 12) {
                    let row = u16_at(at + 10);
                    let by = if table.1 == row { '\t' } else { '\n' };
                    table.1 = row;
                    while words.text.ends_with(' ') {
                        words.text.pop();
                    }
                    words.say(by.encode_utf8(&mut [0; 4]))?;
                } else {
                    words.part('\n')?;
                }
            }
            PARA_HEADER => {
                let around = tables.len();
                tables.retain(|t| level >= t.0);
                words.part(if tables.is_empty() || around != tables.len() { '\n' } else { ' ' })?;
            }
            PARA_TEXT => paragraph(&body[at..end], words)?,
            _ => {}
        }
        words.unpack(0)?;
        at = end;
    }
    words.part('\n')
}

fn paragraph(bytes: &[u8], words: &mut Words) -> Read<()> {
    let units: Vec<u16> = bytes.chunks_exact(2).map(|b| u16::from_le_bytes([b[0], b[1]])).collect();
    let mut from = 0;
    let mut at = 0;
    while at < units.len() {
        if units[at] >= 32 {
            at += 1;
            continue;
        }
        words.say(&String::from_utf16_lossy(&units[from..at]))?;
        // A control letter stands alone or takes eight places, its own word in them.
        let alone = matches!(units[at], 0 | 10 | 13 | 24..=31);
        if matches!(units[at], 9 | 10 | 13 | 30 | 31) {
            words.part(' ')?;
        }
        if units[at] == 24 {
            words.say("-")?;
        }
        at += if alone { 1 } else { 8 };
        from = at.min(units.len());
    }
    words.say(&String::from_utf16_lossy(&units[from..]))
}
