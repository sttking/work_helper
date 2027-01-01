//! What the programs of this folder ask of Windows about one file in the same way.
use std::fs::File;
use std::io;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::io::AsRawHandle;
use std::path::Path;
use windows_sys::Win32::Foundation::{ERROR_INVALID_FUNCTION, ERROR_INVALID_PARAMETER, ERROR_NOT_SUPPORTED, HANDLE};
use windows_sys::Win32::Storage::FileSystem::*;

/// The path as the system takes it without its limit of 260 letters.
pub fn long(path: &str) -> String {
    match path.strip_prefix(r"\\") {
        Some(rest) if rest.starts_with(r"?\") => path.into(),
        Some(share) => format!(r"\\?\UNC\{share}"),
        None => format!(r"\\?\{path}"),
    }
}

pub fn handle_of(f: &File) -> HANDLE {
    f.as_raw_handle() as HANDLE
}

pub fn done(ok: i32) -> io::Result<()> {
    if ok == 0 {
        Err(io::Error::last_os_error())
    } else {
        Ok(())
    }
}

/// Null on a disk that has no such identities.
pub fn id(f: &File) -> io::Result<Option<String>> {
    let mut i: FILE_ID_INFO = unsafe { std::mem::zeroed() };
    let size = std::mem::size_of::<FILE_ID_INFO>() as u32;
    match done(unsafe { GetFileInformationByHandleEx(handle_of(f), FileIdInfo, (&raw mut i).cast(), size) }) {
        Ok(()) => {
            let file: String = i.FileId.Identifier.iter().map(|b| format!("{b:02x}")).collect();
            Ok(Some(format!("{:x}:{file}", i.VolumeSerialNumber)))
        }
        Err(e) => match e.raw_os_error().unwrap_or(0) as u32 {
            ERROR_INVALID_PARAMETER | ERROR_NOT_SUPPORTED | ERROR_INVALID_FUNCTION => Ok(None),
            _ => Err(e),
        },
    }
}

/// The disk does not know this way of renaming.
pub fn unknown(e: &io::Error) -> bool {
    matches!(e.raw_os_error().unwrap_or(0) as u32, ERROR_INVALID_PARAMETER | ERROR_NOT_SUPPORTED | ERROR_INVALID_FUNCTION)
}

pub fn renamed(f: &File, to: &str, class: FILE_INFO_BY_HANDLE_CLASS, how: u32) -> io::Result<()> {
    let to: Vec<u16> = Path::new(&long(to)).as_os_str().encode_wide().collect();
    let size = std::mem::offset_of!(FILE_RENAME_INFO, FileName) + (to.len() + 1) * 2;
    // Aligned as the structure in it is.
    let mut buffer = vec![0u64; size.div_ceil(8)];
    let i = buffer.as_mut_ptr().cast::<FILE_RENAME_INFO>();
    unsafe {
        (*i).Anonymous.Flags = how;
        (*i).FileNameLength = (to.len() * 2) as u32;
        std::ptr::copy_nonoverlapping(to.as_ptr(), (&raw mut (*i).FileName).cast::<u16>(), to.len());
        done(SetFileInformationByHandle(handle_of(f), class, buffer.as_ptr().cast(), size as u32))
    }
}
