//! system — the permissions that close a blocked place to commands are worked out as text, and a command line is put together
//! so that each argument is one again. Both are pure, and run here where the programs are built.
//!
//! Rule: PCU-I12
#![allow(dead_code)]
#[path = "../src/keep/line.rs"]
mod line;
#[path = "../src/keep/sddl.rs"]
mod sddl;
