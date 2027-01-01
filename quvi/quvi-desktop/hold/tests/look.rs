//! system — a file made to break a reader ends the helper that looks at it, and only that one: no answer is given for it, so the
//! app takes it as not read (PCF-I6), and the next helper starts as ever.
//!
//! Rule: PCF-I6
#![cfg(unix)]
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Write};
use std::process::{Command, Stdio};

/// The answer to `look`, or null when the helper ended without one.
fn looked(path: &std::path::Path) -> Value {
    let mut child = Command::new(env!("CARGO_BIN_EXE_quring-files")).stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::null()).spawn().unwrap();
    let mut lines = BufReader::new(child.stdout.take().unwrap()).lines();
    let mut stdin = child.stdin.take().unwrap();
    lines.next().unwrap().unwrap();
    writeln!(stdin, "{}", json!({ "n": 1, "do": "open", "path": path, "content": true })).unwrap();
    assert_eq!(serde_json::from_str::<Value>(&lines.next().unwrap().unwrap()).unwrap()["ok"], true);
    writeln!(stdin, "{}", json!({ "n": 2, "do": "look", "h": 1 })).unwrap();
    let answer = lines.next().and_then(Result::ok).map_or(Value::Null, |l| serde_json::from_str(&l).unwrap());
    drop(stdin);
    let _ = child.wait();
    answer
}

#[test]
fn a_pdf_that_unpacks_past_the_memory_is_not_told_as_read() {
    // Whole blocks of deflate one after another: 1.5 GB of blanks in a file of some two megabytes.
    let mut one = flate2::Compress::new(flate2::Compression::best(), false);
    let mut block = Vec::with_capacity(1 << 20);
    one.compress_vec(&vec![b' '; 1 << 20], &mut block, flate2::FlushCompress::Full).unwrap();
    let packed = [vec![0x78, 0xda], block.repeat(1500)].concat();
    let dir = std::env::temp_dir().join(format!("quring-look-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let mut pdf = b"%PDF-1.7\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n\
        3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 9 9] /Contents 4 0 R >>\nendobj\n"
        .to_vec();
    pdf.extend(format!("4 0 obj\n<< /Length {} /Filter /FlateDecode >>\nstream\n", packed.len()).bytes());
    pdf.extend(packed);
    pdf.extend(b"\nendstream\nendobj\ntrailer << /Root 1 0 R >>\n%%EOF");
    std::fs::write(dir.join("bomb.pdf"), pdf).unwrap();
    std::fs::write(dir.join("a.txt"), "가나다").unwrap();
    let (bomb, plain) = (looked(&dir.join("bomb.pdf")), looked(&dir.join("a.txt")));
    std::fs::remove_dir_all(&dir).unwrap();
    assert!(bomb.is_null() || bomb["state"] == "unreadable", "{bomb}");
    assert_eq!((&plain["state"], &plain["text"]), (&json!("text"), &json!("가나다")));
}
