//! Running games. Each has its own thread, several can run at once, also from the same pack.
use crate::{
    game,
    logs::{self, Tail},
    net::Result,
};
use std::{
    fs,
    os::windows::{fs::OpenOptionsExt as _, process::CommandExt as _},
    path::{Path, PathBuf},
    process::Command,
    sync::{Arc, Mutex},
    time::Instant,
};
use windows_sys::Win32::{
    Foundation::{HWND, LPARAM},
    UI::WindowsAndMessaging::{EnumWindows, GetWindowThreadProcessId, IsWindowVisible, PostMessageW, WM_CLOSE},
};

/// A pack that can be started.
#[derive(Clone, PartialEq, Debug)]
pub struct Pack {
    pub title: String,
    pub folder: String,
    pub version: String,
    /// Place in the list of islands.
    pub island: usize,
    /// Gigabytes, 0 for automatic.
    pub memory: u32,
    /// Without Loom's own mod.
    pub plain: bool,
    /// Where to go right after the start.
    pub join: Option<crate::worlds::Join>,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Step {
    Checking,
    Loading { done: u64, total: u64 },
    Starting,
    Running,
    Stopping,
}

#[derive(Clone)]
pub struct Game {
    pub id: u64,
    pub pack: Pack,
    pub player: String,
    pub uuid: String,
    pub since: Instant,
    pub step: Step,
    pub place: String,
    pub log: PathBuf,
    pub tail: Arc<Mutex<Tail>>,
    /// Folder the game runs in, set once it is chosen.
    pub dir: Option<PathBuf>,
    pub pid: Option<u32>,
    /// To Loom's mod in the game.
    pub line: crate::bridge::Line,
    /// Settings file the mod uses.
    pub settings: PathBuf,
}

/// Shared with every instance of a pack.
const SHARED: [&str; 5] = ["mods", "saves", "resourcepacks", "shaderpacks", "screenshots"];
/// Copied from the pack at every start, so a second instance begins with the same settings.
const COPIED: [&str; 3] = ["options.txt", "servers.dat", "config"];

/// Whether a game still writes the log that was started in `dir`. Also true for games a previous Loom started.
fn in_use(dir: &Path) -> bool {
    let Ok(log) = fs::read_to_string(dir.join("loom-run.txt")) else {
        return false;
    };
    let sharing_violation = 32;
    fs::OpenOptions::new().read(true).share_mode(0).open(log).is_err_and(|e| e.raw_os_error() == Some(sharing_violation))
}

/// The pack folder for the first instance, `runs/<pack>-2` and so on for the others.
pub fn choose_dir(pack: &str, taken: &[PathBuf]) -> (PathBuf, usize) {
    let dir = |n: usize| {
        if n == 1 { game::pack_dir(pack) } else { game::root().join("runs").join(format!("{pack}-{n}")) }
    };
    let n = (1..).find(|n| !taken.contains(&dir(*n)) && !in_use(&dir(*n))).expect("endless range");
    (dir(n), n)
}

pub fn copy_all(from: &Path, to: &Path) -> std::io::Result<()> {
    if !from.is_dir() {
        return fs::copy(from, to).map(|_| ());
    }
    fs::create_dir_all(to)?;
    for entry in fs::read_dir(from)? {
        let entry = entry?;
        copy_all(&entry.path(), &to.join(entry.file_name()))?;
    }
    Ok(())
}

/// Makes `dir` a second home of `pack`: worlds and mods are the same ones, settings are a copy.
pub fn mirror(pack: &Path, dir: &Path) -> Result<()> {
    let fail = |e: std::io::Error| format!("Could not prepare a second instance: {e}");
    fs::create_dir_all(dir).map_err(fail)?;
    for name in SHARED {
        let (target, link) = (pack.join(name), dir.join(name));
        fs::create_dir_all(&target).map_err(fail)?;
        if link.exists() {
            continue;
        }
        // A junction needs no admin rights, unlike a symbolic link.
        let made = Command::new("cmd").args(["/c", "mklink", "/J"]).arg(&link).arg(&target).creation_flags(game::CREATE_NO_WINDOW).output().map_err(fail)?;
        if !made.status.success() {
            return Err(format!("Could not share the folder {name} with the second instance"));
        }
    }
    for name in COPIED {
        let from = pack.join(name);
        if from.exists() {
            copy_all(&from, &dir.join(name)).map_err(fail)?;
        }
    }
    Ok(())
}

/// Asks the windows of a process to close, like clicking the X. The game then saves the world.
pub fn close_windows(pid: u32) -> bool {
    struct Search {
        pid: u32,
        found: bool,
    }
    unsafe extern "system" fn visit(window: HWND, search: LPARAM) -> i32 {
        // SAFETY: `search` is the pointer passed to EnumWindows below and lives until it returns.
        unsafe {
            let search = &mut *(search as *mut Search);
            let mut pid = 0;
            GetWindowThreadProcessId(window, &mut pid);
            if pid == search.pid && IsWindowVisible(window) != 0 {
                search.found |= PostMessageW(window, WM_CLOSE, 0, 0) != 0;
            }
        }
        1
    }
    let mut search = Search { pid, found: false };
    // SAFETY: EnumWindows calls `visit` only during this call.
    unsafe { EnumWindows(Some(visit), &raw mut search as LPARAM) };
    search.found
}

pub fn new_log(pack: &str, number: usize) -> Result<PathBuf> {
    let folder = logs::folder();
    fs::create_dir_all(&folder).map_err(|e| format!("Could not create the log folder: {e}"))?;
    Ok(folder.join(format!("{}_{pack}_{number}.log", logs::stamp())))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_second_instance_shares_worlds_and_copies_settings() {
        let base = std::env::temp_dir().join(format!("loom-mirror-{}", std::process::id()));
        let (pack, run) = (base.join("pack"), base.join("run"));
        fs::create_dir_all(pack.join("config/mod")).unwrap();
        fs::write(pack.join("options.txt"), "fov:1").unwrap();
        fs::write(pack.join("config/mod/a.json"), "{}").unwrap();
        mirror(&pack, &run).unwrap();
        fs::write(run.join("saves/world.dat"), "w").unwrap();
        assert_eq!(fs::read_to_string(pack.join("saves/world.dat")).unwrap(), "w");
        fs::write(run.join("options.txt"), "fov:2").unwrap();
        assert_eq!(fs::read_to_string(pack.join("options.txt")).unwrap(), "fov:1");
        mirror(&pack, &run).unwrap();
        assert_eq!(fs::read_to_string(run.join("options.txt")).unwrap(), "fov:1");
        assert!(run.join("config/mod/a.json").exists());
        // Junctions first, so that deleting the test folder cannot reach through them.
        SHARED.iter().for_each(|s| fs::remove_dir(run.join(s)).unwrap());
        fs::remove_dir_all(base).unwrap();
    }

    #[test]
    fn a_folder_is_busy_while_its_log_is_open() {
        let dir = std::env::temp_dir().join(format!("loom-busy-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let log = dir.join("x.log");
        assert!(!in_use(&dir));
        fs::write(dir.join("loom-run.txt"), log.to_str().unwrap()).unwrap();
        let open = fs::File::create(&log).unwrap();
        assert!(in_use(&dir));
        drop(open);
        assert!(!in_use(&dir));
        fs::remove_dir_all(dir).unwrap();
    }
}
