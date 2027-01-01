//! What Windows tells of an open handle. Every call is on the handle, but for a file's other names, which the system gives
//! only by a path: they are taken only when the handle's own place and number of names are the same before and after.
use super::disk::{done, handle_of, id, long, renamed, unknown};
use super::{fingerprint, Entry, Kept, Opened, Stays};
use std::ffi::OsString;
use std::fs::{File, OpenOptions};
use std::io;
use std::os::windows::ffi::{OsStrExt, OsStringExt};
use std::os::windows::fs::{FileExt, OpenOptionsExt};
use std::path::Path;
use windows_sys::Win32::Foundation::{
    ERROR_ACCESS_DENIED, ERROR_INVALID_PARAMETER, ERROR_MORE_DATA, ERROR_NOT_SUPPORTED, ERROR_NOT_SAME_DEVICE, ERROR_NO_MORE_FILES,
    INVALID_HANDLE_VALUE,
};
use windows_sys::Win32::Security::{
    GetAce, GetKernelObjectSecurity, GetSecurityDescriptorDacl, SetKernelObjectSecurity, ACE_HEADER, ACL, DACL_SECURITY_INFORMATION, INHERITED_ACE,
    PSECURITY_DESCRIPTOR,
};
use windows_sys::Win32::Storage::FileSystem::*;

/// The file, and its place when it was opened: the one the app judged.
pub struct Handle(File, String);

// Between 1601, where Windows counts from, and 1970.
const EPOCH_MS: i64 = 11_644_473_600_000;
const NAME_SURROGATE: u32 = 0x2000_0000;
/// The content is not on this PC, or not whole.
const ONLINE: u32 = FILE_ATTRIBUTE_RECALL_ON_DATA_ACCESS | FILE_ATTRIBUTE_RECALL_ON_OPEN | FILE_ATTRIBUTE_OFFLINE;

fn unix_ms(filetime: i64) -> i64 {
    filetime / 10_000 - EPOCH_MS
}

fn wide(s: &str) -> Vec<u16> {
    Path::new(s).as_os_str().encode_wide().chain([0]).collect()
}

/// A name that is not valid UTF-16 has no text to send, and one put in its place would be another file's.
fn text(units: &[u16]) -> io::Result<String> {
    OsString::from_wide(units).into_string().map_err(|_| io::ErrorKind::InvalidData.into())
}

/// Shared with every other program, so nothing the person has open or does meanwhile is hindered.
fn opened(path: &str, access: u32) -> io::Result<File> {
    OpenOptions::new()
        .access_mode(access)
        .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE)
        .custom_flags(FILE_FLAG_BACKUP_SEMANTICS)
        .open(long(path))
}

fn denied(e: &io::Error) -> bool {
    e.raw_os_error() == Some(ERROR_ACCESS_DENIED as i32)
}

/// Normalized, with the drive's letter. A held helper may be refused that, since it can take a look at the folders above;
/// then it is the name the file was opened by, with links resolved, unless that may hold a short name: one would hide what
/// the folder is called.
fn final_path(f: &File) -> io::Result<String> {
    match path_of(f, FILE_NAME_NORMALIZED) {
        Err(e) if denied(&e) => {
            let place = path_of(f, FILE_NAME_OPENED)?;
            let short = |n: &str| n.bytes().zip(n.bytes().skip(1)).any(|(a, b)| a == b'~' && b.is_ascii_digit());
            if short(&place) { Err(e) } else { Ok(place) }
        }
        place => place,
    }
}

fn path_of(f: &File, how: u32) -> io::Result<String> {
    let mut buffer = vec![0u16; 1024];
    loop {
        let n = unsafe { GetFinalPathNameByHandleW(handle_of(f), buffer.as_mut_ptr(), buffer.len() as u32, how) } as usize;
        if n == 0 {
            return Err(io::Error::last_os_error());
        }
        if n < buffer.len() {
            return text(&buffer[..n]);
        }
        buffer.resize(n + 1, 0);
    }
}

fn info(f: &File) -> io::Result<BY_HANDLE_FILE_INFORMATION> {
    let mut i: BY_HANDLE_FILE_INFORMATION = unsafe { std::mem::zeroed() };
    done(unsafe { GetFileInformationByHandle(handle_of(f), &mut i) })?;
    Ok(i)
}

/// Its own identity and those of the folders above it. One that cannot be asked fails the opening on a drive of this PC: a
/// renamed blocked folder would show only there — but for one the system refuses, as it does a held helper above what is
/// opened to it: that they are left out is told with them. A share may let nobody look at the folders above.
fn ids(f: &File, place: &str) -> io::Result<(Option<Vec<String>>, bool)> {
    let Some(own) = id(f)? else { return Ok((None, false)) };
    let mut all = vec![own];
    let share = place.starts_with(r"\\?\UNC\");
    let mut above = Path::new(place).parent();
    while let Some(p) = above.filter(|p| p.parent().is_some()) {
        match opened(&p.to_string_lossy(), FILE_READ_ATTRIBUTES).and_then(|d| id(&d)) {
            Ok(Some(i)) => all.push(i),
            Ok(None) => return Ok((None, false)),
            Err(_) if share => return Ok((None, false)),
            Err(e) if denied(&e) => return Ok((Some(all), true)),
            Err(e) => return Err(e),
        }
        above = p.parent();
    }
    Ok((Some(all), false))
}

fn all_names(place: &str) -> io::Result<Vec<String>> {
    // Each name comes from the root of its disk on; `\\?\C:` is what stands before it.
    let drive = place.get(..6).filter(|d| d.starts_with(r"\\?\") && d.ends_with(':')).ok_or(io::ErrorKind::Unsupported)?;
    let mut names = Vec::new();
    let mut buffer = vec![0u16; 32 * 1024];
    let mut n = buffer.len() as u32;
    let search = unsafe { FindFirstFileNameW(wide(place).as_ptr(), 0, &mut n, buffer.as_mut_ptr()) };
    if search == INVALID_HANDLE_VALUE {
        return Err(io::Error::last_os_error());
    }
    let mut found = Ok(());
    while found.is_ok() {
        let end = buffer.iter().position(|u| *u == 0).unwrap_or(buffer.len());
        found = text(&buffer[..end]).map(|name| names.push(format!("{drive}{name}")));
        n = buffer.len() as u32;
        if found.is_ok() && unsafe { FindNextFileNameW(search, &mut n, buffer.as_mut_ptr()) } == 0 {
            found = Err(io::Error::last_os_error());
        }
    }
    unsafe { FindClose(search) };
    match found {
        Err(e) if matches!(e.raw_os_error().unwrap_or(0) as u32, ERROR_NO_MORE_FILES | ERROR_HANDLE_EOF) => Ok(names),
        Err(e) => Err(e),
        Ok(()) => Ok(names),
    }
}

const ERROR_HANDLE_EOF: u32 = 38;

pub fn open(path: &str, content: bool) -> io::Result<(Handle, Opened)> {
    let file = opened(path, if content { FILE_GENERIC_READ } else { FILE_READ_ATTRIBUTES })?;
    let i = info(&file)?;
    let folder = is_folder(&i);
    // The right to list a folder is asked of a folder only: of a file the same bit is the right to read it, which would
    // fetch an online-only one.
    let file = if folder && !content { relisted(&file, &i, path)? } else { file };
    let opened = described(&file, &i)?;
    let at = opened.final_path.clone();
    Ok((Handle(file, at), opened))
}

fn is_folder(i: &BY_HANDLE_FILE_INFORMATION) -> bool {
    i.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY != 0
}

fn described(file: &File, i: &BY_HANDLE_FILE_INFORMATION) -> io::Result<Opened> {
    let folder = is_folder(i);
    let place = final_path(file)?;
    let names = if folder || i.nNumberOfLinks == 1 {
        Some(vec![place.clone()])
    } else {
        let names = all_names(&place).ok();
        let same = final_path(file)? == place && info(file)?.nNumberOfLinks == i.nNumberOfLinks;
        names.filter(|n| same && n.len() == i.nNumberOfLinks as usize && n.iter().any(|x| x.to_uppercase() == place.to_uppercase()))
    };
    let (ids, above_unread) = ids(file, &place)?;
    Ok(Opened {
        ids,
        above_unread,
        names,
        final_path: place,
        folder,
        size: (i.nFileSizeHigh as u64) << 32 | i.nFileSizeLow as u64,
        modified: unix_ms((i.ftLastWriteTime.dwHighDateTime as i64) << 32 | i.ftLastWriteTime.dwLowDateTime as i64),
        online_only: i.dwFileAttributes & ONLINE != 0,
    })
}

fn same(i: &BY_HANDLE_FILE_INFORMATION, j: &BY_HANDLE_FILE_INFORMATION) -> bool {
    (i.dwVolumeSerialNumber, i.nFileIndexHigh, i.nFileIndexLow) == (j.dwVolumeSerialNumber, j.nFileIndexHigh, j.nFileIndexLow)
}

/// The same folder opened again with the right to list it.
fn relisted(first: &File, i: &BY_HANDLE_FILE_INFORMATION, path: &str) -> io::Result<File> {
    let again = opened(path, FILE_LIST_DIRECTORY | FILE_READ_ATTRIBUTES | SYNCHRONIZE)?;
    let j = info(&again)?;
    if same(i, &j) && final_path(first)? == final_path(&again)? {
        Ok(again)
    } else {
        Err(io::ErrorKind::NotFound.into())
    }
}

pub fn list(h: &Handle) -> io::Result<Vec<Entry>> {
    let mut entries = Vec::new();
    // Aligned as the structure in it is.
    let mut buffer = vec![0u64; 8 * 1024];
    let mut class = FileFullDirectoryRestartInfo;
    loop {
        let size = (buffer.len() * 8) as u32;
        if let Err(e) = done(unsafe { GetFileInformationByHandleEx(handle_of(&h.0), class, buffer.as_mut_ptr().cast(), size) }) {
            return match e.raw_os_error().unwrap_or(0) as u32 {
                ERROR_NO_MORE_FILES => Ok(entries),
                ERROR_MORE_DATA => {
                    buffer.resize(buffer.len() * 2, 0);
                    continue;
                }
                _ => Err(e),
            };
        }
        class = FileFullDirectoryInfo;
        let mut at = 0usize;
        loop {
            // The system wrote a whole entry at each of these places.
            let (e, name) = unsafe {
                let p = buffer.as_ptr().cast::<u8>().add(at).cast::<FILE_FULL_DIR_INFO>();
                let units = (*p).FileNameLength as usize / 2;
                (&*p, std::slice::from_raw_parts((&raw const (*p).FileName).cast::<u16>(), units))
            };
            // A name that is no text is left out: nothing could ask for it by that name.
            if let Ok(name) = text(name) {
                if name != "." && name != ".." {
                    // For a reparse point its kind stands where the size of the extended attributes otherwise does.
                    let link = e.FileAttributes & FILE_ATTRIBUTE_REPARSE_POINT != 0 && e.EaSize & NAME_SURROGATE != 0;
                    entries.push(Entry {
                        name,
                        folder: e.FileAttributes & FILE_ATTRIBUTE_DIRECTORY != 0,
                        link,
                        size: e.EndOfFile as u64,
                        modified: unix_ms(e.LastWriteTime),
                    });
                }
            }
            if e.NextEntryOffset == 0 {
                break;
            }
            at += e.NextEntryOffset as usize;
        }
    }
}

pub fn read(h: &Handle, offset: u64, len: usize) -> io::Result<Vec<u8>> {
    let mut bytes = vec![0; len];
    let mut at = 0;
    while at < len {
        match h.0.seek_read(&mut bytes[at..], offset + at as u64) {
            Ok(0) => break,
            Ok(n) => at += n,
            Err(e) if e.raw_os_error() == Some(ERROR_HANDLE_EOF as i32) => break,
            Err(e) => return Err(e),
        }
    }
    bytes.truncate(at);
    Ok(bytes)
}

/// Whether the system takes the file away when its last opening ends.
fn gone_when_closed(f: &File, gone: bool) -> io::Result<()> {
    let i = FILE_DISPOSITION_INFO { DeleteFile: gone };
    done(unsafe { SetFileInformationByHandle(handle_of(f), FileDispositionInfo, (&raw const i).cast(), std::mem::size_of_val(&i) as u32) })
}

pub fn make(beside: &Handle, name: &str) -> io::Result<(Handle, Opened)> {
    let at = final_path(&beside.0)?;
    let folder = if is_folder(&info(&beside.0)?) { at.as_str() } else { parent(&at)? };
    let make = |access: u32| {
        OpenOptions::new()
            .write(true)
            .create_new(true)
            .access_mode(FILE_GENERIC_READ | FILE_GENERIC_WRITE | DELETE | access)
            .share_mode(FILE_SHARE_READ | FILE_SHARE_DELETE)
            .open(long(&format!(r"{folder}\{name}")))
    };
    // To give it the old file's own permissions; a hold may refuse the right, and then only a file that has some is not replaced.
    let file = match make(WRITE_DAC) {
        Err(e) if denied(&e) => make(0)?,
        made => made?,
    };
    // Told before it is marked: a file on its way out may no longer be asked for its place.
    let opened = described(&file, &info(&file)?);
    gone_when_closed(&file, true)?;
    let opened = opened?;
    let at = opened.final_path.clone();
    Ok((Handle(file, at), opened))
}

fn parent(place: &str) -> io::Result<&str> {
    place.rsplit_once('\\').map(|(folder, _)| folder).ok_or_else(|| io::ErrorKind::NotFound.into())
}

pub fn write(h: &Handle, offset: u64, bytes: &[u8]) -> io::Result<()> {
    let mut at = 0;
    while at < bytes.len() {
        match h.0.seek_write(&bytes[at..], offset + at as u64)? {
            0 => return Err(io::ErrorKind::WriteZero.into()),
            n => at += n,
        }
    }
    Ok(())
}

pub fn place(new: &Handle, name: &str, over: Option<(Handle, String)>) -> io::Result<Result<Opened, Kept>> {
    let old = match over {
        None => None,
        Some((old, was)) => match locked(&old, &was)? {
            Ok(old) => Some(old),
            Err(why) => return Ok(Err(why)),
        },
    };
    gone_when_closed(&new.0, false)?;
    let placed = (move || {
        let mut told = described(&new.0, &info(&new.0)?)?;
        let made = told.final_path;
        let to = format!(r"{}\{name}", parent(&made)?);
        told.final_path = to.clone();
        if let Some(old) = &old {
            if final_path(&old.0)?.to_uppercase() != to.to_uppercase() {
                return Ok(Err(Kept::Changed));
            }
            if carry(&old.0, &to, &new.0, &made).is_err() {
                return Ok(Err(Kept::Attached));
            }
        }
        new.0.sync_all()?;
        let replaces = old.is_some();
        match renamed(&new.0, &to, FileRenameInfoEx, if replaces { REPLACE | POSIX } else { 0 }) {
            Err(e) if unknown(&e) => {
                // A disk of another kind (exFAT) replaces only what nobody has open, this program included.
                drop(old);
                renamed(&new.0, &to, FileRenameInfo, replaces as u32)?
            }
            r => r?,
        }
        Ok(Ok(told))
    })();
    match placed {
        // Placed: what cannot be told of it now must not turn it into a failure.
        Ok(Ok(told)) => Ok(Ok(info(&new.0).and_then(|i| described(&new.0, &i)).unwrap_or(told))),
        Ok(Err(why)) => gone_when_closed(&new.0, true).map(|()| Err(why)),
        Err(e) => {
            let _ = gone_when_closed(&new.0, true);
            Err(e)
        }
    }
}

/// Fails with a sharing violation while another program has the file open to write, or does not let it be moved.
pub fn move_to(old: Handle, into: &Handle, name: &str) -> io::Result<Result<Opened, Stays>> {
    let was = info(&old.0)?;
    if is_folder(&was) {
        return Err(io::ErrorKind::InvalidInput.into());
    }
    let file = OpenOptions::new()
        .access_mode(FILE_READ_ATTRIBUTES | DELETE)
        .share_mode(FILE_SHARE_READ | FILE_SHARE_DELETE)
        .custom_flags(FILE_FLAG_OPEN_REPARSE_POINT)
        .open(long(&final_path(&old.0)?))?;
    // Not shared for deleting: the folder keeps its name and its place until the file is in it.
    let folder = OpenOptions::new()
        .access_mode(FILE_LIST_DIRECTORY | FILE_READ_ATTRIBUTES)
        .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE)
        .custom_flags(FILE_FLAG_BACKUP_SEMANTICS)
        .open(long(&final_path(&into.0)?))?;
    if !same(&info(&file)?, &was) || !same(&info(&folder)?, &info(&into.0)?) {
        return Ok(Err(Stays::Changed));
    }
    // The system tells the place each has now, and only the one it was opened at was judged (PCF-I4).
    let at = final_path(&folder)?;
    if final_path(&file)? != old.1 || at != into.1 {
        return Ok(Err(Stays::Changed));
    }
    let mut told = described(&file, &was)?;
    let to = format!(r"{at}\{name}");
    told.final_path = to.clone();
    // Some disks move only a file that nobody else has open, this program included.
    drop(old);
    let moved = match renamed(&file, &to, FileRenameInfoEx, 0) {
        Err(e) if unknown(&e) => renamed(&file, &to, FileRenameInfo, 0),
        r => r,
    };
    match moved {
        Err(e) if e.raw_os_error() == Some(ERROR_NOT_SAME_DEVICE as i32) => return Ok(Err(Stays::Drive)),
        r => r?,
    }
    // Moved: what cannot be told of it now must not turn it into a failure.
    Ok(Ok(info(&file).and_then(|i| described(&file, &i)).unwrap_or(told)))
}

/// The disk keeps permissions.
const FILE_PERSISTENT_ACLS: u32 = 8;
const REPLACE: u32 = 1;
const POSIX: u32 = 2;

/// The old file, opened so that no other program writes in it until it is replaced. Fails with a sharing violation while one
/// has it open to write.
fn locked(old: &Handle, was: &str) -> io::Result<Result<Handle, Kept>> {
    let lock = OpenOptions::new()
        .access_mode(FILE_GENERIC_READ | DELETE)
        .share_mode(FILE_SHARE_READ | FILE_SHARE_DELETE)
        .open(long(&final_path(&old.0)?))?;
    let i = info(&lock)?;
    let lock = Handle(lock, old.1.clone());
    if !same(&i, &info(&old.0)?) || fingerprint(&lock)? != was {
        return Ok(Err(Kept::Changed));
    }
    if i.dwFileAttributes & FILE_ATTRIBUTE_READONLY != 0 {
        return Ok(Err(Kept::Readonly));
    }
    if i.nNumberOfLinks > 1 {
        return Ok(Err(Kept::Names));
    }
    if i.dwFileAttributes & FILE_ATTRIBUTE_ENCRYPTED != 0 {
        return Ok(Err(Kept::Attached));
    }
    Ok(Ok(lock))
}

/// What stands with a file beside its content: its own permissions, when it was made, whether it is hidden, and its other
/// streams — the mark that it came from the internet is one, and without it a program would trust the file.
fn carry(old: &File, old_at: &str, new: &File, new_at: &str) -> io::Result<()> {
    if let Some(own) = own_permissions(old)? {
        done(unsafe { SetKernelObjectSecurity(handle_of(new), DACL_SECURITY_INFORMATION, own.as_ptr() as PSECURITY_DESCRIPTOR) })?;
    }
    for stream in streams(old_at)? {
        let mut from = opened(&format!("{old_at}{stream}"), FILE_GENERIC_READ)?;
        let mut to = OpenOptions::new()
            .write(true)
            .create_new(true)
            .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE)
            .open(format!("{new_at}{stream}"))?;
        io::copy(&mut from, &mut to)?;
        to.sync_all()?;
    }
    let mut i: FILE_BASIC_INFO = unsafe { std::mem::zeroed() };
    let size = std::mem::size_of_val(&i) as u32;
    done(unsafe { GetFileInformationByHandleEx(handle_of(old), FileBasicInfo, (&raw mut i).cast(), size) })?;
    // A time of nought stays as it is.
    let kept = FILE_BASIC_INFO {
        CreationTime: i.CreationTime,
        FileAttributes: FILE_ATTRIBUTE_ARCHIVE | i.FileAttributes & (FILE_ATTRIBUTE_HIDDEN | FILE_ATTRIBUTE_SYSTEM | FILE_ATTRIBUTE_NOT_CONTENT_INDEXED),
        ..Default::default()
    };
    done(unsafe { SetFileInformationByHandle(handle_of(new), FileBasicInfo, (&raw const kept).cast(), size) })
}

/// Its permissions when any is its own and not its folder's: a new file has the folder's by itself.
fn own_permissions(f: &File) -> io::Result<Option<Vec<u64>>> {
    let mut kind = 0;
    done(unsafe { GetVolumeInformationByHandleW(handle_of(f), std::ptr::null_mut(), 0, std::ptr::null_mut(), std::ptr::null_mut(), &mut kind, std::ptr::null_mut(), 0) })?;
    if kind & FILE_PERSISTENT_ACLS == 0 {
        return Ok(None);
    }
    let mut need = 0;
    unsafe { GetKernelObjectSecurity(handle_of(f), DACL_SECURITY_INFORMATION, std::ptr::null_mut(), 0, &mut need) };
    let mut all = vec![0u64; (need as usize).div_ceil(8).max(1)];
    let sd = all.as_mut_ptr() as PSECURITY_DESCRIPTOR;
    done(unsafe { GetKernelObjectSecurity(handle_of(f), DACL_SECURITY_INFORMATION, sd, (all.len() * 8) as u32, &mut need) })?;
    let (mut present, mut given, mut list) = (0, 0, std::ptr::null_mut::<ACL>());
    done(unsafe { GetSecurityDescriptorDacl(sd, &mut present, &mut list, &mut given) })?;
    if present == 0 || list.is_null() {
        return Ok(Some(all));
    }
    let count = unsafe { (*list).AceCount } as u32;
    for n in 0..count {
        let mut one = std::ptr::null_mut();
        done(unsafe { GetAce(list, n, &mut one) })?;
        if unsafe { (*one.cast::<ACE_HEADER>()).AceFlags } as u32 & INHERITED_ACE == 0 {
            return Ok(Some(all));
        }
    }
    Ok(None)
}

/// The names of its streams, each `:name:$DATA`, but for the content itself.
fn streams(place: &str) -> io::Result<Vec<String>> {
    let mut d: WIN32_FIND_STREAM_DATA = unsafe { std::mem::zeroed() };
    let none = |e: &io::Error| matches!(e.raw_os_error().unwrap_or(0) as u32, ERROR_HANDLE_EOF | ERROR_INVALID_PARAMETER | ERROR_NOT_SUPPORTED);
    let search = unsafe { FindFirstStreamW(wide(place).as_ptr(), FindStreamInfoStandard, (&raw mut d).cast(), 0) };
    if search == INVALID_HANDLE_VALUE {
        // A disk without streams.
        let e = io::Error::last_os_error();
        return if none(&e) { Ok(vec![]) } else { Err(e) };
    }
    let mut names = Vec::new();
    let mut found = Ok(());
    while found.is_ok() {
        let end = d.cStreamName.iter().position(|u| *u == 0).unwrap_or(d.cStreamName.len());
        found = text(&d.cStreamName[..end]).map(|name| names.push(name));
        if found.is_ok() && unsafe { FindNextStreamW(search, (&raw mut d).cast()) } == 0 {
            found = Err(io::Error::last_os_error());
        }
    }
    unsafe { FindClose(search) };
    match found {
        Err(e) if e.raw_os_error() != Some(ERROR_HANDLE_EOF as i32) => Err(e),
        _ => Ok(names.into_iter().filter(|n| n != "::$DATA").collect()),
    }
}
