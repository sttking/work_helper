//! This PC as Windows tells it. The folders are asked of the system: each can be moved, and a name put together would then
//! leave the real one open (PCF-I3).
use serde_json::{json, Value};
use std::ptr::null_mut;
use windows_sys::core::GUID;
use windows_sys::Win32::Storage::FileSystem::{GetDriveTypeW, GetLogicalDrives};
use windows_sys::Win32::System::Com::CoTaskMemFree;
use windows_sys::Win32::System::SystemInformation::{
    ComputerNameDnsFullyQualified, ComputerNameDnsHostname, ComputerNameNetBIOS, GetComputerNameExW, COMPUTER_NAME_FORMAT,
};
use windows_sys::Win32::System::WindowsProgramming::{DRIVE_FIXED, DRIVE_REMOTE, DRIVE_REMOVABLE};
use windows_sys::Win32::UI::Shell::*;

fn folder(id: &GUID) -> Option<String> {
    let mut p = null_mut();
    let ok = unsafe { SHGetKnownFolderPath(id, KF_FLAG_DONT_VERIFY as u32, null_mut(), &mut p) } == 0;
    // The system ends the text with a zero, and frees nothing by itself, also after a failure.
    let path = (ok && !p.is_null()).then(|| unsafe {
        let len = (0..).take_while(|i| *p.add(*i) != 0).count();
        String::from_utf16_lossy(std::slice::from_raw_parts(p, len))
    });
    unsafe { CoTaskMemFree(p.cast()) };
    path
}

fn name(kind: COMPUTER_NAME_FORMAT) -> Option<String> {
    let mut buffer = [0u16; 1024];
    let mut n = buffer.len() as u32;
    let ok = unsafe { GetComputerNameExW(kind, buffer.as_mut_ptr(), &mut n) } != 0;
    (ok && n > 0).then(|| String::from_utf16_lossy(&buffer[..n as usize]))
}

fn drives() -> Vec<Value> {
    let there = unsafe { GetLogicalDrives() };
    (0..26u8)
        .filter(|i| there & (1 << i) != 0)
        .map(|i| {
            let root = format!("{}:\\", (b'A' + i) as char);
            let wide: Vec<u16> = root.encode_utf16().chain([0]).collect();
            let kind = match unsafe { GetDriveTypeW(wide.as_ptr()) } {
                DRIVE_FIXED => "fixed",
                DRIVE_REMOVABLE => "removable",
                DRIVE_REMOTE => "network",
                _ => "other",
            };
            json!({ "root": root, "kind": kind })
        })
        .collect()
}

pub fn pc() -> Value {
    json!({
        "home": folder(&FOLDERID_Profile),
        "homes": folder(&FOLDERID_UserProfiles),
        "appData": [folder(&FOLDERID_LocalAppData), folder(&FOLDERID_RoamingAppData), folder(&FOLDERID_LocalAppDataLow)],
        "system": [
            folder(&FOLDERID_Windows), folder(&FOLDERID_ProgramFiles), folder(&FOLDERID_ProgramFilesX64),
            folder(&FOLDERID_ProgramFilesX86), folder(&FOLDERID_ProgramData),
        ],
        "desktop": folder(&FOLDERID_Desktop),
        "documents": folder(&FOLDERID_Documents),
        "downloads": folder(&FOLDERID_Downloads),
        "names": [name(ComputerNameNetBIOS), name(ComputerNameDnsHostname), name(ComputerNameDnsFullyQualified)],
        "drives": drives(),
    })
}
