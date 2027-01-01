//! Turns a camera that has no position to be given, only a motor to start and to stop (docs/spec/pc_use.md PCU-I11): the app's browser
//! turns the others. `turn <label> <pan ms> <tilt ms>` turns the camera the browser calls <label> for so long, right and up being
//! positive; `stop <label>` only stops it. It stops at once when standard input ends, which it does when the app is gone, however it went.
//! No picture is taken here. One line of JSON is the answer.
#![cfg_attr(not(windows), allow(dead_code))]

use serde_json::{json, Value};
use std::{sync::atomic::{AtomicBool, Ordering}, thread::sleep, time::{Duration, Instant}};

/// Set when the turn is to end before its time.
static OVER: AtomicBool = AtomicBool::new(false);
const LOOK_EVERY: Duration = Duration::from_millis(5);
/// A stop that the camera did not take is sent again.
const STOP_TRIES: u32 = 20;
const STOP_AGAIN: Duration = Duration::from_millis(50);

/// One direction of a camera, which starts with a speed whose sign is the way and stops with 0.
trait Motor {
    /// The highest speed; none when the camera has no such motor.
    fn fastest(&self) -> Option<i32>;
    fn set(&self, speed: i32) -> bool;
}

/// Half of what it can: most have one speed, which this is too.
fn speed(fastest: i32) -> i32 {
    fastest / 2 + fastest % 2
}

fn stop(motor: &impl Motor) -> bool {
    (0..STOP_TRIES).any(|n| {
        if n > 0 {
            sleep(STOP_AGAIN);
        }
        motor.set(0)
    })
}

/// Null for a camera without this motor. The stop is sent after every start, also one the camera called failed.
fn turn(motor: &impl Motor, ms: i64, over: &AtomicBool) -> Value {
    let Some(fastest) = motor.fastest() else { return Value::Null };
    if ms == 0 || over.load(Ordering::SeqCst) {
        return json!({ "ms": 0, "stopped": true });
    }
    let since = Instant::now();
    let started = motor.set(speed(fastest) * ms.signum() as i32);
    while started && since.elapsed().as_millis() < u128::from(ms.unsigned_abs()) && !over.load(Ordering::SeqCst) {
        sleep(LOOK_EVERY);
    }
    let took = since.elapsed().as_millis() as u64;
    let stopped = stop(motor);
    json!({ "ms": if started { took } else { 0 }, "started": started, "stopped": stopped })
}

/// What the browser calls a camera: the system's name, and for one on USB its maker and model (`BCC950 ConferenceCam (046d:0837)`).
fn named(label: &str) -> (&str, Option<String>) {
    let ids = label.strip_suffix(')').and_then(|l| l.rsplit_once(" (")).and_then(|(name, ids)| {
        let (vendor, product) = ids.split_once(':')?;
        let hex = |s: &str| s.len() == 4 && s.chars().all(|c| c.is_ascii_hexdigit());
        (hex(vendor) && hex(product)).then(|| (name, format!("vid_{vendor}&pid_{product}").to_lowercase()))
    });
    ids.map_or((label, None), |(name, path)| (name, Some(path)))
}

/// Which of the cameras, given as name and path, has the label. None when it is none or could be two: turning another one is worse than not turning.
fn which(label: &str, cameras: &[(String, String)]) -> Option<usize> {
    let (name, usb) = named(label);
    let same: Vec<usize> = (0..cameras.len()).filter(|&i| cameras[i].0 == name && usb.as_ref().is_none_or(|u| cameras[i].1.to_lowercase().contains(u.as_str()))).collect();
    (same.len() == 1).then(|| same[0])
}

#[cfg(windows)]
fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let (label, times) = match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["turn", label, pan, tilt] => match (pan.parse(), tilt.parse()) {
            (Ok(pan), Ok(tilt)) => (label, Some((pan, tilt))),
            _ => std::process::exit(2),
        },
        ["stop", label] => (label, None),
        _ => std::process::exit(2),
    };
    println!("{}", pc::run(label, times).unwrap_or_else(|e| json!({ "failed": e })));
}

#[cfg(not(windows))]
fn main() {
    std::process::exit(2);
}

#[cfg(windows)]
mod pc {
    use super::{json, sleep, stop, turn, which, Duration, Motor, Ordering, Value, OVER};
    use std::io::Read;
    use windows::{
        core::{w, Interface, BSTR, PCWSTR},
        Win32::{
            Media::DirectShow::{CameraControl_Flags_Manual, IAMCameraControl, IBaseFilter, ICreateDevEnum},
            Media::MediaFoundation::{CLSID_SystemDeviceEnum, CLSID_VideoInputDeviceCategory},
            System::{
                Com::{CoCreateInstance, CoInitializeEx, IMoniker, StructuredStorage::IPropertyBag, CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED},
                Variant::VARIANT,
            },
        },
    };
    use windows_sys::Win32::System::Console::SetConsoleCtrlHandler;

    /// `KSPROPERTY_CAMERACONTROL_PAN_RELATIVE` and `_TILT_RELATIVE` of ksmedia.h, which the enumeration of `IAMCameraControl` leaves out.
    const PAN: i32 = 10;
    const TILT: i32 = 11;

    struct Relative<'a>(&'a IAMCameraControl, i32);

    impl Motor for Relative<'_> {
        fn fastest(&self) -> Option<i32> {
            let (mut min, mut max, mut step, mut usual, mut flags) = (0, 0, 0, 0, 0);
            let ranged = unsafe { self.0.GetRange(self.1, &mut min, &mut max, &mut step, &mut usual, &mut flags) }.is_ok();
            // One that tells no range but its state has the motor all the same.
            (ranged || unsafe { self.0.Get(self.1, &mut usual, &mut flags) }.is_ok()).then_some(if ranged { max.max(1) } else { 1 })
        }
        fn set(&self, speed: i32) -> bool {
            unsafe { self.0.Set(self.1, speed, CameraControl_Flags_Manual.0) }.is_ok()
        }
    }

    /// At the end of the session Windows ends this program too, and gives it a moment.
    unsafe extern "system" fn ends(_: u32) -> i32 {
        OVER.store(true, Ordering::SeqCst);
        sleep(Duration::from_millis(1_500));
        0
    }

    fn read(bag: &IPropertyBag, name: PCWSTR) -> String {
        let mut value = VARIANT::default();
        match unsafe { bag.Read(name, &mut value, None) } {
            Ok(()) => BSTR::try_from(&value).map(|s| s.to_string()).unwrap_or_default(),
            Err(_) => String::new(),
        }
    }

    fn cameras() -> windows::core::Result<Vec<(IMoniker, (String, String))>> {
        let mut found = Vec::new();
        unsafe {
            let devices: ICreateDevEnum = CoCreateInstance(&CLSID_SystemDeviceEnum, None, CLSCTX_INPROC_SERVER)?;
            let mut each = None;
            devices.CreateClassEnumerator(&CLSID_VideoInputDeviceCategory, &mut each, 0)?;
            // None without any camera.
            let Some(each) = each else { return Ok(found) };
            let mut one = [None];
            while each.Next(&mut one, None).is_ok() {
                let Some(moniker) = one[0].take() else { break };
                if let Ok(bag) = moniker.BindToStorage::<_, _, IPropertyBag>(None, None) {
                    let told = (read(&bag, w!("FriendlyName")), read(&bag, w!("DevicePath")));
                    found.push((moniker, told));
                }
            }
        }
        Ok(found)
    }

    pub fn run(label: &str, times: Option<(i64, i64)>) -> Result<Value, String> {
        let said = |e: windows::core::Error| format!("{:#010x}", e.code().0);
        unsafe { SetConsoleCtrlHandler(Some(ends), 1) };
        if times.is_some() {
            std::thread::spawn(|| {
                let _ = std::io::stdin().read_to_end(&mut Vec::new());
                OVER.store(true, Ordering::SeqCst);
            });
        }
        unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) }.ok().map_err(said)?;
        let (monikers, told): (Vec<_>, Vec<_>) = cameras().map_err(said)?.into_iter().unzip();
        let at = which(label, &told).ok_or("which")?;
        let filter: IBaseFilter = unsafe { monikers[at].BindToObject(None, None) }.map_err(said)?;
        let control: IAMCameraControl = filter.cast().map_err(said)?;
        let (pan, tilt) = (Relative(&control, PAN), Relative(&control, TILT));
        Ok(match times {
            Some((right, up)) => json!({ "pan": turn(&pan, right, &OVER), "tilt": turn(&tilt, up, &OVER) }),
            None => {
                let stopped = [&pan, &tilt].map(|m| m.fastest().is_none() || stop(m));
                json!({ "stopped": stopped.iter().all(|s| *s) })
            }
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::RefCell;

    struct Fake {
        fastest: Option<i32>,
        /// Speeds it takes without an error, by how many were sent before.
        takes: fn(usize, i32) -> bool,
        sent: RefCell<Vec<i32>>,
    }
    impl Motor for Fake {
        fn fastest(&self) -> Option<i32> {
            self.fastest
        }
        fn set(&self, speed: i32) -> bool {
            self.sent.borrow_mut().push(speed);
            (self.takes)(self.sent.borrow().len(), speed)
        }
    }
    fn fake(fastest: Option<i32>, takes: fn(usize, i32) -> bool) -> Fake {
        Fake { fastest, takes, sent: RefCell::default() }
    }

    #[test]
    fn it_turns_for_the_time_and_stops() {
        let (motor, no) = (fake(Some(1), |_, _| true), AtomicBool::new(false));
        let told = turn(&motor, -60, &no);
        assert_eq!(*motor.sent.borrow(), [-1, 0]);
        assert!(told["ms"].as_u64().unwrap() >= 60 && told["stopped"] == true, "{told}");
    }

    #[test]
    fn the_stop_is_sent_after_a_failed_start_and_again_until_it_is_taken() {
        let motor = fake(Some(1), |n, _| n > 3);
        let told = turn(&motor, 5_000, &AtomicBool::new(false));
        assert_eq!(*motor.sent.borrow(), [1, 0, 0, 0]);
        assert_eq!(told, json!({ "ms": 0, "started": false, "stopped": true }));
        assert_eq!(turn(&fake(Some(1), |_, s| s != 0), 5, &AtomicBool::new(false))["stopped"], false);
    }

    #[test]
    fn it_stops_at_once_when_the_app_is_gone_and_does_not_start_the_next() {
        let over = AtomicBool::new(false);
        let (pan, tilt) = (fake(Some(1), |_, _| true), fake(Some(1), |_, _| true));
        let told = std::thread::scope(|s| {
            s.spawn(|| {
                sleep(Duration::from_millis(40));
                over.store(true, Ordering::SeqCst);
            });
            turn(&pan, 60_000, &over)
        });
        assert!(told["ms"].as_u64().unwrap() < 5_000, "{told}");
        assert_eq!(*pan.sent.borrow(), [1, 0]);
        turn(&tilt, 1_000, &over);
        assert!(tilt.sent.borrow().is_empty());
    }

    #[test]
    fn a_camera_without_the_motor_is_told_and_left_alone() {
        let motor = fake(None, |_, _| true);
        assert_eq!(turn(&motor, 100, &AtomicBool::new(false)), Value::Null);
        assert!(motor.sent.borrow().is_empty());
        assert_eq!([1, 2, 3, 24].map(speed), [1, 1, 2, 12]);
    }

    #[test]
    fn the_browsers_name_finds_the_one_camera_and_never_one_of_two() {
        let cam = |name: &str, path: &str| (name.to_string(), path.to_string());
        let all = [
            cam("Integrated Camera", r"\\?\usb#vid_04f2&pid_b6be&mi_00#6"),
            cam("BCC950 ConferenceCam", r"\\?\USB#VID_046D&PID_0837&MI_00#7"),
            cam("OBS Virtual Camera", ""),
        ];
        assert_eq!(which("BCC950 ConferenceCam (046d:0837)", &all), Some(1));
        assert_eq!(which("OBS Virtual Camera", &all), Some(2));
        assert_eq!(which("BCC950 ConferenceCam (046d:9999)", &all), None);
        assert_eq!(which("BCC950 ConferenceCam (046d:0837)", &[all[1].clone(), all[1].clone()]), None);
        assert_eq!(named("Cam (left)"), ("Cam (left)", None));
    }
}
