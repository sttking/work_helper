//! PDF. Its letters are asked of an interpreter that draws them, since only that knows which letter a code of a font is.
use super::{Label, No, Read, Words};
use hayro_interpret::font::{Glyph, GlyphRun};
use hayro_interpret::hayro_cmap::BfString;
use hayro_interpret::hayro_syntax::{object::{Dict, Stream}, LoadPdfError, Pdf};
use hayro_interpret::kurbo::{Affine, BezPath, Point, Rect};
use hayro_interpret::{
    interpret_page, BlendMode, ClipPath, Context, Device, DrawMode, DrawProps, Image, ImageDrawProps, InterpreterCache, InterpreterSettings,
    InterpreterWarning, SoftMask,
};

use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::Arc;

struct Page<'w> {
    words: &'w mut Words,
    /// Where the last letter ended and how high it was.
    last: Option<(Point, f64)>,
    letters: usize,
    unknown: usize,
    /// The part of the page that its largest picture covers.
    picture: f64,
    area: f64,
    full: bool,
}

impl Page<'_> {
    fn say(&mut self, s: &str) {
        self.full |= self.words.say(s).is_err();
    }
}

impl Device<'_> for Page<'_> {
    fn draw_glyph_run(&mut self, run: &GlyphRun<'_, '_>, props: DrawProps<'_>, _: &DrawMode) {
        for g in run.glyphs() {
            let t = props.transform * g.transform();
            let at = t * Point::ZERO;
            // A letter's own space has a thousand units to its height.
            let height = ((t * Point::new(0.0, 1000.0)) - at).hypot().max(0.1);
            if let Some((end, h)) = self.last {
                let gap = (at.x - end.x) / h;
                if (at.y - end.y).abs() > h * 0.5 || gap < -2.0 {
                    self.say("\n");
                } else if gap > 0.6 {
                    self.say("\t");
                } else if gap > 0.15 && !self.words.text.ends_with(char::is_whitespace) {
                    self.say(" ");
                }
            }
            // Told by most fonts; else as wide as half its height, as a digit is.
            let wide = match &**g {
                Glyph::Outline(o) => o.advance_width(),
                Glyph::Type3(o) => o.advance_width(),
            };
            self.last = Some((t * Point::new(f64::from(wide.unwrap_or(500.0)), 0.0), height));
            self.letters += 1;
            match g.as_unicode() {
                Some(BfString::Char(c)) if c != '\u{fffd}' && c != '\0' => self.say(c.encode_utf8(&mut [0; 4])),
                Some(BfString::String(s)) => self.say(&s),
                _ => {
                    self.unknown += 1;
                    self.say("\u{fffd}");
                }
            }
        }
    }

    fn draw_image(&mut self, image: Image<'_, '_>, props: ImageDrawProps<'_>) {
        let (w, h) = (f64::from(image.width()), f64::from(image.height()));
        let drawn = props.transform.transform_rect_bbox(Rect::new(0.0, 0.0, w, h));
        self.picture = self.picture.max(drawn.area() / self.area);
    }

    fn draw_path(&mut self, _: &BezPath, _: DrawProps<'_>, _: &DrawMode) {}
    fn push_clip_path(&mut self, _: &ClipPath) {}
    fn push_transparency_group(&mut self, _: f32, _: Option<SoftMask<'_>>, _: BlendMode, _: bool, _: bool) {}
    fn pop_clip(&mut self) {}
    fn pop_transparency_group(&mut self) {}
}

pub fn read(bytes: &[u8], words: &mut Words) -> Read<()> {
    let pdf = Pdf::new(bytes.to_vec()).map_err(|e| match e {
        LoadPdfError::Decryption(_) => No::Locked,
        LoadPdfError::Invalid => No::Unreadable,
    })?;
    labels(&pdf, words);
    if pdf.pages().is_empty() {
        return Err(No::Unreadable);
    }
    let cache = InterpreterCache::new();
    // The words in a font that could not be loaded are passed over with this alone.
    let passed = Arc::new(AtomicBool::new(false));
    let tells = passed.clone();
    let settings = InterpreterSettings {
        warning_sink: Arc::new(move |w| tells.store(tells.load(Relaxed) || matches!(w, InterpreterWarning::UnsupportedFont), Relaxed)),
        ..Default::default()
    };
    for page in pdf.pages().iter() {
        words.unpack(page.page_stream().map_or(0, <[u8]>::len))?;
        let (w, h) = page.render_dimensions();
        let (w, h) = (f64::from(w), f64::from(h));
        let before = words.text.len();
        let mut context = Context::new(Affine::IDENTITY, Rect::new(0.0, 0.0, w, h), &cache, pdf.xref(), settings.clone());
        let mut at = Page { words, last: None, letters: 0, unknown: 0, picture: 0.0, area: (w * h).max(1.0), full: false };
        interpret_page(page, &mut context, &mut at);
        let Page { letters, unknown, picture, full, .. } = at;
        if full {
            return Err(No::Unreadable);
        }
        words.partial |= unknown * 10 > letters || (picture > 0.4 && words.letters_from(before) < super::FEW_LETTERS);
        words.part('\n')?;
    }
    words.partial |= passed.load(Relaxed);
    Ok(())
}

/// Office writes a paper's labels into the PDF it makes of it, as properties by the names they have there.
fn labels(pdf: &Pdf, words: &mut Words) {
    let root: Option<Dict<'_>> = pdf.xref().get(pdf.xref().root_id());
    let Some(data) = root.and_then(|r| r.get::<Stream<'_>>(b"Metadata".as_ref())).and_then(|s| s.decoded().ok()) else { return };
    let said = String::from_utf8_lossy(&data);
    for piece in said.split("MSIP_Label_").skip(1) {
        let Some((id, name)) = piece.split_once("_Name>") else { continue };
        if id.len() == 36 && !words.labels.iter().any(|l| l.id == id) {
            words.labels.push(Label { id: id.to_owned(), name: name.split('<').next().map(str::to_owned) });
        }
    }
}
