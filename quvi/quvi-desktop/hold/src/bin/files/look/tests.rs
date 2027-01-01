//! boundary — the words of a paper come out whole, cells apart, and what is locked, broken or too large is never told as read.
//!
//! Rule: PCF-I6
use super::*;
use std::io::Write as _;
use zip::write::SimpleFileOptions;

fn seen(bytes: &[u8]) -> Look {
    look(|at, len| Ok(bytes[(at as usize).min(bytes.len())..(at as usize + len).min(bytes.len())].to_vec())).unwrap()
}

fn zipped(parts: &[(&str, &str)]) -> Vec<u8> {
    let mut zip = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
    for (name, text) in parts {
        zip.start_file(*name, SimpleFileOptions::default()).unwrap();
        zip.write_all(text.as_bytes()).unwrap();
    }
    zip.finish().unwrap().into_inner()
}

fn container(streams: &[(&str, &[u8])]) -> Vec<u8> {
    let mut file = cfb::CompoundFile::create(std::io::Cursor::new(Vec::new())).unwrap();
    for (name, bytes) in streams {
        if let Some((storage, _)) = name[1..].split_once('/') {
            file.create_storage_all(format!("/{storage}")).unwrap();
        }
        file.create_stream(name).unwrap().write_all(bytes).unwrap();
    }
    file.flush().unwrap();
    file.into_inner().into_inner()
}

fn hwp(flags: u32, records: &[(u32, u32, Vec<u8>)]) -> Vec<u8> {
    let mut head = b"HWP Document File".to_vec();
    head.resize(36, 0);
    head.extend(flags.to_le_bytes());
    head.resize(256, 0);
    let mut body = Vec::new();
    for (tag, level, data) in records {
        body.extend((tag | level << 10 | (data.len() as u32) << 20).to_le_bytes());
        body.extend(data);
    }
    let mut packed = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
    packed.write_all(&body).unwrap();
    let body = if flags & 1 == 1 { packed.finish().unwrap() } else { body };
    container(&[("/FileHeader", &head), ("/BodyText/Section0", &body)])
}

fn wide(s: &str) -> Vec<u8> {
    s.encode_utf16().flat_map(u16::to_le_bytes).collect()
}

#[test]
fn a_word_paper_is_read_through_its_runs_cells_head_and_foot() {
    let l = seen(&zipped(&[
        ("word/document.xml", "<w:document xmlns:w='w'><w:p><w:r><w:t>9001</w:t></w:r><w:r><w:t>01-1234567 &amp; &#44032;</w:t></w:r></w:p>\
          <w:tbl><w:tr><w:tc><w:p><w:r><w:t>이름</w:t></w:r></w:p></w:tc><w:tc><w:p/></w:tc><w:tc><w:p><w:t>계좌</w:t></w:p><w:p><w:t>번호</w:t></w:p></w:tc></w:tr></w:tbl></w:document>"),
        ("word/header1.xml", "<w:hdr xmlns:w='w'><w:p><w:t>대외비</w:t></w:p></w:hdr>"),
        ("word/styles.xml", "<w:styles xmlns:w='w'><w:t>모양</w:t></w:styles>"),
    ]));
    assert_eq!((l.state, l.partial), ("text", false));
    assert_eq!(l.text, "대외비\n900101-1234567 & 가\n이름\t\t계좌 번호\t\n");
}

#[test]
fn a_sheet_keeps_each_cell_in_its_column_and_shows_numbers_as_the_person_sees_them() {
    let l = seen(&zipped(&[
        ("xl/workbook.xml", "<workbook><sheets><sheet name='급여'/></sheets></workbook>"),
        ("xl/sharedStrings.xml", "<sst><si><t>계좌</t></si><si><r><t>주민</t></r><r><t>번호</t></r><rPh><t>x</t></rPh></si></sst>"),
        ("xl/styles.xml", r#"<styleSheet><numFmts><numFmt numFmtId="164" formatCode="000000\-0000000"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="164"/></cellXfs></styleSheet>"#),
        ("xl/worksheets/sheet1.xml", "<worksheet><sheetData><row><c r='A1' t='s'><v>0</v></c><c r='C1' t='s'><v>1</v></c></row>\
          <row><c r='A2'><v>1.10234567890E+11</v></c><c r='C2' s='1'><v>101013234567</v></c></row>\
          <row><c r='B3' t='inlineStr'><is><t>두 줄\n글</t></is></c></row></sheetData><headerFooter><oddFooter>&amp;C&amp;\"맑은 고딕\"&amp;12대외비 &amp;P</oddFooter></headerFooter></worksheet>"),
    ]));
    assert_eq!(l.text, "급여\n계좌\t\t주민번호\t\n110234567890\t\t010101-3234567\t\n\t두 줄 글\t\n\n대외비 \n");
}

#[test]
fn slides_and_hangul_papers_and_what_is_put_in_them_are_read() {
    let sheet = zipped(&[("xl/worksheets/sheet1.xml", "<worksheet><row><c><v>7</v></c></row></worksheet>")]);
    let mut zip = zip::ZipWriter::new_append(std::io::Cursor::new(zipped(&[("ppt/slides/slide1.xml", "<p:sld xmlns:p='p' xmlns:a='a'><a:p><a:t>제목</a:t></a:p></p:sld>")]))).unwrap();
    zip.start_file("ppt/embeddings/a.xlsx", SimpleFileOptions::default()).unwrap();
    zip.write_all(&sheet).unwrap();
    assert_eq!(seen(&zip.finish().unwrap().into_inner()).text, "7\t\n제목\n");

    let l = seen(&zipped(&[("Contents/section0.xml", "<hs:sec xmlns:hs='s' xmlns:hp='p'><hp:p><hp:run><hp:t>가<hp:tab/>나</hp:t></hp:run></hp:p></hs:sec>")]));
    assert_eq!((l.state, l.text.as_str()), ("text", "가 나\n"));
}

#[test]
fn an_old_hangul_paper_is_read_by_its_cells() {
    let cell = |column: u16, row: u16| [vec![1, 0, 0, 0, 0, 0, 0, 0], column.to_le_bytes().to_vec(), row.to_le_bytes().to_vec()].concat();
    let records = |text: &str| {
        vec![
            (66, 0, vec![0; 4]), (67, 1, [wide("앞"), vec![9, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 9, 0], wide(text), vec![13, 0]].concat()),
            (77, 2, vec![]), (72, 2, cell(0, 0)), (66, 2, vec![0; 4]), (67, 3, wide("이름")), (72, 2, cell(1, 0)), (66, 2, vec![0; 4]), (67, 3, wide("계좌")),
            (72, 2, cell(0, 1)), (66, 2, vec![0; 4]), (67, 3, wide("김하나")), (66, 0, vec![0; 4]), (67, 1, wide("끝")),
        ]
    };
    for flags in [0, 1] {
        assert_eq!(seen(&hwp(flags, &records("뒤"))).text, "앞 뒤\n이름\t계좌\n김하나\n끝\n");
    }
    assert_eq!(seen(&hwp(2, &[])).state, "locked");
    assert_eq!(seen(&hwp(4, &[])).state, "unreadable");
}

#[test]
fn text_is_read_in_each_of_the_ways_it_is_written() {
    let said = "이름 똠방, 900101-1234567 abc";
    let (cp949, _, _) = encoding_rs::EUC_KR.encode(said);
    for bytes in [said.as_bytes().to_vec(), [b"\xef\xbb\xbf", said.as_bytes()].concat(), wide(said), [vec![0xff, 0xfe], wide(said)].concat(), cp949.into_owned()] {
        let l = seen(&bytes);
        assert_eq!((l.state, l.text.as_str()), ("text", said));
    }
    assert_eq!(seen(b"").state, "text");
    for bytes in [&b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR"[..], b"{\\rtf1 \\'b1\\'e8}", b"Content-Transfer-Encoding: base64\n\nOTAwMTAx", b"\xff\xd8\xff\xe0\0\x10JFIF"] {
        assert_eq!(seen(bytes).state, "unreadable");
    }
}

#[test]
fn a_locked_file_says_so() {
    assert_eq!(seen(&container(&[("/EncryptedPackage", b"x"), ("/EncryptionInfo", b"x")])).state, "locked");
    assert_eq!(seen(b"\x9b DRMONE  ....").state, "locked");
    assert_eq!(seen(b"<## NASCA DRM FILE - VER1.00 ##>").state, "locked");
    let manifest = "<m><file-entry><odf:encryption-data xmlns:odf='o'/></file-entry></m>";
    assert_eq!(seen(&zipped(&[("Contents/section0.xml", "x"), ("META-INF/manifest.xml", manifest)])).state, "locked");
    assert_eq!(seen(&container(&[("/WordDocument", b"x")])).state, "unreadable");
}

#[test]
fn labels_are_told_by_name_where_the_file_has_one() {
    let (a, b) = ("11111111-2222-3333-4444-555555555555", "66666666-2222-3333-4444-555555555555");
    let custom = format!(
        "<Properties><property name='MSIP_Label_{a}_Enabled'><vt:lpwstr xmlns:vt='v'>true</vt:lpwstr></property>\
         <property name='MSIP_Label_{a}_Name'><vt:lpwstr xmlns:vt='v'>사내 기밀</vt:lpwstr></property><property name='다른 것'><x>1</x></property></Properties>"
    );
    let info = format!("<clbl:labelList xmlns:clbl='c'><clbl:label id='{{{b}}}' removed='0'/></clbl:labelList>");
    let l = seen(&zipped(&[("word/document.xml", "<d/>"), ("docProps/custom.xml", &custom), ("docMetadata/LabelInfo.xml", &info)]));
    assert_eq!(l.labels, [Label { id: a.into(), name: Some("사내 기밀".into()) }, Label { id: b.into(), name: None }]);
}

#[test]
fn what_is_not_read_whole_is_not_told_as_read() {
    let doc = ("word/document.xml", "<d><p><t>붙임</t></p></d>");
    assert!(seen(&zipped(&[doc, ("word/media/image1.png", "x")])).partial, "a picture with next to no words");
    let long = format!("<d><p><t>{}</t></p></d>", "가".repeat(200));
    assert!(!seen(&zipped(&[("word/document.xml", &long), ("word/media/image1.png", "x")])).partial);
    assert!(seen(&zipped(&[("word/document.xml", &long), ("word/embeddings/oleObject1.bin", "\u{1}\0\0")])).partial);
    for bytes in [
        zipped(&[("word/document.xml", "<d><t>열린")]).split_last_chunk::<40>().unwrap().0.to_vec(),
        zipped(&[("word/document.xml", "<d><t>a</b></d>")]),
        zipped(&[("xl/worksheets/sheet1.xml", "<w><row><c t='s'><v>5</v></c></row></w>")]),
        zipped(&[("a.txt", "x")]),
        b"%PDF-1.4 nothing".to_vec(),
        hwp(0, &[(67, 0, vec![0; 8])])[..700].to_vec(),
    ] {
        let l = seen(&bytes);
        assert_eq!((l.state, l.text.as_str()), ("unreadable", ""));
    }
}

#[test]
fn a_part_of_a_form_not_known_is_told_as_not_read() {
    let long = "가".repeat(200);
    let word = format!("<w:document xmlns:w='w'><w:p><w:t>{long}</w:t></w:p></w:document>");
    let hangul = format!("<s><p><t>{long}</t></p></s>");
    let partial = |parts: &[(&str, &str)]| {
        let l = seen(&zipped(parts));
        assert_eq!(l.state, "text", "{parts:?}");
        l.partial
    };
    let chunk = word.replace("<w:p>", "<w:altChunk r:id='c1'/><w:p>");
    assert!(partial(&[("word/document.xml", &chunk), ("word/chunk.xml", "<html><body>900101-1234567</body></html>")]), "words another program put in, by what refers to them");
    assert!(partial(&[("word/document.xml", &word), ("word/afchunk.mht", "Content-Transfer-Encoding: base64\n\nOTAwMTAx")]));
    assert!(partial(&[("xl/worksheets/sheet1.xml", "<w/>"), ("xl/model/item.data", "\u{1}\0\0")]));
    for ole in ["BinData/ole1.ole", "BinData/OLE2.OLE"] {
        assert!(partial(&[("Contents/section0.xml", &hangul), (ole, "\u{1}\0\0")]), "{ole}");
    }

    // What every such file has beside its words is not asked about.
    assert!(!partial(&[
        ("[Content_Types].xml", "<t/>"), ("_rels/.rels", "<r/>"), ("word/_rels/document.xml.rels", "<r/>"), ("word/document.xml", &word), ("word/styles.xml", "<s/>"), ("word/media/image1.svg", "x"),
        ("word/media/image2.PNG", "x"), ("word/fonts/font1.odttf", "x"), ("word/vbaProject.bin", "x"), ("customXml/item1.xml", "<a/>"), ("docProps/thumbnail.wmf", "x"), ("word/theme/", ""),
    ]));
    assert!(!partial(&[("xl/worksheets/sheet1.xml", "<w/>"), ("xl/printerSettings/printerSettings1.bin", "\u{1}\0\0"), ("xl/drawings/vmlDrawing1.vml", "<x/>")]));
    assert!(!partial(&[("ppt/slides/slide1.xml", &word), ("ppt/media/media1.mp4", "x"), ("ppt/fonts/font1.fntdata", "x")]));
    assert!(!partial(&[
        ("mimetype", "application/hwp+zip"), ("version.xml", "<v/>"), ("settings.xml", "<s/>"), ("META-INF/container.rdf", "<r/>"), ("META-INF/manifest.xml", "<m/>"), ("Contents/content.hpf", "<p/>"),
        ("Contents/header.xml", "<h/>"), ("Contents/section0.xml", &hangul), ("BinData/image1.bmp", "x"), ("Preview/PrvText.txt", "x"), ("Preview/PrvImage.png", "x"), ("Scripts/headerScripts", "x"), ("Scripts/sourceScripts", "x"),
    ]));
}

#[test]
fn a_scan_is_told_however_long_the_parts_beside_it_are() {
    let core = format!("<coreProperties xmlns='http://schemas.openxmlformats.org/package/2006/metadata/core-properties'><creator>{}</creator><title>대외비</title></coreProperties>", "a".repeat(200));
    let scan = [("word/document.xml", "<d><p><t>붙임</t></p></d>"), ("word/media/image1.png", "x")];
    let with = |name: &str, text: &str| seen(&zipped(&[scan[0], scan[1], (name, text)]));
    let l = with("package/services/metadata/core-properties/1f.psmdcp", &core);
    assert_eq!((l.partial, l.text.as_str()), (true, "붙임\n대외비\n"), "its title is told, as that of docProps/core.xml");
    assert!(with("word/notes.txt", &"가".repeat(200)).partial, "words of a part not known are not the paper's own");
    let l = seen(&zipped(&[("word/document.xml", &format!("<d><p><t>{}</t></p></d>", "가".repeat(200))), ("package/services/metadata/core-properties/1f.psmdcp", &core)]));
    assert!(!l.partial, "nor asked about by themselves");
}

#[test]
fn an_object_in_an_old_hangul_paper_is_told_as_not_read() {
    let with = |name: &str| {
        let mut file = cfb::CompoundFile::open(std::io::Cursor::new(hwp(1, &[(67, 0, wide(&"가".repeat(200)))]))).unwrap();
        file.create_storage("/BinData").unwrap();
        file.create_stream(format!("/BinData/{name}")).unwrap().write_all(b"x").unwrap();
        file.flush().unwrap();
        let l = seen(&file.into_inner().into_inner());
        assert_eq!(l.state, "text");
        l.partial
    };
    assert!(with("BIN0001.OLE") && with("BIN0002.ole"));
    assert!(!with("BIN0001.jpg") && !with("BIN0002.BMP"));
}

#[test]
fn what_unpacks_without_end_is_unreadable() {
    let mut zip = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
    zip.start_file("word/document.xml", SimpleFileOptions::default()).unwrap();
    let blank = vec![b' '; 1 << 20];
    for _ in 0..=MAX_UNPACKED >> 20 {
        zip.write_all(&blank).unwrap();
    }
    assert_eq!(seen(&zip.finish().unwrap().into_inner()).state, "unreadable");
    let words = format!("<d><t>{}</t></d>", "a".repeat(MAX_TEXT + 1));
    assert_eq!(seen(&zipped(&[("word/document.xml", &words)])).state, "unreadable");
}

/// A PDF of one page a content, whose font `F` is `font`, with its metadata.
fn pdf(font: &str, metadata: &str, pages: &[&[u8]]) -> Vec<u8> {
    let stream = |b: &[u8]| [format!("<< /Length {} >>\nstream\n", b.len()).as_bytes(), b, b"\nendstream"].concat();
    let first = 5;
    let kids: String = (0..pages.len()).map(|i| format!("{} 0 R ", first + i * 2)).collect();
    let mut objects = vec![
        b"<< /Type /Catalog /Pages 2 0 R /Metadata 4 0 R >>".to_vec(), format!("<< /Type /Pages /Count {} /Kids [{kids}] >>", pages.len()).into_bytes(), font.as_bytes().to_vec(), stream(metadata.as_bytes())];
    for (i, content) in pages.iter().enumerate() {
        let it = first + i * 2 + 1;
        objects.push(format!("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 500] /Contents {it} 0 R /Resources << /Font << /F 3 0 R >> >> >>").into_bytes());
        objects.push(stream(content));
    }
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut places = Vec::new();
    for (i, o) in objects.iter().enumerate() {
        places.push(out.len());
        out.extend([format!("{} 0 obj\n", i + 1).as_bytes(), o, b"\nendobj\n"].concat());
    }
    let table = out.len();
    out.extend(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).bytes());
    out.extend(places.iter().flat_map(|p| format!("{p:010} 00000 n \n").into_bytes()));
    out.extend(format!("trailer << /Size {} /Root 1 0 R >>\nstartxref\n{table}\n%%EOF", objects.len() + 1).bytes());
    out
}

const UHC: &str = "<< /Type /Font /Subtype /Type0 /BaseFont /Batang /Encoding /KSCms-UHC-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 \
    /BaseFont /Batang /CIDSystemInfo << /Registry (Adobe) /Ordering (Korea1) /Supplement 1 >> /DW 1000 >>] >>";

#[test]
fn a_pdf_with_words_is_read_and_a_page_that_is_a_picture_is_told() {
    let hex = |s: &str| encoding_rs::EUC_KR.encode(s).0.iter().map(|b| format!("{b:02x}")).collect::<String>();
    let words = format!("BT /F 10 Tf 50 400 Td <{}> Tj 150 0 Td <{}> Tj -150 -20 Td <{}> Tj ET", hex("이름"), hex("계좌번호"), hex("김하나"));
    let l = seen(&pdf(UHC, "", &[words.as_bytes()]));
    assert_eq!((l.state, l.partial, l.text.as_str()), ("text", false, "이름\t계좌번호\n김하나\n"));
    let id = "11111111-2222-3333-4444-555555555555";
    let l = seen(&pdf(UHC, &format!("<x><pdfx:MSIP_Label_{id}_Enabled>true</x><pdfx:MSIP_Label_{id}_Name>기밀</pdfx:MSIP_Label_{id}_Name></x>"), &[words.as_bytes()]));
    assert_eq!(l.labels, [Label { id: id.into(), name: Some("기밀".into()) }]);

    let scan = b"q 500 0 0 500 0 0 cm BI /W 1 /H 1 /CS /G /BPC 8 ID \xff EI Q";
    let l = seen(&pdf(UHC, "", &[words.as_bytes(), scan]));
    assert_eq!((l.state, l.partial), ("text", true));
}

#[test]
fn letters_a_pdf_does_not_name_are_not_taken_for_words() {
    let font = "<< /Type /Font /Subtype /Type0 /BaseFont /Own /Encoding /Identity-H /DescendantFonts [<< /Type /Font /Subtype /CIDFontType2 \
        /BaseFont /Own /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 1000 >>] >>";
    assert!(seen(&pdf(font, "", &[b"BT /F 10 Tf 50 400 Td <004100420043> Tj ET"])).partial);
    let broken = "<< /Type /Font /Subtype /Nothing /BaseFont /Own >>";
    assert!(seen(&pdf(broken, "", &[b"BT /F 10 Tf 50 400 Td (900101-1234567) Tj ET"])).partial);
}
