//! What keeps the commands of a conversation out of the places the person blocked (PCU-I12), while the person's own programs
//! use them as before: a command is started by `shell` with a token that is marked, and `close` gives a blocked place
//! permissions that let every token in but a marked one. Neither needs an administrator.
use crate::disk::{done, handle_of, id as disk_id, long};
use serde::Deserialize;
use serde_json::{json, Value};
use std::fs::File;
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::os::windows::io::FromRawHandle;
use std::path::{Path, PathBuf};
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Condvar, Mutex};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::Security::Authorization::*;
use windows_sys::Win32::Security::*;
use windows_sys::Win32::Storage::FileSystem::*;
use windows_sys::Win32::System::Console::{GetStdHandle, STD_ERROR_HANDLE, STD_INPUT_HANDLE, STD_OUTPUT_HANDLE};
use windows_sys::Win32::System::JobObjects::*;
use windows_sys::Win32::System::Threading::*;
use windows_sys::Win32::System::WindowsProgramming::DRIVE_REMOTE;

mod line;
mod sddl;

fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain([0]).collect()
}

unsafe fn text(p: *const u16) -> String {
    let len = (0..).take_while(|i| *p.add(*i) != 0).count();
    String::from_utf16_lossy(std::slice::from_raw_parts(p, len))
}

struct Owned(HANDLE);
impl Drop for Owned {
    fn drop(&mut self) {
        unsafe { CloseHandle(self.0) };
    }
}

/// A block the system gave, to be given back.
struct Local(*mut core::ffi::c_void);
impl Drop for Local {
    fn drop(&mut self) {
        unsafe { LocalFree(self.0) };
    }
}

fn token() -> io::Result<Owned> {
    let mut t = null_mut();
    done(unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_ALL_ACCESS, &mut t) })?;
    Ok(Owned(t))
}

/// Rights that go past every permission. A person's own token has none of them; the app's may, where it runs as an administrator.
const PAST_PERMISSIONS: [&str; 5] = ["SeBackupPrivilege", "SeRestorePrivilege", "SeTakeOwnershipPrivilege", "SeDebugPrivilege", "SeTcbPrivilege"];

/// This program's token without the group LOCAL: nothing else of it is taken, so that saved passwords, certificates and the
/// network are there as before.
fn marked() -> io::Result<Owned> {
    let me = token()?;
    let mut sid = null_mut();
    done(unsafe { ConvertStringSidToSidW(wide("S-1-2-0").as_ptr(), &mut sid) })?;
    let sid = Local(sid);
    let off = [SID_AND_ATTRIBUTES { Sid: sid.0, Attributes: 0 }];
    let rights: Vec<LUID_AND_ATTRIBUTES> = PAST_PERMISSIONS
        .iter()
        .filter_map(|n| {
            let mut luid = LUID { LowPart: 0, HighPart: 0 };
            let known = unsafe { LookupPrivilegeValueW(null(), wide(n).as_ptr(), &mut luid) } != 0;
            known.then_some(LUID_AND_ATTRIBUTES { Luid: luid, Attributes: 0 })
        })
        .collect();
    let mut out = null_mut();
    done(unsafe { CreateRestrictedToken(me.0, 0, 1, off.as_ptr(), rights.len() as u32, rights.as_ptr(), 0, null(), &mut out) })?;
    let out = Owned(out);
    // A sign-in without the group at all leaves nothing to take: such a token would pass for the person's.
    let mut as_thread = null_mut();
    done(unsafe { DuplicateToken(out.0, SecurityIdentification, &mut as_thread) })?;
    let as_thread = Owned(as_thread);
    for other in ["S-1-2-0", "S-1-5-2", "S-1-5-3", "S-1-5-6"] {
        let mut sid = null_mut();
        done(unsafe { ConvertStringSidToSidW(wide(other).as_ptr(), &mut sid) })?;
        let sid = Local(sid);
        let mut has = 0;
        done(unsafe { CheckTokenMembership(as_thread.0, sid.0, &mut has) })?;
        if has != 0 {
            return Err(io::Error::other("the token of this sign-in cannot be told from the person's"));
        }
    }
    Ok(out)
}

/// Ends the process when the handle this gives is closed, which Windows does however this program ends. What the process starts is
/// not bound: a program the command left running goes on after it.
fn bound(process: HANDLE) -> io::Result<Owned> {
    let job = unsafe { CreateJobObjectW(null(), null()) };
    if job.is_null() {
        return Err(io::Error::last_os_error());
    }
    let job = Owned(job);
    let mut limits: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = unsafe { std::mem::zeroed() };
    limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK;
    let size = std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32;
    done(unsafe { SetInformationJobObject(job.0, JobObjectExtendedLimitInformation, (&raw const limits).cast(), size) })?;
    done(unsafe { AssignProcessToJobObject(job.0, process) })?;
    Ok(job)
}

/// `quring-hold shell <program> <arguments…>`: runs it with the marked token, on this program's own input, output and folder,
/// and gives its exit code. What it starts has the same token.
pub fn shell(args: &[String]) -> Result<i32, String> {
    let program = args.first().ok_or("no program")?;
    let start = || -> io::Result<i32> {
        let token = marked()?;
        let mut si: STARTUPINFOW = unsafe { std::mem::zeroed() };
        si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
        si.dwFlags = STARTF_USESTDHANDLES;
        let std = |which| -> io::Result<HANDLE> {
            let h = unsafe { GetStdHandle(which) };
            done(unsafe { SetHandleInformation(h, HANDLE_FLAG_INHERIT, HANDLE_FLAG_INHERIT) })?;
            Ok(h)
        };
        (si.hStdInput, si.hStdOutput, si.hStdError) = (std(STD_INPUT_HANDLE)?, std(STD_OUTPUT_HANDLE)?, std(STD_ERROR_HANDLE)?);
        let mut pi: PROCESS_INFORMATION = unsafe { std::mem::zeroed() };
        let mut line = wide(&line::of(args));
        done(unsafe { CreateProcessAsUserW(token.0, wide(program).as_ptr(), line.as_mut_ptr(), null(), null(), 1, 0, null(), null(), &si, &mut pi) })?;
        let (process, _thread) = (Owned(pi.hProcess), Owned(pi.hThread));
        // One that could not be bound runs all the same: only an app that is killed would leave it running.
        let _bound = bound(process.0);
        unsafe { WaitForSingleObject(process.0, INFINITE) };
        let mut code = 0;
        done(unsafe { GetExitCodeProcess(process.0, &mut code) })?;
        Ok(code as i32)
    };
    start().map_err(|e| e.to_string())
}

fn me() -> io::Result<String> {
    let t = token()?;
    let mut buffer = vec![0u64; 32];
    let mut n = 0;
    done(unsafe { GetTokenInformation(t.0, TokenUser, buffer.as_mut_ptr().cast(), (buffer.len() * 8) as u32, &mut n) })?;
    let user = unsafe { &*buffer.as_ptr().cast::<TOKEN_USER>() };
    let mut s = null_mut();
    done(unsafe { ConvertSidToStringSidW(user.User.Sid, &mut s) })?;
    let s = Local(s.cast());
    Ok(unsafe { text(s.0.cast()) })
}

fn failed(code: u32) -> io::Result<()> {
    if code == ERROR_SUCCESS { Ok(()) } else { Err(io::Error::from_raw_os_error(code as i32)) }
}

fn spelled(sd: PSECURITY_DESCRIPTOR) -> io::Result<String> {
    let mut s = null_mut();
    done(unsafe { ConvertSecurityDescriptorToStringSecurityDescriptorW(sd, SDDL_REVISION_1, DACL_SECURITY_INFORMATION, &mut s, null_mut()) })?;
    let s = Local(s.cast());
    Ok(unsafe { text(s.0.cast()) })
}

fn descriptor(sddl: &str) -> io::Result<Local> {
    let mut sd = null_mut();
    done(unsafe { ConvertStringSecurityDescriptorToSecurityDescriptorW(wide(sddl).as_ptr(), SDDL_REVISION_1, &mut sd, null_mut()) })?;
    Ok(Local(sd))
}

fn list_of(path: &Path) -> io::Result<String> {
    let at = wide(&long(&path.to_string_lossy()));
    let mut sd = null_mut();
    failed(unsafe { GetNamedSecurityInfoW(at.as_ptr(), SE_FILE_OBJECT, DACL_SECURITY_INFORMATION, null_mut(), null_mut(), null_mut(), null_mut(), &mut sd) })?;
    spelled(Local(sd).0)
}

/// Gives it this list, and what is under it what that passes on.
fn give(path: &Path, sddl: &str, cut_off: bool) -> io::Result<()> {
    let sd = descriptor(sddl)?;
    let (mut there, mut list, mut by_default) = (0, null_mut(), 0);
    done(unsafe { GetSecurityDescriptorDacl(sd.0, &mut there, &mut list, &mut by_default) })?;
    let what = DACL_SECURITY_INFORMATION | if cut_off { PROTECTED_DACL_SECURITY_INFORMATION } else { UNPROTECTED_DACL_SECURITY_INFORMATION };
    let at = wide(&long(&path.to_string_lossy()));
    failed(unsafe { SetNamedSecurityInfoW(at.as_ptr(), SE_FILE_OBJECT, what, null_mut(), null_mut(), list, null()) })
}

struct Rules {
    me: String,
    c: sddl::Conditions,
}

impl Rules {
    fn new() -> Result<Rules, String> {
        let me = me().map_err(|e| e.to_string())?;
        let spelled = descriptor(&sddl::sample(&me)).and_then(|d| spelled(d.0)).map_err(|e| e.to_string())?;
        let c = sddl::Conditions::of(&spelled).ok_or("the conditions were not read back")?;
        Ok(Rules { me, c })
    }

    fn closed(&self, list: &str) -> bool {
        sddl::closed(list, &self.me, &self.c)
    }

    /// Whether nothing is left to do. `all`: closed by its own list, and not by what a closed folder above it passes on, which goes
    /// when that one is opened.
    fn settled(&self, list: &str, all: bool) -> bool {
        self.closed(list) && (!all || sddl::cut_off(list))
    }

    /// Closes one, and says whether it is closed now.
    fn close(&self, path: &Path, folder: bool, all: bool) -> io::Result<bool> {
        let was = list_of(path)?;
        if self.settled(&was, all) {
            return Ok(true);
        }
        let Some(now) = sddl::close(&was, &self.me, &self.c, folder, all) else { return Ok(false) };
        give(path, &now, now.starts_with("D:P"))?;
        Ok(self.settled(&list_of(path)?, all))
    }

    fn open(&self, path: &Path) -> io::Result<()> {
        let now = list_of(path)?;
        if !sddl::ours(&now, &self.me, &self.c) {
            return Ok(());
        }
        let Some((list, cut_off)) = sddl::open(&now, &self.me, &self.c) else { return Ok(()) };
        give(path, &list, cut_off)
    }
}

/// Every file and folder under `root`, each before what is in it. A link is left out, with where it leads. Folders are taken by several
/// threads: most of the time goes to waiting for the disk. `each` gives whether to go into the folder.
fn walk(root: &Path, each: &(dyn Fn(&Path, bool) -> bool + Sync), unread: &AtomicU64) {
    let queue = (Mutex::new((vec![root.to_path_buf()], 0usize)), Condvar::new());
    let work = || loop {
        let folder: PathBuf = {
            let mut q = queue.0.lock().unwrap();
            loop {
                if let Some(f) = q.0.pop() {
                    q.1 += 1;
                    break f;
                }
                if q.1 == 0 {
                    queue.1.notify_all();
                    return;
                }
                q = queue.1.wait(q).unwrap();
            }
        };
        let mut found = Vec::new();
        match std::fs::read_dir(long(&folder.to_string_lossy())) {
            Ok(inside) => {
                for e in inside {
                    let Some((e, kind)) = e.ok().and_then(|e| e.file_type().ok().map(|k| (e, k))) else {
                        unread.fetch_add(1, Ordering::Relaxed);
                        continue;
                    };
                    let at = folder.join(e.file_name());
                    if !kind.is_symlink() && each(&at, kind.is_dir()) && kind.is_dir() {
                        found.push(at);
                    }
                }
            }
            Err(_) => {
                unread.fetch_add(1, Ordering::Relaxed);
            }
        }
        let mut q = queue.0.lock().unwrap();
        q.0.extend(found);
        q.1 -= 1;
        queue.1.notify_all();
    };
    let threads = std::thread::available_parallelism().map_or(2, |n| n.get()).clamp(2, 8);
    std::thread::scope(|s| {
        for _ in 0..threads {
            s.spawn(work);
        }
    });
}

/// Of a disk whose files bear permissions.
const FILE_PERSISTENT_ACLS: u32 = 0x8;

/// Why the system cannot keep a place on this disk.
fn no_permissions(path: &str) -> Option<&'static str> {
    let mut root = [0u16; 1024];
    if unsafe { GetVolumePathNameW(wide(&long(path)).as_ptr(), root.as_mut_ptr(), root.len() as u32) } == 0 {
        return Some("disk");
    }
    let root = wide(unsafe { text(root.as_ptr()) }.trim_start_matches(r"\\?\"));
    if path.starts_with(r"\\") && !path.starts_with(r"\\?\") || unsafe { GetDriveTypeW(root.as_ptr()) } == DRIVE_REMOTE {
        return Some("network");
    }
    let mut flags = 0;
    let read = unsafe { GetVolumeInformationW(root.as_ptr(), null_mut(), 0, null_mut(), null_mut(), &mut flags, null_mut(), 0) } != 0;
    (!read || flags & FILE_PERSISTENT_ACLS == 0).then_some("disk")
}

/// Where the folder of this identity (`disk::id`) stands now, on the disk `path` is on: one that was given another name.
fn now_at(path: &str, id: &str) -> Option<String> {
    let (_, file) = id.split_once(':')?;
    if file.len() != 32 {
        return None;
    }
    let mut which: FILE_ID_DESCRIPTOR = unsafe { std::mem::zeroed() };
    which.dwSize = std::mem::size_of::<FILE_ID_DESCRIPTOR>() as u32;
    which.Type = ExtendedFileIdType;
    let mut bytes = [0u8; 16];
    for (i, b) in bytes.iter_mut().enumerate() {
        *b = u8::from_str_radix(file.get(i * 2..i * 2 + 2)?, 16).ok()?;
    }
    which.Anonymous.ExtendedFileId = FILE_ID_128 { Identifier: bytes };
    let share = FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE;
    let root = std::fs::OpenOptions::new().access_mode(FILE_READ_ATTRIBUTES).share_mode(share).custom_flags(FILE_FLAG_BACKUP_SEMANTICS).open(path.get(..3)?).ok()?;
    let h = unsafe { OpenFileById(handle_of(&root), &which, FILE_READ_ATTRIBUTES, share, null(), FILE_FLAG_BACKUP_SEMANTICS) };
    if h == INVALID_HANDLE_VALUE {
        return None;
    }
    let found = unsafe { File::from_raw_handle(h.cast()) };
    // The number of another disk's file.
    if disk_id(&found).ok()??.as_str() != id {
        return None;
    }
    let mut at = vec![0u16; 32_768];
    let n = unsafe { GetFinalPathNameByHandleW(handle_of(&found), at.as_mut_ptr(), at.len() as u32, 0) } as usize;
    let at = String::from_utf16_lossy(at.get(..n).filter(|_| n > 0)?);
    Some(at.strip_prefix(r"\\?\").unwrap_or(&at).into())
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Place {
    path: String,
    id: Option<String>,
}

impl Place {
    /// What stands at its path, and the folder itself where that is elsewhere by now.
    fn stands(&self) -> Vec<String> {
        let moved = self.id.as_deref().and_then(|id| now_at(&self.path, id)).filter(|at| at.to_uppercase() != self.path.to_uppercase());
        let there = moved.is_none() || std::fs::symlink_metadata(long(&self.path)).is_ok();
        there.then(|| self.path.clone()).into_iter().chain(moved).collect()
    }
}

fn close_one(rules: &Rules, path: &str) -> Value {
    let told = |why: &str, was: Option<String>| json!({ "path": path, "why": why, "was": was });
    let at = Path::new(path);
    let folder = match std::fs::symlink_metadata(long(path)) {
        Ok(m) if m.file_type().is_symlink() => return told("link", None),
        Ok(m) => m.is_dir(),
        Err(e) if e.kind() == io::ErrorKind::NotFound => return told("gone", None),
        Err(_) => return told("denied", None),
    };
    if let Some(why) = no_permissions(path) {
        return told(why, None);
    }
    // Of one that is closed from above only: without what is ours, so that it takes from above again.
    let before = list_of(at).ok().filter(|l| !rules.settled(l, true)).map(|l| match sddl::open(&l, &rules.me, &rules.c) {
        Some((list, _)) if rules.closed(&l) => list,
        _ => l,
    });
    if !matches!(rules.close(at, folder, true), Ok(true)) {
        return told("denied", before);
    }
    let left = AtomicU64::new(0);
    if folder {
        walk(at, &|p, folder| {
            match rules.close(p, folder, false) {
                Ok(true) => {}
                // Deleted meanwhile, as a program's own passing files are.
                Err(e) if e.kind() == io::ErrorKind::NotFound => {}
                _ => {
                    left.fetch_add(1, Ordering::Relaxed);
                }
            }
            true
        }, &left);
    }
    let left = left.into_inner();
    json!({ "path": path, "why": if left == 0 { Value::Null } else { "denied".into() }, "was": before, "left": left })
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Places {
    places: Vec<Place>,
}

fn input<T: serde::de::DeserializeOwned>() -> Result<T, String> {
    serde_json::from_reader(io::stdin()).map_err(|e| e.to_string())
}

fn answered(v: Result<Value, String>) -> Value {
    v.unwrap_or_else(|e| json!({ "ok": false, "error": e }))
}

/// Closes each place with all in it, or finds it closed. `why` is null for one that is closed whole; `was` is the list a
/// place had when it was closed just now.
pub fn close() -> Value {
    answered((|| {
        let places: Places = input()?;
        marked().map_err(|e| e.to_string())?;
        let rules = Rules::new()?;
        Ok(json!({ "ok": true, "places": places.places.iter().flat_map(Place::stands).map(|p| close_one(&rules, &p)).collect::<Vec<_>>() }))
    })())
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Opened {
    place: Place,
    /// The list it had before it was closed. Null: it is not known any more, and what it inherited stays as its own.
    was: Option<String>,
    /// Places in it that stay closed.
    keep: Vec<String>,
}

/// Takes back what `close` did.
pub fn open() -> Value {
    answered((|| {
        let o: Opened = input()?;
        let rules = Rules::new()?;
        let left = AtomicU64::new(0);
        for path in o.place.stands() {
            open_one(&rules, &path, o.was.as_deref(), &o.keep, &left).map_err(|e| e.to_string())?;
        }
        Ok(json!({ "ok": true, "left": left.into_inner() }))
    })())
}

fn open_one(rules: &Rules, path: &str, was: Option<&str>, keep: &[String], left: &AtomicU64) -> io::Result<()> {
    let at = Path::new(path);
    let folder = match std::fs::symlink_metadata(long(path)) {
        Ok(m) if m.file_type().is_symlink() => return Ok(()),
        Ok(m) => m.is_dir(),
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(e),
    };
    // Only where our entries stand: a list the person changed since is theirs.
    let ours = sddl::ours(&list_of(at)?, &rules.me, &rules.c);
    match was.filter(|_| ours).and_then(|w| sddl::open(w, &rules.me, &rules.c)) {
        Some((list, cut_off)) => give(at, &list, cut_off)?,
        None => rules.open(at)?,
    }
    if folder {
        walk(at, &|p, _| {
            if keep.iter().any(|k| k.to_uppercase() == p.to_string_lossy().to_uppercase()) {
                return false;
            }
            if rules.open(p).is_err() {
                left.fetch_add(1, Ordering::Relaxed);
            }
            true
        }, left);
    }
    Ok(())
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Reached {
    path: String,
}

/// Whether a marked token opens the file for reading, by whatever name it is given, and which file that is.
pub fn reach() -> Value {
    answered((|| {
        let r: Reached = input()?;
        let token = marked().map_err(|e| e.to_string())?;
        let tried = || -> io::Result<Option<String>> {
            done(unsafe { ImpersonateLoggedOnUser(token.0) })?;
            let file: io::Result<File> = std::fs::OpenOptions::new()
                .read(true)
                .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE)
                .open(long(&r.path));
            done(unsafe { RevertToSelf() })?;
            let file = file?;
            let mut i: BY_HANDLE_FILE_INFORMATION = unsafe { std::mem::zeroed() };
            done(unsafe { GetFileInformationByHandle(handle_of(&file), &mut i) })?;
            Ok(Some(((i.nFileIndexHigh as u64) << 32 | i.nFileIndexLow as u64).to_string()))
        };
        Ok(json!({ "ok": true, "file": tried().unwrap_or(None) }))
    })())
}
