//! `tracelogging`, which MXC uses, links `OneCore_apiset`, a library only Microsoft's own toolchain has. What it takes from
//! there is in advapi32 too, which is linked anyway, so an empty library of that name is enough.
use std::{env, fs, path::Path};

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if env::var("CARGO_CFG_WINDOWS").is_ok() && env::var("CARGO_CFG_TARGET_ENV").as_deref() == Ok("gnu") {
        let out = env::var("OUT_DIR").expect("cargo sets it");
        fs::write(Path::new(&out).join("libOneCore_apiset.a"), "!<arch>\n").expect("the build folder can be written");
        println!("cargo:rustc-link-search=native={out}");
    }
}
