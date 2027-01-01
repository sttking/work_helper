//! The part that touches Windows: which windows there are, the picture, and the input. Everything this program sends carries `MINE`;
//! whatever does not is the person's.

#[path = "places.rs"]
pub mod places;

use super::plan::{for_windows, keys, paths_in, seen, Area, Key, Pixels, Policy, Rect, Request, Step, WIN};
use serde_json::{json, Value};
use std::{
    mem::{size_of, zeroed},
    ptr::{null, null_mut},
    sync::atomic::{AtomicBool, AtomicI32, Ordering::SeqCst},
    thread::sleep,
    time::{Duration, Instant},
};
use windows_sys::Win32::{
    Foundation::{CloseHandle, HANDLE, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM},
    Graphics::{
        Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED, DWMWA_EXTENDED_FRAME_BOUNDS},
        Gdi::{
            BitBlt, CreateCompatibleBitmap, CreateCompatibleDC, DeleteDC, DeleteObject, EnumDisplayMonitors, GetDC, GetDIBits, GetMonitorInfoW, MonitorFromWindow, ReleaseDC,
            SelectObject, BITMAPINFO, BITMAPINFOHEADER, CAPTUREBLT, DIB_RGB_COLORS, HDC, HMONITOR, MONITORINFO, MONITOR_DEFAULTTOPRIMARY, SRCCOPY,
        },
    },
    Security::{GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TokenIntegrityLevel, TOKEN_MANDATORY_LABEL, TOKEN_QUERY},
    Storage::Xps::PrintWindow,
    System::{
        LibraryLoader::GetModuleHandleW,
        StationsAndDesktops::{CloseDesktop, OpenInputDesktop, DESKTOP_SWITCHDESKTOP},
        SystemInformation::GetTickCount,
        Threading::{GetCurrentProcess, OpenProcess, OpenProcessToken, QueryFullProcessImageNameW, PROCESS_QUERY_LIMITED_INFORMATION},
    },
    UI::{
        HiDpi::{SetProcessDpiAwarenessContext, DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2},
        Input::KeyboardAndMouse::*,
        WindowsAndMessaging::*,
    },
};

const MINE: usize = 0x5150_4831;
/// The person's hands are off when nothing came from them for so long; it is waited for no longer than `PATIENCE`.
const QUIET_MS: u32 = 800;
const PATIENCE: Duration = Duration::from_secs(10);
/// A knock on the desk moves the mouse a little.
const JITTER: i32 = 3;
/// Letters sent between two looks at the person and at the window in front.
const AT_ONCE: usize = 16;
const SETTLE_MS: u64 = 350;
const MOST_WINDOWS: usize = 60;
const SHOWS_ALL: u32 = 2; // PW_RENDERFULLCONTENT

static ASKED: AtomicBool = AtomicBool::new(false);
static TOUCHED: AtomicBool = AtomicBool::new(false);
static LISTENS: AtomicBool = AtomicBool::new(false);
static AT_X: AtomicI32 = AtomicI32::new(0);
static AT_Y: AtomicI32 = AtomicI32::new(0);

pub fn stop() {
    ASKED.store(true, SeqCst);
}

type Done<T> = Result<T, &'static str>;

fn over() -> Done<()> {
    match (ASKED.load(SeqCst), TOUCHED.load(SeqCst)) {
        (true, _) => Err("asked"),
        (_, true) => Err("person"),
        _ => Ok(()),
    }
}

fn rest(ms: u64) -> Done<()> {
    let since = Instant::now();
    loop {
        over()?;
        let left = Duration::from_millis(ms).saturating_sub(since.elapsed());
        if left.is_zero() {
            return Ok(());
        }
        sleep(left.min(Duration::from_millis(10)));
    }
}

unsafe extern "system" fn mouse(code: i32, what: WPARAM, about: LPARAM) -> LRESULT {
    if code >= 0 {
        let e = &*(about as *const MSLLHOOKSTRUCT);
        if what == WM_MOUSEMOVE as usize {
            if e.dwExtraInfo == MINE {
                AT_X.store(e.pt.x, SeqCst);
                AT_Y.store(e.pt.y, SeqCst);
            } else if (e.pt.x - AT_X.load(SeqCst)).abs() > JITTER || (e.pt.y - AT_Y.load(SeqCst)).abs() > JITTER {
                TOUCHED.store(true, SeqCst);
            }
        } else if e.dwExtraInfo != MINE {
            TOUCHED.store(true, SeqCst);
        }
    }
    CallNextHookEx(null_mut(), code, what, about)
}

unsafe extern "system" fn keyboard(code: i32, what: WPARAM, about: LPARAM) -> LRESULT {
    if code >= 0 && (*(about as *const KBDLLHOOKSTRUCT)).dwExtraInfo != MINE {
        TOUCHED.store(true, SeqCst);
    }
    CallNextHookEx(null_mut(), code, what, about)
}

/// Without both ears nothing is done: the person could not stop it.
fn listen() -> Done<()> {
    let (told, heard) = std::sync::mpsc::channel();
    std::thread::spawn(move || unsafe {
        let me = GetModuleHandleW(null());
        let both = !SetWindowsHookExW(WH_MOUSE_LL, Some(mouse), me, 0).is_null() && !SetWindowsHookExW(WH_KEYBOARD_LL, Some(keyboard), me, 0).is_null();
        LISTENS.store(both, SeqCst);
        let _ = told.send(());
        let mut m: MSG = zeroed();
        while GetMessageW(&mut m, null_mut(), 0, 0) > 0 {}
    });
    let _ = heard.recv_timeout(Duration::from_secs(2));
    if LISTENS.load(SeqCst) { Ok(()) } else { Err("no_watch") }
}

fn pointer() -> (i32, i32) {
    let mut p = POINT { x: 0, y: 0 };
    unsafe { GetCursorPos(&mut p) };
    (p.x, p.y)
}

fn known(at: (i32, i32)) {
    AT_X.store(at.0, SeqCst);
    AT_Y.store(at.1, SeqCst);
}

/// Waits until the person's hands are off, and from then on every touch of theirs counts.
fn hands_off(mine: u32) -> Done<()> {
    let since = Instant::now();
    loop {
        if ASKED.load(SeqCst) {
            return Err("asked");
        }
        let mut last = LASTINPUTINFO { cbSize: size_of::<LASTINPUTINFO>() as u32, dwTime: 0 };
        let known_last = unsafe { GetLastInputInfo(&mut last) } != 0;
        let theirs = mine == 0 || last.dwTime.wrapping_sub(mine) as i32 > 30;
        let quiet = unsafe { GetTickCount() }.wrapping_sub(last.dwTime) >= QUIET_MS;
        if !held() && !(known_last && theirs && !quiet) {
            known(pointer());
            TOUCHED.store(false, SeqCst);
            return Ok(());
        }
        if since.elapsed() > PATIENCE {
            return Err("busy");
        }
        sleep(Duration::from_millis(50));
    }
}

/// A button or a key held down would turn a press into another one.
fn held() -> bool {
    [VK_LBUTTON, VK_RBUTTON, VK_MBUTTON, VK_CONTROL, VK_MENU, VK_SHIFT, VK_LWIN, VK_RWIN].iter().any(|k| unsafe { GetAsyncKeyState(i32::from(*k)) } < 0)
}

// ---- windows ----

struct Window {
    handle: HWND,
    process: u32,
    program: String,
    title: String,
    /// Also what the window it belongs to is called: a menu or a dialog has its own name or none.
    owner: String,
    frame: Rect,
    small: bool,
}

fn title(w: HWND) -> String {
    let mut text = [0u16; 256];
    let long = unsafe { GetWindowTextW(w, text.as_mut_ptr(), text.len() as i32) };
    String::from_utf16_lossy(&text[..long.max(0) as usize])
}

fn process_of(w: HWND) -> u32 {
    let mut process = 0;
    unsafe { GetWindowThreadProcessId(w, &mut process) };
    process
}

fn program_of(process: u32) -> String {
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, process);
        if handle.is_null() {
            return String::new();
        }
        let mut path = [0u16; 1024];
        let mut long = path.len() as u32;
        let ok = QueryFullProcessImageNameW(handle, 0, path.as_mut_ptr(), &mut long) != 0;
        CloseHandle(handle);
        let path = String::from_utf16_lossy(&path[..if ok { long as usize } else { 0 }]);
        path.rsplit('\\').next().unwrap_or_default().to_owned()
    }
}

fn wide(r: RECT) -> Rect {
    [r.left, r.top, r.right - r.left, r.bottom - r.top]
}

fn outer(w: HWND) -> Rect {
    let mut r: RECT = unsafe { zeroed() };
    unsafe { GetWindowRect(w, &mut r) };
    wide(r)
}

/// As it is seen: without the unseen edge Windows keeps around a window.
fn frame(w: HWND) -> Rect {
    let mut r: RECT = unsafe { zeroed() };
    let seen = unsafe { DwmGetWindowAttribute(w, DWMWA_EXTENDED_FRAME_BOUNDS as u32, (&raw mut r).cast(), size_of::<RECT>() as u32) } == 0;
    if seen && r.right > r.left && r.bottom > r.top { wide(r) } else { outer(w) }
}

impl Window {
    fn of(handle: HWND) -> Window {
        let process = process_of(handle);
        let owner = unsafe { GetAncestor(handle, GA_ROOTOWNER) };
        Window {
            handle,
            process,
            program: program_of(process),
            title: title(handle),
            owner: if owner.is_null() || owner == handle { String::new() } else { title(owner) },
            frame: frame(handle),
            small: unsafe { IsIconic(handle) } != 0,
        }
    }

    /// A window's number is given again once it is closed.
    fn id(&self) -> String {
        format!("{}-{}", self.handle as usize, self.process)
    }

    fn open(&self, policy: &Policy) -> bool {
        policy.open(&self.program, &[&self.title, &self.owner])
    }

    fn asked(&self) -> places::Asked<'_> {
        places::Asked { handle: self.handle, process: self.process, program: &self.program, titles: [&self.title, &self.owner] }
    }
}

/// Front first.
fn windows() -> Vec<Window> {
    unsafe extern "system" fn each(w: HWND, to: LPARAM) -> i32 {
        let mut cloaked = 0u32;
        DwmGetWindowAttribute(w, DWMWA_CLOAKED as u32, (&raw mut cloaked).cast(), 4);
        if IsWindowVisible(w) != 0 && cloaked == 0 {
            (*(to as *mut Vec<HWND>)).push(w);
        }
        1
    }
    let mut all: Vec<HWND> = Vec::new();
    unsafe { EnumWindows(Some(each), (&raw mut all) as LPARAM) };
    all.into_iter().map(Window::of).filter(|w| w.small || w.frame[2] > 0 && w.frame[3] > 0).collect()
}

fn found(id: &str) -> Done<Window> {
    let handle = id.split('-').next().and_then(|n| n.parse::<usize>().ok()).unwrap_or(0) as HWND;
    if handle.is_null() || unsafe { IsWindow(handle) } == 0 {
        return Err("window_gone");
    }
    let w = Window::of(handle);
    if w.id() == id { Ok(w) } else { Err("window_gone") }
}

/// 0x2000 is an ordinary program, 0x3000 one with an administrator's rights.
fn rights(process: HANDLE) -> Option<u32> {
    let mut token: HANDLE = null_mut();
    if unsafe { OpenProcessToken(process, TOKEN_QUERY, &mut token) } == 0 {
        return None;
    }
    // Of u64: the label begins with a pointer.
    let mut label = [0u64; 32];
    let mut size = 0;
    let level = unsafe {
        (GetTokenInformation(token, TokenIntegrityLevel, label.as_mut_ptr().cast(), size_of::<[u64; 32]>() as u32, &mut size) != 0).then(|| {
            let sid = (*label.as_ptr().cast::<TOKEN_MANDATORY_LABEL>()).Label.Sid;
            *GetSidSubAuthority(sid, u32::from(*GetSidSubAuthorityCount(sid)) - 1)
        })
    };
    unsafe { CloseHandle(token) };
    level
}

/// Windows drops input for a program with more rights and tells this one nothing of it. One that does not let itself be asked has more.
fn above(process: u32) -> bool {
    let handle = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, process) };
    if handle.is_null() {
        return true;
    }
    let its = rights(handle);
    unsafe { CloseHandle(handle) };
    its.is_none_or(|its| its > rights(unsafe { GetCurrentProcess() }).unwrap_or(0))
}

fn may(w: &Window, request: &Request) -> Done<()> {
    if w.process == request.app {
        Err("app_window")
    } else if !w.open(&request.policy) {
        Err("not_open")
    } else if above(w.process) {
        Err("above")
    } else if places::closed_now(&w.asked())? || dialog_of(w)?.is_some_and(|shut| shut) {
        Err("closed_place")
    } else {
        Ok(())
    }
}

/// Whether the window that another belongs to shows a closed place.
fn dialog_of(w: &Window) -> Done<Option<bool>> {
    let owner = unsafe { GetAncestor(w.handle, GA_ROOTOWNER) };
    if !places::on() || owner.is_null() || owner == w.handle {
        return Ok(None);
    }
    places::Now::read().closed(&Window::of(owner).asked()).map(Some)
}

/// The windows that show a closed place, and Windows' overviews while there is one, which show it small.
fn closed_ones(all: &[Window], app: u32) -> Done<Vec<bool>> {
    if !places::on() {
        return Ok(vec![false; all.len()]);
    }
    let now = places::Now::read();
    let mut closed = all.iter().map(|w| if w.process == app { Ok(false) } else { now.closed(&w.asked()) }).collect::<Done<Vec<bool>>>()?;
    if closed.contains(&true) {
        for (w, c) in all.iter().zip(&mut closed) {
            *c |= places::overview(w.handle);
        }
    }
    Ok(closed)
}

/// What is seen through covers nothing.
fn covers(w: &Window) -> bool {
    !w.small && unsafe { GetWindowLongW(w.handle, GWL_EXSTYLE) } as u32 & (WS_EX_LAYERED | WS_EX_TRANSPARENT) == 0
}

/// Whether a picture of the place shows a window with a closed place in it. `of`: the window it is of, which may be drawn alone.
fn shows_closed(all: &[Window], rect: Rect, of: Option<&Window>, app: u32) -> Done<bool> {
    let closed = closed_ones(all, app)?;
    let own = of.and_then(|o| all.iter().position(|w| w.handle == o.handle)).unwrap_or(all.len());
    Ok(all.iter().enumerate().any(|(i, w)| {
        let part = |r: Rect| [r[0].max(rect[0]), r[1].max(rect[1]), (r[0] + r[2]).min(rect[0] + rect[2]) - r[0].max(rect[0]), (r[1] + r[3]).min(rect[1] + rect[3]) - r[1].max(rect[1])];
        closed[i]
            && !w.small
            && i <= own
            && meets(w.frame, rect)
            && seen(part(w.frame), &all[..i].iter().filter(|b| covers(b)).map(|b| b.frame).collect::<Vec<_>>())
    }))
}

fn front() -> HWND {
    unsafe { GetForegroundWindow() }
}

fn raise(w: &Window) -> Done<()> {
    if front() == w.handle {
        return Ok(());
    }
    unsafe {
        if IsIconic(w.handle) != 0 {
            ShowWindow(w.handle, SW_RESTORE);
        }
        // Windows lets only the program with the latest input bring a window forward.
        let nothing = input(0, 0, 0, 0);
        SendInput(1, &nothing, size_of::<INPUT>() as i32);
        SetForegroundWindow(w.handle);
    }
    let since = Instant::now();
    while since.elapsed() < Duration::from_millis(700) {
        over()?;
        // A dialog of its own may stand before it.
        if process_of(front()) == w.process {
            return rest(80);
        }
        sleep(Duration::from_millis(20));
    }
    Err("not_front")
}

// ---- input ----

fn input(flags: u32, dx: i32, dy: i32, data: i32) -> INPUT {
    INPUT { r#type: INPUT_MOUSE, Anonymous: INPUT_0 { mi: MOUSEINPUT { dx, dy, mouseData: data as _, dwFlags: flags, time: 0, dwExtraInfo: MINE } } }
}

fn press(code: u16, sign: u16, flags: u32) -> INPUT {
    INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: code, wScan: sign, dwFlags: flags, time: 0, dwExtraInfo: MINE } } }
}

fn send(all: &[INPUT]) -> Done<()> {
    let sent = unsafe { SendInput(all.len() as u32, all.as_ptr(), size_of::<INPUT>() as i32) };
    if sent as usize == all.len() { Ok(()) } else { Err("refused") }
}

fn to(x: i32, y: i32) -> Done<()> {
    let [vx, vy, vw, vh] = [SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN, SM_CXVIRTUALSCREEN, SM_CYVIRTUALSCREEN].map(|m| f64::from(unsafe { GetSystemMetrics(m) }));
    let of = |p: i32, from: f64, long: f64| ((f64::from(p) - from) * 65536.0 / long).ceil() as i32;
    known((x, y));
    send(&[input(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, of(x, vx, vw), of(y, vy, vh), 0)])
}

/// The way there can be seen, so that the person knows what is about to be pressed.
fn glide(from: (i32, i32), x: i32, y: i32, steps: i32) -> Done<()> {
    for i in 1..=steps {
        let t = f64::from(i) / f64::from(steps);
        let eased = t * t * (3.0 - 2.0 * t);
        let on = |a: i32, b: i32| a + (f64::from(b - a) * eased).round() as i32;
        over()?;
        to(on(from.0, x), on(from.1, y))?;
        rest(10)?;
    }
    Ok(())
}

/// Judged where the press lands and right before it: another window may have come there since the picture.
fn reach(x: i32, y: i32, request: &Request) -> Done<()> {
    let at = unsafe { GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT) };
    // A window may answer that the point is not its own, as some do for their title bar.
    let there = if at.is_null() { windows().into_iter().find(|w| !w.small && meets(w.frame, [x, y, 1, 1])).ok_or("nothing_there")? } else { Window::of(at) };
    may(&there, request)?;
    let wanted = request.window.as_deref().or(request.area.as_ref().and_then(|a| a.window.as_deref()));
    match wanted {
        Some(id) if there.process != found(id)?.process => Err("covered"),
        _ => Ok(()),
    }
}

fn typing(request: &Request) -> Done<()> {
    let w = front();
    if w.is_null() { Err("nothing_there") } else { may(&Window::of(w), request) }
}

/// The left button is the one that presses, also where the person has changed them over.
fn buttons(right: bool) -> (u32, u32) {
    if right != (unsafe { GetSystemMetrics(SM_SWAPBUTTON) } != 0) { (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP) } else { (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP) }
}

fn place(x: f64, y: f64, request: &Request) -> Done<(i32, i32)> {
    let area = request.area.as_ref().ok_or("no_picture")?;
    let now = match &area.window {
        Some(id) => found(id)?.frame,
        None => area.frame,
    };
    area.on_screen(x, y, now).ok_or("window_changed")
}

fn go(x: f64, y: f64, request: &Request) -> Done<(i32, i32)> {
    let at = place(x, y, request)?;
    glide((AT_X.load(SeqCst), AT_Y.load(SeqCst)), at.0, at.1, 12)?;
    reach(at.0, at.1, request)?;
    over()?;
    Ok(at)
}

fn step(step: &Step, request: &Request) -> Done<()> {
    let click = |x, y, right, times: usize| {
        go(x, y, request)?;
        let (down, up) = buttons(right);
        // All at once: Windows puts nobody else's input between them, so a press never becomes a drag.
        send(&[input(down, 0, 0, 0), input(up, 0, 0, 0)].repeat(times))
    };
    match step {
        Step::Move { x, y } => {
            let at = place(*x, *y, request)?;
            glide((AT_X.load(SeqCst), AT_Y.load(SeqCst)), at.0, at.1, 12)
        }
        Step::Click { x, y } => click(*x, *y, false, 1),
        Step::DoubleClick { x, y } => click(*x, *y, false, 2),
        Step::RightClick { x, y } => click(*x, *y, true, 1),
        Step::Drag { x, y, to_x, to_y } => {
            let end = place(*to_x, *to_y, request)?;
            reach(end.0, end.1, request)?;
            let from = go(*x, *y, request)?;
            let (down, up) = buttons(false);
            send(&[input(down, 0, 0, 0)])?;
            let moved = rest(60).and_then(|()| glide(from, end.0, end.1, 25)).and_then(|()| rest(60));
            // Let go whatever came of it: nothing stays held.
            let let_go = send(&[input(up, 0, 0, 0)]);
            moved.and(let_go)
        }
        Step::Scroll { x, y, down, right } => {
            go(*x, *y, request)?;
            for (n, flags, one) in [(*down, MOUSEEVENTF_WHEEL, -120), (*right, MOUSEEVENTF_HWHEEL, 120)] {
                for _ in 0..n.unsigned_abs() {
                    over()?;
                    send(&[input(flags, 0, 0, one * n.signum())])?;
                    rest(12)?;
                }
            }
            Ok(())
        }
        Step::Type { text } => write(text, request),
        Step::Key { keys: name } => {
            let named = keys(name).ok_or("no_such_key")?;
            if !for_windows(&named) {
                typing(request)?;
            }
            let mut codes = Vec::new();
            for key in named {
                match key {
                    Key::Code(code) => codes.push(code),
                    Key::Sign(sign) => {
                        let mut units = [0u16; 2];
                        let at = unsafe { VkKeyScanW(sign.encode_utf16(&mut units)[0]) };
                        if at == -1 || sign.len_utf16() > 1 {
                            return Err("no_such_key");
                        }
                        for (bit, held) in [(1, VK_SHIFT), (2, VK_CONTROL), (4, VK_MENU)] {
                            // A capital letter in a shortcut's name is only how it is written.
                            if at >> 8 & bit != 0 && !sign.is_alphabetic() && !codes.contains(&held) {
                                codes.push(held);
                            }
                        }
                        codes.push(at as u16 & 0xFF);
                    }
                }
            }
            let one = |code: u16, up: u32| {
                let far = matches!(code, 0x21..=0x28 | 0x2C..=0x2E | WIN | 0x5D);
                press(code, unsafe { MapVirtualKeyW(u32::from(code), MAPVK_VK_TO_VSC) } as u16, up | if far { KEYEVENTF_EXTENDEDKEY } else { 0 })
            };
            let all: Vec<INPUT> = codes.iter().map(|c| one(*c, 0)).chain(codes.iter().rev().map(|c| one(*c, KEYEVENTF_KEYUP))).collect();
            over()?;
            send(&all)?;
            rest(60)
        }
        Step::Wait { ms } => rest((*ms).min(5_000)),
    }
}

/// Letters as letters, whatever the keyboard's language is; a line's end is Enter and a tab Tab.
fn write(text: &str, request: &Request) -> Done<()> {
    let letters: Vec<char> = text.replace("\r\n", "\n").chars().collect();
    for some in letters.chunks(AT_ONCE) {
        over()?;
        typing(request)?;
        let mut units = [0u16; 2];
        let mut all = Vec::with_capacity(AT_ONCE * 4);
        for c in some {
            match c {
                '\n' | '\r' => all.extend([press(VK_RETURN, 0, 0), press(VK_RETURN, 0, KEYEVENTF_KEYUP)]),
                '\t' => all.extend([press(VK_TAB, 0, 0), press(VK_TAB, 0, KEYEVENTF_KEYUP)]),
                c if c.is_control() => {}
                c => all.extend(c.encode_utf16(&mut units).iter().flat_map(|u| [press(0, *u, KEYEVENTF_UNICODE), press(0, *u, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP)])),
            }
        }
        send(&all)?;
        rest(8)?;
    }
    Ok(())
}

// ---- the picture ----

fn screens() -> Vec<Rect> {
    unsafe extern "system" fn each(m: HMONITOR, _: HDC, _: *mut RECT, to: LPARAM) -> i32 {
        (*(to as *mut Vec<HMONITOR>)).push(m);
        1
    }
    let mut all: Vec<HMONITOR> = Vec::new();
    unsafe { EnumDisplayMonitors(null_mut(), null(), Some(each), (&raw mut all) as LPARAM) };
    all.into_iter().map(screen).collect()
}

fn screen(m: HMONITOR) -> Rect {
    let mut about: MONITORINFO = unsafe { zeroed() };
    about.cbSize = size_of::<MONITORINFO>() as u32;
    unsafe { GetMonitorInfoW(m, &mut about) };
    wide(about.rcMonitor)
}

/// `draw` puts what is to be read on the bitmap.
fn pixels(wide: i32, high: i32, draw: impl FnOnce(HDC, HDC) -> bool) -> Option<Pixels> {
    unsafe {
        let desk = GetDC(null_mut());
        let paper = CreateCompatibleDC(desk);
        let sheet = CreateCompatibleBitmap(desk, wide, high);
        let before = SelectObject(paper, sheet);
        let drawn = draw(paper, desk);
        SelectObject(paper, before);
        let mut about: BITMAPINFO = zeroed();
        about.bmiHeader = BITMAPINFOHEADER { biSize: size_of::<BITMAPINFOHEADER>() as u32, biWidth: wide, biHeight: -high, biPlanes: 1, biBitCount: 32, ..zeroed() };
        let mut bytes = vec![0u8; wide as usize * high as usize * 4];
        let rows = if drawn { GetDIBits(paper, sheet, 0, high as u32, bytes.as_mut_ptr().cast(), &mut about, DIB_RGB_COLORS) } else { 0 };
        DeleteObject(sheet);
        DeleteDC(paper);
        ReleaseDC(null_mut(), desk);
        (rows == high).then_some(Pixels { wide: wide as usize, high: high as usize, bytes })
    }
}

fn of_screen(r: Rect) -> Option<Pixels> {
    pixels(r[2], r[3], |paper, desk| unsafe { BitBlt(paper, 0, 0, r[2], r[3], desk, r[0], r[1], SRCCOPY | CAPTUREBLT) != 0 })
}

/// The window by itself, also where another stands before it.
fn of_window(w: &Window, r: Rect) -> Option<Pixels> {
    let whole = outer(w.handle);
    let all = pixels(whole[2], whole[3], |paper, _| unsafe { PrintWindow(w.handle, paper, SHOWS_ALL) != 0 })?;
    let mut part = Pixels { wide: r[2] as usize, high: r[3] as usize, bytes: vec![0; r[2] as usize * r[3] as usize * 4] };
    let (left, top) = (r[0] - whole[0], r[1] - whole[1]);
    if left < 0 || top < 0 || left + r[2] > whole[2] || top + r[3] > whole[3] {
        return None;
    }
    for row in 0..part.high {
        let from = ((row + top as usize) * all.wide + left as usize) * 4;
        let to = row * part.wide * 4;
        part.bytes[to..to + part.wide * 4].copy_from_slice(&all.bytes[from..from + part.wide * 4]);
    }
    (!part.blank()).then_some(part)
}

/// The app's bar, which no picture shows: it covers nothing there. Taken for a cover, it would have every window it stands on drawn
/// alone, without the menus and dialogs before it.
fn unseen(w: &Window, app: u32) -> bool {
    let mut how = 0;
    w.process == app && unsafe { GetWindowDisplayAffinity(w.handle, &mut how) } != 0 && how == WDA_EXCLUDEFROMCAPTURE
}

fn meets(a: Rect, b: Rect) -> bool {
    a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3]
}

/// What is closed to the agent is grey in the picture: from the back to the front, each window lays its own part over those behind it.
fn without_closed(mut p: Pixels, r: Rect, all: &[Window], request: &Request) -> Pixels {
    let policy = &request.policy;
    let closed = |w: &Window| if w.process == request.app { policy.hide_app || !policy.allow.is_empty() } else { !w.open(policy) };
    if policy.allow.is_empty() && !all.iter().any(|w| !w.small && meets(w.frame, r) && closed(w)) {
        return p;
    }
    let seen = Pixels { wide: p.wide, high: p.high, bytes: p.bytes.clone() };
    if !policy.allow.is_empty() {
        p.cover(0, 0, r[2], r[3], None);
    }
    for w in all.iter().rev().filter(|w| !w.small && meets(w.frame, r)) {
        p.cover(w.frame[0] - r[0], w.frame[1] - r[1], w.frame[2], w.frame[3], if closed(w) { None } else { Some(&seen) });
    }
    p
}

fn may_be_seen(w: &Window, app: u32) -> Done<()> {
    let now = Window::of(w.handle);
    if w.process != app && (places::Now::read().closed(&now.asked())? || dialog_of(&now)?.is_some_and(|shut| shut)) { Err("closed_place") } else { Ok(()) }
}

fn look(request: &Request, window: Option<&str>, screen_no: Option<usize>, part: Option<(&Area, [f64; 4])>) -> Done<(Area, Vec<u8>)> {
    let all: Vec<Window> = windows().into_iter().filter(|w| !unseen(w, request.app)).collect();
    let (window, base) = match window {
        Some(id) => {
            let w = found(id)?;
            if w.process == request.app && request.policy.hide_app || w.process != request.app && !w.open(&request.policy) {
                return Err("not_open");
            }
            if w.small {
                return Err("minimized");
            }
            let at = w.frame;
            (Some(w), at)
        }
        None => match (part, screen_no) {
            (Some((of, _)), _) => (None, of.frame),
            (_, Some(n)) => (None, *screens().get(n.wrapping_sub(1)).ok_or("no_such_screen")?),
            _ => (None, screen(unsafe { MonitorFromWindow(front(), MONITOR_DEFAULTTOPRIMARY) })),
        },
    };
    let rect = match part {
        Some((of, at)) => of.part(at, base).ok_or("window_changed")?,
        None => base,
    };
    // Nothing is drawn of a window with a closed place in it.
    if let Some(w) = window.as_ref().filter(|_| places::on()) {
        may_be_seen(w, request.app)?;
    }
    let bare = window.as_ref().is_none_or(|w| all.iter().take_while(|o| o.handle != w.handle).all(|o| o.small || o.process == w.process || !meets(o.frame, rect)));
    let alone = match &window {
        Some(w) if !bare => of_window(w, rect),
        _ => None,
    };
    let picture = match alone {
        Some(p) => p,
        None => {
            if shows_closed(&all, rect, window.as_ref(), request.app)? {
                return Err("closed_place");
            }
            let p = without_closed(of_screen(rect).ok_or("no_picture_taken")?, rect, &all, request);
            // One may have been opened, or have gone to such a place, while it was drawn.
            let after: Vec<Window> = windows().into_iter().filter(|w| !unseen(w, request.app)).collect();
            if shows_closed(&after, rect, window.as_ref(), request.app)? {
                return Err("closed_place");
            }
            p
        }
    };
    if let Some(w) = window.as_ref().filter(|_| places::on()) {
        may_be_seen(w, request.app)?;
    }
    let (png, size) = picture.png(request.most);
    Ok((Area { window: window.map(|w| w.id()), frame: base, rect, size }, png))
}

fn listed(request: &Request) -> Vec<Value> {
    let front = front();
    let all = windows();
    // The title of a window tells what is in the closed place.
    let closed = closed_ones(&all, request.app).unwrap_or_else(|_| vec![true; all.len()]);
    all.iter()
        .zip(closed)
        .filter(|(w, closed)| !closed && !w.title.is_empty() && w.process != request.app && w.open(&request.policy))
        .take(MOST_WINDOWS)
        .map(|(w, _)| json!({ "window": w.id(), "title": w.title, "program": w.program, "front": w.handle == front, "minimized": w.small }))
        .collect()
}

/// The lock screen and the question for an administrator's consent stand on a desktop of their own, which this program is kept out of.
fn shut() -> bool {
    let desk = unsafe { OpenInputDesktop(0, 0, DESKTOP_SWITCHDESKTOP) };
    if desk.is_null() {
        return true;
    }
    unsafe { CloseDesktop(desk) };
    false
}

/// A closed place is not gone to by its name either, in one piece or in several.
fn typed_closed(request: &Request) -> Done<bool> {
    let typed: Vec<&str> = request.steps.iter().filter_map(|s| if let Step::Type { text } = s { Some(text.as_str()) } else { None }).collect();
    let whole = typed.concat();
    places::closed(&typed.iter().copied().chain([whole.as_str()]).flat_map(|t| paths_in(t, true)).collect::<Vec<_>>())
}

fn act(request: &Request, done: &mut usize) -> Done<()> {
    if places::on() && typed_closed(request)? {
        return Err("closed_place");
    }
    listen()?;
    hands_off(request.mine)?;
    if let Some(id) = request.window.as_deref().or(request.area.as_ref().and_then(|a| a.window.as_deref())) {
        let w = found(id)?;
        may(&w, request)?;
        raise(&w)?;
    }
    for s in &request.steps {
        over()?;
        step(s, request)?;
        *done += 1;
        rest(40)?;
    }
    Ok(())
}

/// The answer and the picture.
pub fn run(request: &Request) -> (Value, Vec<u8>) {
    unsafe { SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2) };
    if shut() {
        return (json!({ "done": 0, "why": "locked" }), Vec::new());
    }
    let mut out = json!({ "done": 0 });
    if !request.steps.is_empty() || request.window.is_some() {
        let mut done = 0;
        let ended = act(request, &mut done).and_then(|()| rest(SETTLE_MS));
        out["done"] = json!(done);
        out["mine"] = json!(unsafe { GetTickCount() });
        if let Err(why) = ended {
            out["why"] = json!(why);
            if matches!(why, "person" | "asked" | "busy" | "no_watch") {
                return (out, Vec::new());
            }
        }
    }
    let Some(wanted) = &request.look else { return (out, Vec::new()) };
    let part = wanted.part.as_ref().map(|p| (&p.of, p.at));
    let window = wanted.window.as_deref().or(part.and_then(|(of, _)| of.window.as_deref()));
    let mut picture = Vec::new();
    match look(request, window, wanted.screen, part) {
        // Asked for while the steps' window closed itself, as a dialog does when it is answered: the screen shows what came of it.
        Err("window_gone" | "minimized") if !request.steps.is_empty() => {
            if let Ok((area, png)) = look(request, None, None, None) {
                out["area"] = json!(area);
                picture = png;
            }
        }
        Err(why) => out["unseen"] = json!(why),
        Ok((area, png)) => {
            out["area"] = json!(area);
            picture = png;
        }
    }
    let at = pointer();
    out["pointer"] = json!([at.0, at.1]);
    out["screens"] = json!(screens().len());
    out["windows"] = json!(listed(request));
    (out, picture)
}
