//! Which place of the disk a window shows, as far as Windows tells it, and whether that place is closed (docs/spec/pc_use.md PCU-I13).
//! The app judges the paths; here they are only found. What a window does not tell is not guessed.

use super::super::plan::{answer_to, paths_in, paths_of, Judged};
use std::{
    cell::{Cell, RefCell},
    collections::HashMap,
    ffi::c_void,
    io::Write,
    sync::{mpsc::Receiver, Mutex, OnceLock},
    time::{Duration, Instant},
};
use windows::{
    core::{Interface, PWSTR},
    Win32::{
        System::{
            Com::{
                CoCreateInstance, CoInitializeEx, CoTaskMemFree, CreateBindCtx, GetRunningObjectTable, IDispatch, IPersist, IServiceProvider, CLSCTX_ALL, COINIT_APARTMENTTHREADED,
            },
            Variant::VARIANT,
        },
        UI::Shell::{
            FOLDERID_Desktop, FOLDERID_Documents, FOLDERID_Downloads, FOLDERID_Music, FOLDERID_Pictures, FOLDERID_Videos, IFolderView, IPersistFolder2, IShellBrowser, IShellItem,
            IShellItemArray, IShellWindows, IWebBrowserApp, SHGetKnownFolderItem, SHGetNameFromIDList, SID_STopLevelBrowser, ShellWindows, KF_FLAG_DONT_VERIFY,
            SIGDN, SIGDN_DESKTOPABSOLUTEPARSING, SIGDN_FILESYSPATH, SIGDN_NORMALDISPLAY, SVGIO_ALLVIEW,
        },
    },
};
use windows_sys::Win32::{
    Foundation::{CloseHandle, HANDLE, HWND, LPARAM, UNICODE_STRING},
    System::Threading::{OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION},
    UI::WindowsAndMessaging::{EnumChildWindows, GetClassNameW, SendMessageTimeoutW, SMTO_ABORTIFHUNG, WM_GETTEXT},
};

/// Files looked at in a folder that has no place of its own, such as what a search found. One that lists more is taken for closed.
const MOST_ITEMS: i32 = 300;
const ANSWER: Duration = Duration::from_secs(5);
/// A window is judged once for the letters of one breath.
const FRESH: Duration = Duration::from_millis(250);

static ANSWERS: OnceLock<Mutex<Receiver<Judged>>> = OnceLock::new();

thread_local! {
    static JUDGED: RefCell<HashMap<String, bool>> = RefCell::new(HashMap::new());
    static ASKED: Cell<u32> = const { Cell::new(0) };
    static LAST: RefCell<Option<(usize, String, Instant)>> = const { RefCell::new(None) };
}

/// Where the app's answers come in. Without it nothing is asked and no place is closed.
pub fn listen(answers: Receiver<Judged>) {
    let _ = ANSWERS.set(Mutex::new(answers));
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
    }
}

pub fn on() -> bool {
    ANSWERS.get().is_some()
}

/// Whether one of the paths is in a closed place. An app that does not answer has not said that it is open.
pub fn closed(paths: &[String]) -> Result<bool, &'static str> {
    let Some(answers) = ANSWERS.get() else { return Ok(false) };
    JUDGED.with_borrow_mut(|known| {
        let mut new: Vec<&String> = paths.iter().filter(|p| !known.contains_key(*p)).collect();
        new.sort();
        new.dedup();
        if !new.is_empty() {
            let no = ASKED.get() + 1;
            ASKED.set(no);
            let mut out = std::io::stdout().lock();
            writeln!(out, "{}", serde_json::json!({ "ask": new, "no": no })).and_then(|()| out.flush()).map_err(|_| "places_unread")?;
            let said = answers.lock().ok().and_then(|a| answer_to(no, &a, ANSWER)).filter(|s| s.len() == new.len()).ok_or("places_unread")?;
            let new: Vec<String> = new.into_iter().cloned().collect();
            known.extend(new.into_iter().zip(said));
        }
        Ok(paths.iter().any(|p| known[p]))
    })
}

/// What is asked of one window.
pub struct Asked<'a> {
    pub handle: HWND,
    pub process: u32,
    pub program: &'a str,
    pub titles: [&'a str; 2],
}

/// What a window of the file explorer shows.
enum Shown {
    Folders(Vec<String>),
    /// More files than are looked at.
    TooMany,
    /// It did not say.
    Unsaid,
}

/// What the PC tells of all windows at one moment.
pub struct Now {
    folders: Vec<(usize, Shown)>,
    documents: Vec<String>,
}

impl Now {
    pub fn read() -> Now {
        Now { folders: folders().unwrap_or_default(), documents: documents().unwrap_or_default() }
    }

    pub fn closed(&self, w: &Asked) -> Result<bool, &'static str> {
        let mut paths: Vec<String> = w.titles.iter().flat_map(|t| paths_in(t, false)).collect();
        for (_, shown) in self.folders.iter().filter(|(at, _)| *at == w.handle as usize) {
            match shown {
                Shown::Folders(of) => paths.extend(of.iter().cloned()),
                // Closed and not unread: one that is unread stops the looks at every other window too.
                Shown::TooMany => return Ok(true),
                Shown::Unsaid => return Err("places_unread"),
            }
        }
        paths.extend(address(w.handle));
        if !w.program.eq_ignore_ascii_case("explorer.exe") {
            paths.extend(paths_of(&command(w.process)));
        }
        let title = w.titles[0].to_lowercase();
        let office = ["excel.exe", "winword.exe", "powerpnt.exe", "visio.exe"].iter().any(|p| w.program.eq_ignore_ascii_case(p));
        paths.extend(self.documents.iter().filter(|d| names(&title, d, office)).cloned());
        closed(&paths)
    }
}

/// As {@link Now::closed} for one window, which was judged a moment ago when it is asked for each few letters.
pub fn closed_now(w: &Asked) -> Result<bool, &'static str> {
    if !on() {
        return Ok(false);
    }
    let same = LAST.with_borrow(|l| l.as_ref().is_some_and(|(at, title, when)| *at == w.handle as usize && title == w.titles[0] && when.elapsed() < FRESH));
    if same {
        return Ok(false);
    }
    let shut = Now::read().closed(w)?;
    if !shut {
        LAST.set(Some((w.handle as usize, w.titles[0].to_owned(), Instant::now())));
    }
    Ok(shut)
}

/// Whether a title speaks of an open document. Office leaves the ending out where the person's Windows hides it.
fn names(title: &str, document: &str, office: bool) -> bool {
    let name = document.rsplit('\\').next().unwrap_or_default().to_lowercase();
    let stem = name.rsplit_once('.').map_or(name.as_str(), |(s, _)| s);
    !name.is_empty() && title.contains(&name) || office && !stem.is_empty() && title.contains(stem)
}

fn told(text: PWSTR) -> Option<String> {
    let s = unsafe { text.to_string() }.ok();
    unsafe { CoTaskMemFree(Some(text.0 as *const c_void)) };
    s
}

fn called(item: &IShellItem, how: SIGDN) -> Option<String> {
    unsafe { item.GetDisplayName(how) }.ok().and_then(told)
}

fn on_disk(path: &str) -> bool {
    let b = path.as_bytes();
    b.len() > 2 && b[0].is_ascii_alphabetic() && b[1] == b':' && b[2] == b'\\' || path.starts_with("\\\\")
}

/// Every window of the file explorer, one for each of its tabs, and what it shows.
fn folders() -> windows::core::Result<Vec<(usize, Shown)>> {
    let all: IShellWindows = unsafe { CoCreateInstance(&ShellWindows, None, CLSCTX_ALL) }?;
    let mut out = Vec::new();
    for i in 0..unsafe { all.Count() }? {
        let Ok(one) = (unsafe { all.Item(&VARIANT::from(i)) }) else { continue };
        let Ok(handle) = one.cast::<IWebBrowserApp>().and_then(|w| unsafe { w.HWND() }) else { continue };
        out.push((handle.0 as usize, folder(&one).unwrap_or(Shown::Unsaid)));
    }
    Ok(out)
}

fn folder(window: &IDispatch) -> windows::core::Result<Shown> {
    unsafe {
        let browser: IShellBrowser = window.cast::<IServiceProvider>()?.QueryService(&SID_STopLevelBrowser)?;
        let view: IFolderView = browser.QueryActiveShellView()?.cast()?;
        let at: IPersistFolder2 = view.GetFolder()?;
        let _: IPersist = at.cast()?;
        let list = at.GetCurFolder()?;
        let name = SHGetNameFromIDList(list, SIGDN_DESKTOPABSOLUTEPARSING);
        CoTaskMemFree(Some(list as *const c_void));
        let name = told(name?).unwrap_or_default();
        if on_disk(&name) {
            return Ok(Shown::Folders(vec![name]));
        }
        // "Home", a library or a search shows files of many folders. The folder a file is in counts: that a closed folder is there is no secret.
        let mut paths = paths_in(&name, false);
        let count = view.ItemCount(SVGIO_ALLVIEW).unwrap_or(0);
        if count > MOST_ITEMS {
            return Ok(Shown::TooMany);
        }
        if count > 0 {
            if let Ok(items) = view.Items::<IShellItemArray>(SVGIO_ALLVIEW) {
                for i in 0..items.GetCount().unwrap_or(0) {
                    let path = items.GetItemAt(i).ok().and_then(|item| called(&item, SIGDN_FILESYSPATH));
                    paths.extend(path.as_deref().and_then(|p| p.rsplit_once('\\')).map(|(up, _)| format!("{up}\\")).filter(|p| on_disk(p)));
                }
            }
        }
        paths.sort();
        paths.dedup();
        Ok(Shown::Folders(paths))
    }
}

/// The files that programs tell Windows they have open, as Word, Excel and PowerPoint do.
fn documents() -> windows::core::Result<Vec<String>> {
    let mut out = Vec::new();
    unsafe {
        let with = CreateBindCtx(0)?;
        let each = GetRunningObjectTable(0)?.EnumRunning()?;
        let mut one = [None];
        while each.Next(&mut one, None).is_ok() {
            let Some(m) = one[0].take() else { break };
            let name = m.GetDisplayName(&with, None).ok().and_then(told).unwrap_or_default();
            if on_disk(&name) {
                out.push(name);
            }
        }
    }
    Ok(out)
}

fn class(w: HWND) -> String {
    let mut name = [0u16; 64];
    let long = unsafe { GetClassNameW(w, name.as_mut_ptr(), name.len() as i32) };
    String::from_utf16_lossy(&name[..long.max(0) as usize])
}

/// Windows' own overviews of the open windows, with a small picture of each.
pub fn overview(w: HWND) -> bool {
    ["MultitaskingViewFrame", "XamlExplorerHostIslandWindow", "TaskListThumbnailWnd"].contains(&class(w).as_str())
}

/// The address a window of opening or saving a file stands at: its bar says it to those who cannot see.
fn address(w: HWND) -> Vec<String> {
    unsafe extern "system" fn each(w: HWND, to: LPARAM) -> i32 {
        if class(w) == "Breadcrumb Parent" {
            (*(to as *mut Vec<HWND>)).push(w);
        }
        1
    }
    unsafe extern "system" fn all(w: HWND, to: LPARAM) -> i32 {
        (*(to as *mut Vec<HWND>)).push(w);
        1
    }
    let mut bars: Vec<HWND> = Vec::new();
    unsafe { EnumChildWindows(w, Some(each), (&raw mut bars) as LPARAM) };
    let mut out = Vec::new();
    for bar in bars {
        let mut inside: Vec<HWND> = Vec::new();
        unsafe { EnumChildWindows(bar, Some(all), (&raw mut inside) as LPARAM) };
        for part in inside {
            let mut text = [0u16; 1024];
            let mut long = 0usize;
            unsafe { SendMessageTimeoutW(part, WM_GETTEXT, text.len(), text.as_mut_ptr() as isize, SMTO_ABORTIFHUNG, 300, &mut long) };
            let text = String::from_utf16_lossy(&text[..long.min(text.len())]);
            let paths = paths_in(&text, false);
            // "Address: Documents" names no path; Windows' own folders are known by that name.
            let own = if paths.is_empty() { text.split_once(": ").map(|(_, name)| known(name)) } else { None };
            out.extend(paths);
            out.extend(own.into_iter().flatten());
        }
    }
    out
}

fn known(name: &str) -> Vec<String> {
    [FOLDERID_Desktop, FOLDERID_Documents, FOLDERID_Downloads, FOLDERID_Pictures, FOLDERID_Music, FOLDERID_Videos]
        .iter()
        .filter_map(|id| unsafe { SHGetKnownFolderItem::<IShellItem>(id, KF_FLAG_DONT_VERIFY, None) }.ok())
        .filter(|item| called(item, SIGDN_NORMALDISPLAY).is_some_and(|n| n == name))
        .filter_map(|item| called(&item, SIGDN_FILESYSPATH))
        .collect()
}

#[link(name = "ntdll")]
extern "system" {
    fn NtQueryInformationProcess(process: HANDLE, what: i32, to: *mut c_void, size: u32, needed: *mut u32) -> i32;
}

/// What a program was started with: a file that was opened by a double-click stands there.
fn command(process: u32) -> String {
    const COMMAND_LINE: i32 = 60;
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, process);
        if handle.is_null() {
            return String::new();
        }
        // Of u64: it begins with a pointer.
        let mut room = vec![0u64; 9000];
        let mut needed = 0;
        let ok = NtQueryInformationProcess(handle, COMMAND_LINE, room.as_mut_ptr().cast(), (room.len() * 8) as u32, &mut needed) >= 0;
        CloseHandle(handle);
        let s = &*room.as_ptr().cast::<UNICODE_STRING>();
        if !ok || s.Buffer.is_null() {
            return String::new();
        }
        String::from_utf16_lossy(std::slice::from_raw_parts(s.Buffer, s.Length as usize / 2))
    }
}
