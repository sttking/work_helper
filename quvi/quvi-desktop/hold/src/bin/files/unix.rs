//! The same on a system the tests run on. The app carries the helper for Windows only.
use super::{fingerprint, Entry, Kept, Opened, Stays};
use std::cell::RefCell;
use std::fs::{self, File, Metadata, OpenOptions};
use std::io;
use std::os::fd::AsRawFd;
use std::os::unix::fs::{FileExt, MetadataExt};
use std::path::{Path, PathBuf};

/// The file, where it was made while it is not placed yet, and where it stood when it was opened.
pub struct Handle(File, RefCell<Option<PathBuf>>, Option<PathBuf>);

impl Drop for Handle {
    fn drop(&mut self) {
        if let Some(made) = self.1.take() {
            let _ = fs::remove_file(made);
        }
    }
}

fn modified(m: &Metadata) -> i64 {
    m.mtime() * 1000 + m.mtime_nsec() / 1_000_000
}

pub fn open(path: &str, _content: bool) -> io::Result<(Handle, Opened)> {
    let file = File::open(path)?;
    let opened = described(&file)?;
    let at = PathBuf::from(&opened.final_path);
    Ok((Handle(file, RefCell::new(None), Some(at)), opened))
}

fn described(file: &File) -> io::Result<Opened> {
    let m = file.metadata()?;
    let place = fs::read_link(format!("/proc/self/fd/{}", file.as_raw_fd()))?;
    let id = |m: &Metadata| format!("{:x}:{:x}", m.dev(), m.ino());
    let above = place.ancestors().skip(1).filter(|p| *p != Path::new("/"));
    let ids = above.map(|p| fs::metadata(p).map(|m| id(&m))).collect::<io::Result<Vec<_>>>()?;
    let final_path = place.to_string_lossy().into_owned();
    Ok(Opened {
        names: (m.is_dir() || m.nlink() == 1).then(|| vec![final_path.clone()]),
        final_path,
        ids: Some([vec![id(&m)], ids].concat()),
        above_unread: false,
        folder: m.is_dir(),
        size: m.len(),
        modified: modified(&m),
        online_only: false,
    })
}

fn path_of(h: &Handle) -> io::Result<PathBuf> {
    fs::read_link(format!("/proc/self/fd/{}", h.0.as_raw_fd()))
}

pub fn make(beside: &Handle, name: &str) -> io::Result<(Handle, Opened)> {
    let at = path_of(beside)?;
    let folder = if beside.0.metadata()?.is_dir() { &at } else { at.parent().ok_or(io::ErrorKind::NotFound)? };
    let made = folder.join(name);
    let file = OpenOptions::new().read(true).write(true).create_new(true).open(&made)?;
    let opened = described(&file)?;
    Ok((Handle(file, RefCell::new(Some(made)), None), opened))
}

pub fn write(h: &Handle, offset: u64, bytes: &[u8]) -> io::Result<()> {
    h.0.write_all_at(bytes, offset)
}

pub fn place(new: &Handle, name: &str, over: Option<(Handle, String)>) -> io::Result<Result<Opened, Kept>> {
    let made = path_of(new)?;
    let to = made.with_file_name(name);
    if let Some((old, was)) = &over {
        let (a, b) = (old.0.metadata()?, fs::metadata(&to)?);
        if (a.dev(), a.ino()) != (b.dev(), b.ino()) || fingerprint(old)? != *was {
            return Ok(Err(Kept::Changed));
        }
    }
    new.0.sync_all()?;
    if over.is_some() {
        fs::rename(&made, &to)?;
    } else {
        fs::hard_link(&made, &to)?;
        fs::remove_file(&made)?;
    }
    new.1.take();
    described(&new.0).map(Ok)
}

pub fn move_to(old: Handle, into: &Handle, name: &str) -> io::Result<Result<Opened, Stays>> {
    let folder = path_of(into)?;
    if into.2.as_ref() != Some(&folder) {
        return Ok(Err(Stays::Changed));
    }
    let to = folder.join(name);
    let m = old.0.metadata()?;
    // By the name it was opened by: the system here tells the name it has now.
    let Some(from) = &old.2 else { return Err(io::ErrorKind::InvalidInput.into()) };
    match fs::symlink_metadata(from) {
        Ok(now) if (now.dev(), now.ino()) == (m.dev(), m.ino()) => {}
        Ok(_) => return Ok(Err(Stays::Changed)),
        Err(e) => return Err(e),
    }
    match fs::hard_link(from, &to) {
        Err(e) if e.kind() == io::ErrorKind::CrossesDevices => return Ok(Err(Stays::Drive)),
        r => r?,
    }
    fs::remove_file(from)?;
    described(&File::open(&to)?).map(Ok)
}

pub fn list(h: &Handle) -> io::Result<Vec<Entry>> {
    fs::read_dir(format!("/proc/self/fd/{}", h.0.as_raw_fd()))?
        .map(|e| {
            let e = e?;
            let m = e.metadata()?;
            Ok(Entry {
                name: e.file_name().to_string_lossy().into_owned(),
                folder: m.is_dir(),
                link: m.is_symlink(),
                size: m.len(),
                modified: modified(&m),
            })
        })
        .collect()
}

pub fn read(h: &Handle, offset: u64, len: usize) -> io::Result<Vec<u8>> {
    let mut bytes = vec![0; len];
    let n = h.0.read_at(&mut bytes, offset)?;
    bytes.truncate(n);
    Ok(bytes)
}
