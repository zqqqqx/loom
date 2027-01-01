//! Game logs: reading lines while the game writes them, and the list of earlier ones.
use crate::game;
use std::{
    fs,
    io::{Read, Seek, SeekFrom},
    path::{Path, PathBuf},
};
use windows_sys::Win32::System::SystemInformation::GetLocalTime;

const KEEP: usize = 30;
const MAX_LINES: usize = 20_000;

#[derive(Clone, Copy, PartialEq, PartialOrd, Debug)]
pub enum Level {
    Info,
    Warning,
    Error,
}

#[derive(Clone, PartialEq, Debug)]
pub struct Line {
    /// Empty for lines that belong to the one before, such as a stack trace.
    pub time: String,
    pub level: Level,
    pub text: String,
}

/// Splits `[18:41:07] [Render thread/INFO]: text`.
fn parse(raw: &str, before: Level) -> Line {
    let split = raw.strip_prefix('[').and_then(|r| {
        let (time, rest) = r.split_once("] [")?;
        let (source, text) = rest.split_once("]: ")?;
        Some((time, source.rsplit('/').next()?, text))
    });
    let Some((time, level, text)) = split else {
        return Line {
            time: String::new(),
            level: before,
            text: raw.into(),
        };
    };
    let level = match level {
        "WARN" => Level::Warning,
        "ERROR" | "FATAL" => Level::Error,
        _ => Level::Info,
    };
    Line {
        time: time.into(),
        level,
        text: text.into(),
    }
}

/// Where the player is now, if this line says so. Chat lines start with `[CHAT]`, so nobody can fake a place.
pub fn place(text: &str) -> Option<String> {
    if let Some(server) = text.strip_prefix("Connecting to ") {
        return Some(server.split(',').next().unwrap_or(server).trim().into());
    }
    let menu = [
        "Client disconnected with reason",
        "Stopping server",
        "Sound engine started",
    ];
    if text.starts_with("Starting integrated") {
        Some("Singleplayer".into())
    } else {
        menu.iter()
            .any(|m| text.starts_with(m))
            .then(|| "Main menu".into())
    }
}

/// Follows a growing log file.
#[derive(Default)]
pub struct Tail {
    position: u64,
    rest: Vec<u8>,
    pub lines: Vec<Line>,
}

impl Tail {
    /// Reads what is new and returns how many lines were added.
    pub fn read(&mut self, path: &Path) -> usize {
        let mut new = Vec::new();
        let result = fs::File::open(path).and_then(|mut f| {
            f.seek(SeekFrom::Start(self.position))?;
            f.read_to_end(&mut new)
        });
        if result.is_err() {
            return 0;
        }
        self.position += new.len() as u64;
        self.rest.extend(new);
        let Some(end) = self.rest.iter().rposition(|b| *b == b'\n') else {
            return 0;
        };
        let complete: Vec<u8> = self.rest.drain(..=end).collect();
        let before = self.lines.len();
        for raw in String::from_utf8_lossy(&complete).lines() {
            let level = self.lines.last().map_or(Level::Info, |l| l.level);
            self.lines.push(parse(raw.trim_end(), level));
        }
        let added = self.lines.len() - before;
        if self.lines.len() > MAX_LINES {
            self.lines.drain(..MAX_LINES / 2);
        }
        added
    }
}

pub fn folder() -> PathBuf {
    game::root().join("logs")
}

/// Local date and time as `2027-01-01_18-41-07`.
pub fn stamp() -> String {
    // SAFETY: GetLocalTime only fills the struct it returns.
    let t = unsafe {
        let mut t = std::mem::zeroed();
        GetLocalTime(&mut t);
        t
    };
    format!(
        "{:04}-{:02}-{:02}_{:02}-{:02}-{:02}",
        t.wYear, t.wMonth, t.wDay, t.wHour, t.wMinute, t.wSecond
    )
}

/// An earlier run.
#[derive(Clone, PartialEq, Debug)]
pub struct Past {
    pub path: PathBuf,
    pub pack: String,
    pub when: String,
    pub crashed: bool,
}

/// File names are `date_time_pack_number.log`, or `.crashed.log` after a crash.
fn past(path: PathBuf, today: &str) -> Option<Past> {
    let name = path.file_name()?.to_str()?.strip_suffix(".log")?.to_owned();
    let (name, crashed) = name
        .strip_suffix(".crashed")
        .map_or((name.as_str(), false), |n| (n, true));
    let mut parts = name.splitn(3, '_');
    let (date, time, rest) = (parts.next()?, parts.next()?, parts.next()?);
    let pack = rest
        .rsplit_once('_')
        .map_or(rest, |(pack, _)| pack)
        .to_owned();
    let day = if today.starts_with(date) {
        "Today"
    } else {
        date
    };
    Some(Past {
        when: format!("{day}, {}", time.get(..5)?.replace('-', ":")),
        pack,
        crashed,
        path,
    })
}

/// Newest first, without the ones that are still being written.
pub fn earlier(running: &[PathBuf]) -> Vec<Past> {
    let today = stamp();
    let mut files: Vec<PathBuf> = fs::read_dir(folder())
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .collect();
    files.sort();
    files
        .into_iter()
        .rev()
        .filter(|p| !running.contains(p))
        .filter_map(|p| past(p, &today))
        .collect()
}

/// Deletes all but the newest logs. Only files with Loom's own naming are touched.
pub fn tidy(running: &[PathBuf]) {
    for old in earlier(running).iter().skip(KEEP) {
        let _ = fs::remove_file(&old.path);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stack_traces_keep_the_level_of_their_message() {
        let path = std::env::temp_dir().join(format!("loom-log-{}", std::process::id()));
        fs::write(&path, "[18:41:07] [Render thread/ERROR]: broken\n\tat a.b.c\n[18:41:08] [main/INFO]: fine\nhalf").unwrap();
        let mut tail = Tail::default();
        assert_eq!(tail.read(&path), 3);
        assert_eq!(
            tail.lines.iter().map(|l| l.level).collect::<Vec<_>>(),
            [Level::Error, Level::Error, Level::Info]
        );
        assert_eq!(
            (
                tail.lines[0].time.as_str(),
                tail.lines[0].text.as_str(),
                tail.lines[1].time.as_str()
            ),
            ("18:41:07", "broken", "")
        );
        fs::OpenOptions::new()
            .append(true)
            .open(&path)
            .and_then(|mut f| std::io::Write::write_all(&mut f, b" done\n"))
            .unwrap();
        assert_eq!(tail.read(&path), 1);
        assert_eq!(tail.lines[3].text, "half done");
        fs::remove_file(path).unwrap();
    }

    #[test]
    fn places_come_from_the_game_and_not_from_chat() {
        assert_eq!(
            place("Connecting to play.example.net, 25565").as_deref(),
            Some("play.example.net")
        );
        assert_eq!(
            place("Starting integrated minecraft server version 26.3").as_deref(),
            Some("Singleplayer")
        );
        assert_eq!(
            place("Client disconnected with reason: Quitting").as_deref(),
            Some("Main menu")
        );
        assert_eq!(place("[CHAT] Connecting to fake.net, 1"), None);
    }

    #[test]
    fn file_names_become_readable() {
        let p = past(
            "x/2027-01-01_18-41-07_fabric-26.3_2.crashed.log".into(),
            "2027-01-01_20-00-00",
        )
        .unwrap();
        assert_eq!(
            (p.pack.as_str(), p.when.as_str(), p.crashed),
            ("fabric-26.3", "Today, 18:41", true)
        );
        assert_eq!(
            past("x/2026-12-30_08-01-07_pvp_1.log".into(), "2027-01-01")
                .unwrap()
                .when,
            "2026-12-30, 08:01"
        );
        assert!(past("x/notes.txt".into(), "").is_none());
    }
}
