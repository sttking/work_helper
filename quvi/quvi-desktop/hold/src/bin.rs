//! The recycle bin (docs/spec/pc_files.md PCF-I7): the app itself puts a file there that its helper opened and it let through,
//! known by the file's identity, and takes back only that. Nothing is ever deleted for good: where the system would, the file
//! stays or is written back.
use crate::disk::{id, long, renamed, unknown};
use serde::Deserialize;
use serde_json::{json, Value};
use std::cell::{Cell, RefCell};
use std::fs::{self, File, OpenOptions};
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::rc::Rc;
use windows::core::{implement, Error, Ref, Result, HRESULT, HSTRING, PCWSTR};
use windows::Win32::Foundation::E_ABORT;
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CoTaskMemFree, CLSCTX_ALL, COINIT_APARTMENTTHREADED, COINIT_DISABLE_OLE1DDE};
use windows::Win32::UI::Shell::*;
use windows_sys::Win32::Storage::FileSystem::{
    FileRenameInfo, FileRenameInfoEx, DELETE, FILE_FLAG_OPEN_REPARSE_POINT, FILE_READ_ATTRIBUTES, FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE,
};

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Put {
    path: String,
    id: String,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Back {
    /// Where it stands in the recycle bin, as `put` told.
    at: String,
    id: String,
    to: String,
}

fn input<T: serde::de::DeserializeOwned>() -> io::Result<T> {
    Ok(serde_json::from_reader(io::stdin().lock())?)
}

fn answer(r: io::Result<Value>) -> Value {
    r.unwrap_or_else(|e| match e.raw_os_error() {
        Some(32 | 33) => json!({ "did": "held" }),
        code => json!({ "did": "failed", "code": code }),
    })
}

pub fn put() -> Value {
    answer(input().and_then(|p: Put| bin(&p.path, &p.id)))
}

pub fn back() -> Value {
    answer(input().and_then(|b: Back| unbin(&b)))
}

/// Refused while another program writes in it or does not let it go.
fn to_move(path: &str) -> io::Result<File> {
    OpenOptions::new()
        .access_mode(FILE_READ_ATTRIBUTES | DELETE)
        .share_mode(FILE_SHARE_READ | FILE_SHARE_DELETE)
        .custom_flags(FILE_FLAG_OPEN_REPARSE_POINT)
        .open(long(path))
}

fn is(f: &File, own: &str) -> io::Result<bool> {
    Ok(id(f)?.as_deref() == Some(own))
}

fn bin(path: &str, own: &str) -> io::Result<Value> {
    drop(to_move(path)?);
    // Kept open: should the system delete it for good after all, its content can still be read from here.
    let mut file = OpenOptions::new().read(true).share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE).open(long(path))?;
    if !is(&file, own)? {
        return Ok(json!({ "did": "changed" }));
    }
    let seen = Rc::new(Seen::default());
    let went = recycle(path, seen.clone());
    if seen.no_bin.get() {
        return Ok(json!({ "did": "no-bin" }));
    }
    if let Some(at) = seen.at.borrow().clone() {
        // The path may have come to name another file since it was opened: that one goes back.
        return Ok(match to_move(&at).and_then(|f| is(&f, own)) {
            Ok(false) => {
                unbin(&Back { id: id(&File::open(long(&at))?)?.unwrap_or_default(), at, to: path.into() })?;
                json!({ "did": "changed" })
            }
            _ => json!({ "did": "binned", "at": at }),
        });
    }
    match fs::symlink_metadata(long(path)) {
        // Deleted and still open here, the name can refuse to be looked at.
        Err(e) if e.kind() == io::ErrorKind::NotFound || went.is_ok() => {
            // Never told as a failure: that one says the file stands.
            Ok(match written_back(&mut file, path) {
                Ok(()) => json!({ "did": "no-bin" }),
                Err(at) => json!({ "did": "lost", "at": at }),
            })
        }
        _ => Err(went.err().and_then(|e| Some(io::Error::from_raw_os_error(win32(e.code())?))).unwrap_or_else(|| io::ErrorKind::Other.into())),
    }
}

/// The system's own number in the shell's answer; none when it is one of the shell's.
fn win32(h: HRESULT) -> Option<i32> {
    // COPYENGINE_E_SHARING_VIOLATION_SRC
    if h.0 as u32 == 0x8027_0024 {
        return Some(32);
    }
    (h.0 as u32 >> 16 == 0x8007).then_some(h.0 & 0xffff)
}

/// Beside its place first: the system may keep the name until the deleted file is closed. Where it fails, tells where what could
/// be written stands, which may be a part only; none when nothing could be.
fn written_back(file: &mut File, path: &str) -> std::result::Result<(), Option<String>> {
    let beside = format!("{path}.~back");
    let mut new = OpenOptions::new().write(true).create_new(true).open(long(&beside)).map_err(|_| None)?;
    let back = || -> io::Result<()> {
        io::Seek::rewind(file)?;
        io::copy(file, &mut new)?;
        new.sync_all()?;
        drop(new);
        *file = File::open(long(&beside))?;
        fs::rename(long(&beside), long(path))
    };
    back().map_err(|_| Some(beside))
}

#[derive(Default)]
struct Seen {
    /// The system has no recycle bin for it, and was stopped.
    no_bin: Cell<bool>,
    at: RefCell<Option<String>>,
}

fn recycle(path: &str, seen: Rc<Seen>) -> Result<()> {
    unsafe {
        CoInitializeEx(None, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE).ok()?;
        let work: IFileOperation = CoCreateInstance(&FileOperation, None, CLSCTX_ALL)?;
        work.SetOperationFlags(FOF_NO_UI | FOF_ALLOWUNDO | FOFX_RECYCLEONDELETE | FOFX_EARLYFAILURE)?;
        let item: IShellItem = SHCreateItemFromParsingName(&HSTRING::from(path), None)?;
        let sink: IFileOperationProgressSink = Sink(seen).into();
        work.DeleteItem(&item, &sink)?;
        work.PerformOperations()
    }
}

#[implement(IFileOperationProgressSink)]
struct Sink(Rc<Seen>);

#[allow(non_snake_case)]
impl IFileOperationProgressSink_Impl for Sink_Impl {
    fn PreDeleteItem(&self, flags: u32, _: Ref<IShellItem>) -> Result<()> {
        if flags & TSF_DELETE_RECYCLE_IF_POSSIBLE.0 as u32 != 0 {
            return Ok(());
        }
        self.0.no_bin.set(true);
        Err(Error::from_hresult(E_ABORT))
    }
    fn PostDeleteItem(&self, _: u32, _: Ref<IShellItem>, went: HRESULT, new: Ref<IShellItem>) -> Result<()> {
        if let (true, Some(new)) = (went.is_ok(), new.as_ref()) {
            let name = unsafe { new.GetDisplayName(SIGDN_FILESYSPATH)? };
            *self.0.at.borrow_mut() = unsafe { name.to_string() }.ok();
            unsafe { CoTaskMemFree(Some(name.0 as *const _)) };
        }
        Ok(())
    }
    fn StartOperations(&self) -> Result<()> { Ok(()) }
    fn FinishOperations(&self, _: HRESULT) -> Result<()> { Ok(()) }
    fn PreRenameItem(&self, _: u32, _: Ref<IShellItem>, _: &PCWSTR) -> Result<()> { Ok(()) }
    fn PostRenameItem(&self, _: u32, _: Ref<IShellItem>, _: &PCWSTR, _: HRESULT, _: Ref<IShellItem>) -> Result<()> { Ok(()) }
    fn PreMoveItem(&self, _: u32, _: Ref<IShellItem>, _: Ref<IShellItem>, _: &PCWSTR) -> Result<()> { Ok(()) }
    fn PostMoveItem(&self, _: u32, _: Ref<IShellItem>, _: Ref<IShellItem>, _: &PCWSTR, _: HRESULT, _: Ref<IShellItem>) -> Result<()> { Ok(()) }
    fn PreCopyItem(&self, _: u32, _: Ref<IShellItem>, _: Ref<IShellItem>, _: &PCWSTR) -> Result<()> { Ok(()) }
    fn PostCopyItem(&self, _: u32, _: Ref<IShellItem>, _: Ref<IShellItem>, _: &PCWSTR, _: HRESULT, _: Ref<IShellItem>) -> Result<()> { Ok(()) }
    fn PreNewItem(&self, _: u32, _: Ref<IShellItem>, _: &PCWSTR) -> Result<()> { Ok(()) }
    fn PostNewItem(&self, _: u32, _: Ref<IShellItem>, _: &PCWSTR, _: &PCWSTR, _: u32, _: HRESULT, _: Ref<IShellItem>) -> Result<()> { Ok(()) }
    fn UpdateProgress(&self, _: u32, _: u32) -> Result<()> { Ok(()) }
    fn ResetTimer(&self) -> Result<()> { Ok(()) }
    fn PauseTimer(&self) -> Result<()> { Ok(()) }
    fn ResumeTimer(&self) -> Result<()> { Ok(()) }
}

/// The name in the recycle bin of the note that stands beside a binned file; none where the path is no place in a recycle bin.
fn note_of(at: &str) -> Option<String> {
    let parts: Vec<&str> = at.split('\\').collect();
    let [drive, bin, owner, name] = parts[..] else { return None };
    let is_bin = drive.len() == 2 && drive.ends_with(':') && bin.eq_ignore_ascii_case("$Recycle.Bin") && !owner.starts_with('.');
    name.strip_prefix("$R").filter(|_| is_bin).map(|rest| format!(r"{drive}\{bin}\{owner}\$I{rest}"))
}

fn unbin(b: &Back) -> io::Result<Value> {
    let gone = || Ok(json!({ "did": "gone" }));
    let Some(note) = note_of(&b.at) else { return gone() };
    let file = match to_move(&b.at) {
        Err(e) if matches!(e.raw_os_error(), Some(2 | 3)) => return gone(),
        f => f?,
    };
    if !is(&file, &b.id)? {
        return gone();
    }
    let moved = match renamed(&file, &b.to, FileRenameInfoEx, 0) {
        Err(e) if unknown(&e) => renamed(&file, &b.to, FileRenameInfo, 0),
        r => r,
    };
    match moved {
        Err(e) if matches!(e.raw_os_error(), Some(80 | 183)) => return Ok(json!({ "did": "stands" })),
        r => r?,
    }
    // Without its file the note is a row in the recycle bin that opens nothing.
    let _ = fs::remove_file(long(&note));
    Ok(json!({ "did": "back" }))
}
