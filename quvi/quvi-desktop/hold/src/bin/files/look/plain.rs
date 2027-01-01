//! Plain text in UTF-8, UTF-16 or CP949. Told by what is in the file, not by its name.
use super::{No, Read, Words};
use encoding_rs::{Encoding, EUC_KR, UTF_16BE, UTF_16LE, UTF_8};

fn decoded(bytes: &[u8], by: &'static Encoding) -> Read<String> {
    by.decode_without_bom_handling_and_without_replacement(bytes).map(|s| s.into_owned()).ok_or(No::Unreadable)
}

/// UTF-16 with no mark at its head: one byte of nearly every pair of a paper with spaces and digits is zero.
fn unmarked_wide(bytes: &[u8]) -> Option<&'static Encoding> {
    let head = &bytes[..bytes.len().min(4096) & !1];
    let zeros = |odd: usize| head.iter().skip(odd).step_by(2).filter(|b| **b == 0).count();
    let (even, odd) = (zeros(0), zeros(1));
    if bytes.len() % 2 != 0 || even.max(odd) * 20 < head.len() {
        return None;
    }
    Some(if odd > even { UTF_16LE } else { UTF_16BE })
}

pub fn read(bytes: &[u8], words: &mut Words) -> Read<()> {
    let text = match Encoding::for_bom(bytes) {
        Some((by, mark)) => decoded(&bytes[mark..], by)?,
        None => match unmarked_wide(bytes) {
            Some(by) => decoded(bytes, by)?,
            // WHATWG's EUC-KR is CP949, with all of its Hangul.
            None => decoded(bytes, UTF_8).or_else(|_| decoded(bytes, EUC_KR))?,
        },
    };
    let odd = text.chars().filter(|c| c.is_control() && !matches!(c, '\t' | '\n' | '\r' | '\x0c' | '\x1b')).count();
    // Both are text whose words are coded once more.
    let coded = text.starts_with("{\\rtf") || text.to_ascii_lowercase().contains("content-transfer-encoding: base64");
    if odd * 1000 > text.len() || text.contains('\0') || coded {
        return Err(No::Unreadable);
    }
    words.say(&text)
}
