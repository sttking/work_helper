//! Writes text at the caret of the window the person is in, as key presses that each carry a letter: no clipboard, and no key that
//! does anything (`Enter`, `Tab`, `Esc`). `where` tells which window is in front; `type <window>` writes standard input there, and
//! only while that window is still in front. One line of JSON is the answer. The text is printed nowhere.

/// What may be typed: a line break would run a command in a terminal, and other control characters are keys to it too.
fn typable(text: &str) -> String {
    let plain: String = text.chars().map(|c| if c.is_control() || matches!(c, '\u{2028}' | '\u{2029}') { ' ' } else { c }).collect();
    plain.split(' ').filter(|w| !w.is_empty()).collect::<Vec<_>>().join(" ")
}

#[cfg(windows)]
fn main() {
    use std::io::Read;
    let args: Vec<String> = std::env::args().skip(1).collect();
    let answer = match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["where"] => pc::front(),
        ["type", window] => {
            let mut text = String::new();
            match std::io::stdin().read_to_string(&mut text) {
                Ok(_) => pc::write(window, &typable(&text)),
                Err(_) => serde_json::json!({ "typed": false, "why": "failed" }),
            }
        }
        _ => std::process::exit(2),
    };
    println!("{answer}");
}

#[cfg(not(windows))]
fn main() {
    let _ = typable;
    std::process::exit(2);
}

#[cfg(windows)]
mod pc {
    use serde_json::{json, Value};
    use std::{mem::size_of, ptr::null_mut, thread::sleep, time::{Duration, Instant}};
    use windows_sys::Win32::{
        Foundation::{CloseHandle, HANDLE},
        Security::{GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TokenIntegrityLevel, TOKEN_MANDATORY_LABEL, TOKEN_QUERY},
        System::Threading::{GetCurrentProcess, OpenProcess, OpenProcessToken, PROCESS_QUERY_LIMITED_INFORMATION},
        UI::{
            Input::KeyboardAndMouse::{GetAsyncKeyState, SendInput, INPUT, INPUT_0, INPUT_KEYBOARD, KEYBDINPUT, KEYEVENTF_KEYUP, KEYEVENTF_UNICODE, VK_CONTROL, VK_LWIN, VK_MENU, VK_RWIN, VK_SHIFT},
            WindowsAndMessaging::{GetForegroundWindow, GetWindowThreadProcessId},
        },
    };

    /// Letters sent between two looks at which window is in front.
    const AT_ONCE: usize = 16;

    /// The window in front and its process: a window's number is given again once it is closed.
    fn now() -> (String, u32) {
        let (window, mut process) = (unsafe { GetForegroundWindow() }, 0);
        unsafe { GetWindowThreadProcessId(window, &mut process) };
        (format!("{}-{process}", window as usize), process)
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

    /// Windows drops what is typed into a program with more rights, and tells the typing one nothing of it. One that does not let itself be asked has more.
    fn above(process: u32) -> bool {
        let handle = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, process) };
        if handle.is_null() {
            return true;
        }
        let its = rights(handle);
        unsafe { CloseHandle(handle) };
        its.is_none_or(|its| its > rights(unsafe { GetCurrentProcess() }).unwrap_or(0))
    }

    pub fn front() -> Value {
        let (window, process) = now();
        json!({ "window": window, "process": process, "above": process != 0 && above(process) })
    }

    fn key(unit: u16, flags: u32) -> INPUT {
        INPUT { r#type: INPUT_KEYBOARD, Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: 0, wScan: unit, dwFlags: KEYEVENTF_UNICODE | flags, time: 0, dwExtraInfo: 0 } } }
    }

    pub fn write(window: &str, text: &str) -> Value {
        let no = |why: &str, some: bool| json!({ "typed": false, "why": why, "some": some });
        let (front, process) = now();
        if front != window {
            return no("moved", false);
        }
        if above(process) {
            return no("above", false);
        }
        // With Ctrl or Alt still down from the shortcut a letter would be a command.
        let since = Instant::now();
        while [VK_CONTROL, VK_MENU, VK_SHIFT, VK_LWIN, VK_RWIN].iter().any(|k| unsafe { GetAsyncKeyState(i32::from(*k)) } < 0) {
            if since.elapsed() > Duration::from_secs(3) {
                return no("keys", false);
            }
            sleep(Duration::from_millis(15));
        }
        let letters: Vec<char> = text.chars().collect();
        for (i, some) in letters.chunks(AT_ONCE).enumerate() {
            if now().0 != window {
                return no("moved", i > 0);
            }
            let mut units = [0u16; 2];
            let keys: Vec<INPUT> = some.iter().flat_map(|c| c.encode_utf16(&mut units).to_vec()).flat_map(|u| [key(u, 0), key(u, KEYEVENTF_KEYUP)]).collect();
            let sent = unsafe { SendInput(keys.len() as u32, keys.as_ptr(), size_of::<INPUT>() as i32) };
            if sent as usize != keys.len() {
                return no("failed", i > 0 || sent > 0);
            }
            sleep(Duration::from_millis(5));
        }
        json!({ "typed": true })
    }
}

#[cfg(test)]
mod tests {
    use super::typable;

    #[test]
    fn nothing_that_is_a_key_to_a_terminal_is_typed() {
        assert_eq!(typable("첫 줄\r\n둘째\t줄\u{1b}[201~\u{3}\u{2028}끝\n"), "첫 줄 둘째 줄 [201~ 끝");
    }

    #[test]
    fn letters_stay_as_they_were() {
        assert_eq!(typable("한글 ㄱ 가 café 👩‍💻 `git log`"), "한글 ㄱ 가 café 👩‍💻 `git log`");
    }
}
