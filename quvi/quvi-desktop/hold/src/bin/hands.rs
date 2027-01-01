//! The screen, the mouse and the keyboard of this PC for an agent (docs/spec/pc_use.md). One run does one request: the first
//! line of standard input says it, the first line of standard output answers it in JSON, and the picture (PNG) follows that line.
//! Before its answer it may ask, a line at a time, which paths are in a closed place (`{"ask":[…],"no":1}`), and is told so in a line
//! (`{"no":1,"closed":[…]}`). Anything else on standard input, its end among it, stops the run at once: the app that asked is the only one that keeps it going.
//! What the person does with the mouse or the keyboard stops it as well, and a button held by a drag is let go of first.

#[path = "hands/plan.rs"]
mod plan;

#[cfg(windows)]
#[path = "hands/pc.rs"]
mod pc;

#[cfg(windows)]
fn main() {
    use std::io::{BufRead, Write};
    let mut line = String::new();
    if std::io::stdin().lock().read_line(&mut line).is_err() {
        std::process::exit(2);
    }
    let Ok(request) = serde_json::from_str::<plan::Request>(&line) else { std::process::exit(2) };
    let (tell, told) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        for line in std::io::stdin().lock().lines() {
            let Some(judged) = line.ok().and_then(|l| serde_json::from_str::<plan::Judged>(&l).ok()) else { break };
            if tell.send(judged).is_err() {
                break;
            }
        }
        pc::stop();
    });
    if request.places {
        pc::places::listen(told);
    }
    let (answer, picture) = pc::run(&request);
    let mut out = std::io::stdout().lock();
    let _ = writeln!(out, "{answer}").and_then(|()| out.write_all(&picture)).and_then(|()| out.flush());
}

#[cfg(not(windows))]
fn main() {
    let _ = plan::Request::default();
    std::process::exit(2);
}
