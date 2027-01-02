//! Puts the finished game mod into the launcher. Build it first with `gradlew build` in `client/`, without it Loom works too.
use std::{env, fs, path::Path};

fn main() {
    let out = env::var("OUT_DIR").expect("set by cargo");
    for game in ["26.3", "26.4.1"] {
        let libs = format!("client/build/{game}/libs");
        println!("cargo:rerun-if-changed={libs}");
        let jar = fs::read_dir(&libs).into_iter().flatten().flatten().map(|e| e.path()).find(|p| p.extension().is_some_and(|x| x == "jar") && !p.to_string_lossy().contains("sources"));
        let bytes = jar.and_then(|p| fs::read(p).ok()).unwrap_or_default();
        if bytes.is_empty() {
            println!("cargo:warning=The mod for Minecraft {game} is not built, this launcher will not have it");
        }
        fs::write(Path::new(&out).join(format!("{game}.jar")), bytes).expect("write to OUT_DIR");
    }
}
