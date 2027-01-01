//! Office's and Hangul's files of today: XML parts in a zip. Word, PowerPoint and Hangul name the parts of a text alike (`t`, `p`,
//! `tc`, `tr`), so one reader does for them; a worksheet has its own.
use super::{Label, No, Read, Words};
use quick_xml::events::{BytesStart, Event};
use std::io::{BufReader, Cursor, Read as _};

type Zip<'b> = zip::ZipArchive<Cursor<&'b [u8]>>;

const MAX_PARTS: usize = 20_000;
/// Files in a file, as a sheet in a paper.
const MAX_DEPTH: u32 = 3;
/// Further to the right a cell's column is not told by its place any more.
const MAX_COLUMN: usize = 256;

#[derive(Clone, Copy, PartialEq)]
enum Kind {
    Word,
    Sheet,
    Slides,
    Hangul,
}

pub fn read(bytes: &[u8], words: &mut Words, depth: u32) -> Read<()> {
    if depth > MAX_DEPTH {
        return Err(No::Unreadable);
    }
    let mut zip = zip::ZipArchive::new(Cursor::new(bytes)).map_err(|_| No::Unreadable)?;
    if zip.len() > MAX_PARTS {
        return Err(No::Unreadable);
    }
    let names: Vec<String> = zip.file_names().map(|n| n.map(|n| n.into_owned())).collect::<Result<_, _>>().map_err(|_| No::Unreadable)?;
    let has = |head: &str| names.iter().any(|n| n.starts_with(head));
    let kind = if has("word/") {
        Kind::Word
    } else if has("xl/") {
        Kind::Sheet
    } else if has("ppt/") {
        Kind::Slides
    } else if has("Contents/section") {
        Kind::Hangul
    } else {
        return Err(No::Unreadable);
    };
    if kind == Kind::Hangul && names.iter().any(|n| n == "META-INF/manifest.xml") {
        let manifest = part(&mut zip, "META-INF/manifest.xml", words)?;
        if manifest.windows(15).any(|w| w == b"encryption-data") {
            return Err(No::Locked);
        }
    }
    for n in ["docProps/custom.xml", "docMetadata/LabelInfo.xml"] {
        if names.iter().any(|x| x == n) {
            labels(&part(&mut zip, n, words)?, words)?;
        }
    }
    // What a part not known holds says nothing of whether the pages are pictures.
    let mut letters = 0;
    let book = if kind == Kind::Sheet { Book::of(&mut zip, &names, words)? } else { Book::default() };
    let mut pictures = false;
    let mut in_order: Vec<&String> = names.iter().collect();
    in_order.sort_by_key(|n| (n.len(), n.as_str()));
    for name in in_order {
        let lower = name.to_ascii_lowercase();
        let end = lower.rsplit('.').next().unwrap_or("");
        pictures |= super::picture(end) && !lower.contains("preview/") && !lower.starts_with("docprops/");
        let (before, put_in) = (words.text.len(), lower.contains("embeddings/"));
        let own = put_in || known(&lower, end);
        if put_in || !own {
            let inner = part(&mut zip, name, words)?;
            words.partial |= super::words_of(&inner, words, depth + 1).is_err();
            words.part('\n')?;
        } else if end == "xlsb" || lower == "xl/workbook.bin" {
            return Err(No::Unreadable);
        } else if end == "psmdcp" || end == "xml" && wanted(kind, &lower) {
            let xml = part(&mut zip, name, words)?;
            if kind == Kind::Sheet && lower.starts_with("xl/worksheets/") {
                sheet(&xml, &book, words)?;
            } else {
                flowing(&xml, words)?;
            }
            words.part('\n')?;
        }
        if own {
            letters += words.letters_from(before);
        }
    }
    words.partial |= pictures && letters < super::FEW_LETTERS;
    Ok(())
}

/// Whether a part is XML, or of a form that such files have beside their words. Any other is a file put in this one.
fn known(name: &str, end: &str) -> bool {
    matches!(end, "xml" | "psmdcp" | "rels" | "vml" | "rdf" | "hpf" | "odttf" | "fntdata" | "sigs")
        || super::picture(end)
        || name.ends_with('/')
        || name == "mimetype"
        || ["preview/", "scripts/"].iter().any(|d| name.starts_with(d))
        || ["/media/", "/printersettings/"].iter().any(|d| name.contains(d))
        || name.ends_with("/vbaproject.bin")
}

/// The parts with words of the person's, or a copy of them.
fn wanted(kind: Kind, name: &str) -> bool {
    const LAYOUT: [&str; 9] = ["styles", "settings", "websettings", "fonttable", "numbering", "theme", "presprops", "viewprops", "tablestyles"];
    let file = name.rsplit('/').next().unwrap_or("").trim_end_matches(".xml");
    if name.starts_with("docprops/") {
        return file != "custom";
    }
    if LAYOUT.iter().any(|l| file.starts_with(l)) {
        return false;
    }
    match kind {
        Kind::Word => name.starts_with("word/"),
        Kind::Slides => name.starts_with("ppt/"),
        Kind::Sheet => name.starts_with("xl/") && file != "sharedstrings" && file != "calcchain",
        Kind::Hangul => name.starts_with("contents/section") || name.starts_with("contents/masterpage") || name.starts_with("chart/"),
    }
}

fn part(zip: &mut Zip<'_>, name: &str, words: &mut Words) -> Read<Vec<u8>> {
    let file = zip.by_name(name).map_err(|e| match e {
        zip::result::ZipError::UnsupportedArchive(zip::result::ZipError::PASSWORD_REQUIRED) => No::Locked,
        _ => No::Unreadable,
    })?;
    let mut bytes = Vec::new();
    // By parts, so that what unpacks without end stops at the limit and not at the memory's.
    let mut file = BufReader::new(file);
    loop {
        let n = file.by_ref().take(1 << 20).read_to_end(&mut bytes).map_err(|_| No::Unreadable)?;
        words.unpack(n)?;
        if n == 0 {
            return Ok(bytes);
        }
    }
}

enum Step<'a> {
    Open(&'a BytesStart<'a>, &'a str),
    Close(&'a str),
    Text(&'a str),
}

/// Each step of an XML part, with names without their prefix. A name the part defines itself is not resolved.
fn steps(xml: &[u8], words: &mut Words, mut each: impl FnMut(Step<'_>, &mut Words) -> Read<()>) -> Read<()> {
    let xml = std::str::from_utf8(xml).map_err(|_| No::Unreadable)?;
    let mut reader = quick_xml::Reader::from_str(xml);
    let mut n = 0u32;
    loop {
        n = n.wrapping_add(1);
        if n % 4096 == 0 {
            words.unpack(0)?;
        }
        match reader.read_event().map_err(|_| No::Unreadable)? {
            Event::Start(e) => each(Step::Open(&e, e.local_name().as_ref()), words)?,
            Event::Empty(e) => {
                each(Step::Open(&e, e.local_name().as_ref()), words)?;
                each(Step::Close(e.local_name().as_ref()), words)?;
            }
            Event::End(e) => each(Step::Close(e.local_name().as_ref()), words)?,
            Event::Text(e) => each(Step::Text(&e.xml10_content()), words)?,
            Event::CData(e) => each(Step::Text(&e.xml10_content()), words)?,
            Event::GeneralRef(e) => {
                let c = match e.resolve_char_ref().map_err(|_| No::Unreadable)? {
                    Some(c) => c,
                    None => match &*e.borrow().into_inner() {
                        "amp" => '&',
                        "lt" => '<',
                        "gt" => '>',
                        "quot" => '"',
                        "apos" => '\'',
                        _ => '\u{fffd}',
                    },
                };
                each(Step::Text(c.encode_utf8(&mut [0; 4])), words)?;
            }
            Event::Eof => return Ok(()),
            _ => {}
        }
    }
}

fn attribute(e: &BytesStart<'_>, name: &str) -> Option<String> {
    let a = e.attributes().with_checks(false).flatten().find(|a| a.key.local_name().as_ref() == name)?;
    quick_xml::escape::unescape(&a.value).ok().map(|v| v.into_owned())
}

/// The words of a part in the order they stand.
fn flowing(xml: &[u8], words: &mut Words) -> Read<()> {
    let mut open: Vec<bool> = Vec::new();
    let mut cells = 0u32;
    steps(xml, words, |step, words| match step {
        Step::Open(e, name) => {
            // `t` words; `v`, `f` a chart's or another book's values; the rest a page's head and foot in a sheet, a comment, a title.
            open.push(matches!(name, "t" | "delText" | "v" | "text" | "title" | "subject" | "keywords" | "description" | "category" | "contentStatus" | "company" | "Company" | "definedName"));
            match name {
                "tc" => cells += 1,
                // Words of another form put in as they were, whatever their part is called.
                "altChunk" => words.partial = true,
                "tab" | "br" | "lineBreak" | "fwSpace" | "nbSpace" => words.part(' ')?,
                "hyphen" | "noBreakHyphen" => words.say("-")?,
                // A pivot's own copy of the rows it was made of; a sheet's name.
                "s" | "n" | "sheet" => {
                    if let Some(v) = attribute(e, "v").or_else(|| attribute(e, "name")) {
                        words.say(&v)?;
                        words.part('\n')?;
                    }
                }
                _ => {}
            }
            Ok(())
        }
        Step::Close(name) => {
            open.pop();
            match name {
                "tc" => {
                    cells = cells.saturating_sub(1);
                    while words.text.ends_with(' ') {
                        words.text.pop();
                    }
                    words.say("\t")
                }
                "tr" => words.say("\n"),
                // Lines of one cell stay in it.
                "p" if cells > 0 => words.part(' '),
                "p" | "v" | "text" | "title" | "subject" | "keywords" | "description" | "category" | "contentStatus" | "Company" | "definedName" => words.part('\n'),
                _ => Ok(()),
            }
        }
        // Hangul has marks inside a `t`, whose own words are not in one.
        Step::Text(s) => {
            if open.last() == Some(&true) {
                words.say(s)?;
            }
            Ok(())
        }
    })
}

/// What the cells of a book refer to.
#[derive(Default)]
struct Book {
    shared: Vec<String>,
    /// For each style of a cell, the digits' pattern of its number format, where it is one (`000000-0000000`).
    patterns: Vec<Option<String>>,
}

impl Book {
    fn of(zip: &mut Zip<'_>, names: &[String], words: &mut Words) -> Read<Self> {
        let mut book = Book::default();
        let find = |n: &str| names.iter().find(|x| x.eq_ignore_ascii_case(n));
        if let Some(n) = find("xl/sharedStrings.xml") {
            let xml = part(zip, n, words)?;
            let (mut inside, mut sound, mut held) = (false, false, 0);
            steps(&xml, words, |step, _| {
                match step {
                    Step::Open(_, "si") => book.shared.push(String::new()),
                    Step::Open(_, "t") => inside = !sound,
                    Step::Close("t") => inside = false,
                    // How a name is read aloud, which would stand in the middle of it.
                    Step::Open(_, "rPh") => sound = true,
                    Step::Close("rPh") => sound = false,
                    Step::Text(s) if inside => {
                        held += s.len();
                        if held > super::MAX_TEXT {
                            return Err(No::Unreadable);
                        }
                        if let Some(last) = book.shared.last_mut() {
                            last.push_str(s);
                        }
                    }
                    _ => {}
                }
                Ok(())
            })?;
        }
        if let Some(n) = find("xl/styles.xml") {
            let xml = part(zip, n, words)?;
            let mut formats: Vec<(String, String)> = Vec::new();
            let mut cells = false;
            steps(&xml, words, |step, _| {
                match step {
                    Step::Open(e, "numFmt") => {
                        if let (Some(id), Some(code)) = (attribute(e, "numFmtId"), attribute(e, "formatCode")) {
                            let code = code.replace(['\\', '"'], "");
                            if code.contains('0') && code.chars().all(|c| matches!(c, '0' | '-' | ' ')) {
                                formats.push((id, code));
                            }
                        }
                    }
                    Step::Open(_, "cellXfs") => cells = true,
                    Step::Close("cellXfs") => cells = false,
                    Step::Open(e, "xf") if cells => {
                        let id = attribute(e, "numFmtId");
                        book.patterns.push(formats.iter().find(|f| Some(&f.0) == id.as_ref()).map(|f| f.1.clone()));
                    }
                    _ => {}
                }
                Ok(())
            })?;
        }
        Ok(book)
    }

    /// A number as the sheet shows it: long ones may be stored as `9.01E+12`, and a pattern puts back leading zeros and dashes.
    fn shown(&self, value: &str, style: Option<usize>) -> String {
        let plain = match value.parse::<f64>() {
            Ok(n) if value.contains(['E', 'e']) && n.fract() == 0.0 && n.abs() < 1e18 => format!("{n:.0}"),
            _ => value.to_owned(),
        };
        let Some(pattern) = style.and_then(|s| self.patterns.get(s)?.as_ref()) else { return plain };
        let places = pattern.matches('0').count();
        if plain.len() > places || !plain.bytes().all(|b| b.is_ascii_digit()) {
            return plain;
        }
        let padded = format!("{plain:0>places$}");
        let mut digits = padded.chars();
        pattern.chars().map(|c| if c == '0' { digits.next().unwrap_or('0') } else { c }).collect()
    }
}

/// The column of a cell's address (`B3` is 1).
fn column(address: &str) -> usize {
    address.bytes().take_while(u8::is_ascii_alphabetic).fold(0usize, |n, b| n.saturating_mul(26).saturating_add((b.to_ascii_uppercase() - b'A') as usize + 1)).saturating_sub(1)
}

fn sheet(xml: &[u8], book: &Book, words: &mut Words) -> Read<()> {
    let (mut kind, mut style, mut value) = (String::new(), None, String::new());
    let (mut inside, mut next) = (false, 0usize);
    steps(xml, words, |step, words| {
        match step {
            Step::Open(_, "row") => next = 0,
            Step::Close("row") => words.say("\n")?,
            Step::Open(e, "c") => {
                let to = attribute(e, "r").map_or(next, |r| column(&r));
                if to < MAX_COLUMN {
                    words.say(&"\t".repeat(to.saturating_sub(next)))?;
                }
                next = to + 1;
                kind = attribute(e, "t").unwrap_or_default();
                style = attribute(e, "s").and_then(|s| s.parse().ok());
                value.clear();
            }
            Step::Open(_, "v" | "t" | "oddHeader" | "oddFooter" | "evenHeader" | "evenFooter" | "firstHeader" | "firstFooter") => inside = true,
            Step::Close("v" | "t") => inside = false,
            Step::Close("oddHeader" | "oddFooter" | "evenHeader" | "evenFooter" | "firstHeader" | "firstFooter") => {
                inside = false;
                words.part('\n')?;
                words.say(&page_line(&value))?;
                words.part('\n')?;
                value.clear();
            }
            Step::Text(s) if inside => value.push_str(s),
            Step::Close("c") => {
                let said = match kind.as_str() {
                    "s" => value.trim().parse::<usize>().ok().and_then(|n| book.shared.get(n).cloned()).ok_or(No::Unreadable)?,
                    "" | "n" => book.shown(&value, style),
                    _ => std::mem::take(&mut value),
                };
                // A line end inside a cell would end its row.
                words.say(&said.replace(['\n', '\r', '\t'], " "))?;
                words.say("\t")?;
                value.clear();
            }
            _ => {}
        }
        Ok(())
    })
}

/// A sheet's head or foot without its codes: `&L`, `&C`, `&R` part it, `&"font"` and `&12` dress it, `&P` is the page.
fn page_line(s: &str) -> String {
    let mut out = String::new();
    let mut rest = s.chars().peekable();
    while let Some(c) = rest.next() {
        if c != '&' {
            out.push(c);
            continue;
        }
        match rest.next() {
            Some('&') => out.push('&'),
            Some('L' | 'C' | 'R') => out.push('\n'),
            Some('"') => while rest.next().is_some_and(|c| c != '"') {},
            Some(d) if d.is_ascii_digit() => while rest.next_if(char::is_ascii_digit).is_some() {},
            _ => {}
        }
    }
    out
}

fn labels(xml: &[u8], words: &mut Words) -> Read<()> {
    let mut of: Option<(String, String)> = None;
    let mut said = String::new();
    steps(xml, words, |step, words| {
        match step {
            Step::Open(e, "property") => {
                said.clear();
                // MSIP_Label_<id>_<what>
                of = attribute(e, "name").and_then(|n| {
                    let (id, what) = n.strip_prefix("MSIP_Label_")?.split_once('_')?;
                    Some((id.to_owned(), what.to_owned()))
                });
            }
            Step::Open(e, "label") => {
                if let Some(id) = attribute(e, "id").filter(|_| attribute(e, "removed").as_deref() != Some("1")) {
                    named(words, id.trim_matches(['{', '}']), None);
                }
            }
            Step::Text(s) => said.push_str(s),
            Step::Close("property") => {
                if let Some((id, what)) = of.take() {
                    match what.as_str() {
                        "Name" => named(words, &id, Some(said.trim())),
                        "Enabled" if said.trim().eq_ignore_ascii_case("true") => named(words, &id, None),
                        _ => {}
                    }
                }
            }
            _ => {}
        }
        Ok(())
    })
}

fn named(words: &mut Words, id: &str, name: Option<&str>) {
    let at = words.labels.iter().position(|l| l.id.eq_ignore_ascii_case(id)).unwrap_or_else(|| {
        words.labels.push(Label { id: id.to_owned(), name: None });
        words.labels.len() - 1
    });
    if let Some(n) = name {
        words.labels[at].name = Some(n.to_owned());
    }
}
