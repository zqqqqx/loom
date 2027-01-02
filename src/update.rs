//! New versions of Loom itself, from the releases on GitHub. Nothing is downloaded before the player clicks.
use crate::{
    app::App,
    draw::Draw,
    net::{AGENT, Result, read},
    task::Task,
};
use eframe::egui::{self, Align2, ViewportCommand};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::{
    fs,
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::{
        Arc,
        atomic::{AtomicU64, Ordering},
    },
    time::{Duration, Instant},
};

/// Where the newest release is described, and how every address of its files has to begin. Test builds bring their own.
const SOURCE: &str = match option_env!("LOOM_UPDATES") {
    Some(own) => own,
    None => "https://api.github.com/repos/zqqqqx/loom/releases/latest|https://github.com/zqqqqx/loom/releases/",
};
const FILE: &str = "loom.exe";
/// Far more than Loom will ever have, so that a wrong file cannot fill the disk.
const MOST: u64 = 300 << 20;
const PAUSE: Duration = Duration::from_secs(6 * 60 * 60);

#[derive(Clone, PartialEq, Debug)]
pub struct Release {
    version: String,
    url: String,
    sha256: String,
    size: u64,
}

#[derive(Default)]
pub struct Update {
    checked: Option<Instant>,
    checking: Option<Task<Result<Option<Release>>>>,
    found: Option<Release>,
    loading: Option<Task<Result<()>>>,
    got: Arc<AtomicU64>,
    /// The new file is in place, the next start uses it.
    ready: bool,
    /// The player asked, so "up to date" and problems are said too.
    asked: bool,
    text: String,
}

fn number(version: &str) -> Option<[u64; 3]> {
    let mut parts = version.trim_start_matches('v').split('.').map(str::parse);
    let out = [parts.next()?.ok()?, parts.next()?.ok()?, parts.next()?.ok()?];
    parts.next().is_none().then_some(out)
}
/// The release if it is newer than `now` and can be checked after the download.
fn newer(release: &Value, now: &str, from: &str) -> Option<Release> {
    let tag = release["tag_name"].as_str()?;
    if number(tag)? <= number(now)? || release["draft"] == true || release["prerelease"] == true {
        return None;
    }
    let file = release["assets"].as_array()?.iter().find(|a| a["name"].as_str().is_some_and(|n| n.eq_ignore_ascii_case(FILE)))?;
    let (url, sha256) = (file["browser_download_url"].as_str()?, file["digest"].as_str()?.strip_prefix("sha256:")?);
    let size = file["size"].as_u64().filter(|s| (1..=MOST).contains(s))?;
    (url.starts_with(from) && sha256.len() == 64).then(|| Release { version: tag.trim_start_matches('v').into(), url: url.into(), sha256: sha256.to_lowercase(), size })
}
fn check() -> Result<Option<Release>> {
    let (api, from) = SOURCE.split_once('|').expect("two parts in LOOM_UPDATES");
    match read(AGENT.get(api).header("Accept", "application/vnd.github+json").call())? {
        (200, body) => Ok(newer(&body, env!("CARGO_PKG_VERSION"), from)),
        // No release yet.
        (404, _) => Ok(None),
        (status, _) => Err(format!("GitHub answered with {status}")),
    }
}

fn beside(exe: &Path, end: &str) -> PathBuf {
    exe.with_added_extension(end)
}
fn download(r: &Release, to: &Path, got: &AtomicU64) -> Result<()> {
    let response = AGENT.get(&r.url).call().map_err(|e| format!("No connection: {e}"))?;
    if response.status() != 200 {
        return Err(format!("GitHub answered with {}", response.status()));
    }
    let mut reader = response.into_body().into_reader().take(r.size + 1);
    let mut out = fs::File::create(to).map_err(|e| format!("Loom cannot write to its folder: {e}"))?;
    let (mut hash, mut buffer) = (Sha256::new(), vec![0; 64 * 1024]);
    loop {
        let n = reader.read(&mut buffer).map_err(|e| format!("The download broke off: {e}"))?;
        if n == 0 {
            break;
        }
        hash.update(&buffer[..n]);
        out.write_all(&buffer[..n]).map_err(|e| e.to_string())?;
        got.fetch_add(n as u64, Ordering::Relaxed);
    }
    out.sync_all().map_err(|e| e.to_string())?;
    let sum: String = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if sum == r.sha256 && got.load(Ordering::Relaxed) == r.size { Ok(()) } else { Err("The download is damaged, try again".into()) }
}
/// Windows lets a running program be renamed, but not overwritten.
fn swap(exe: &Path, new: &Path) -> Result<()> {
    let old = beside(exe, "old");
    let _ = fs::remove_file(&old);
    fs::rename(exe, &old).map_err(|e| format!("Could not replace Loom: {e}"))?;
    fs::rename(new, exe).map_err(|e| {
        // Without this there would be no Loom left to start.
        let _ = fs::rename(&old, exe);
        format!("Could not replace Loom: {e}")
    })
}
fn install(r: &Release, exe: &Path, got: &AtomicU64) -> Result<()> {
    let new = beside(exe, "new");
    let result = download(r, &new, got).and_then(|()| swap(exe, &new));
    if result.is_err() {
        let _ = fs::remove_file(&new);
    }
    result
}
/// Takes away the version before. It may still be closing.
pub fn clean() {
    std::thread::spawn(|| {
        let Ok(old) = std::env::current_exe().map(|exe| beside(&exe, "old")) else { return };
        for _ in 0..20 {
            if !old.exists() || fs::remove_file(&old).is_ok() {
                return;
            }
            std::thread::sleep(Duration::from_millis(500));
        }
    });
}

impl App {
    pub fn update_asked(&self) -> bool {
        self.update.checked.is_some()
    }
    pub fn check_update(&mut self, ctx: &egui::Context, asked: bool) {
        let u = &mut self.update;
        if u.checking.is_none() && u.loading.is_none() && !u.ready {
            u.asked = asked;
            u.text.clear();
            u.checked = Some(Instant::now());
            u.checking = Some(Task::run(ctx, check));
        }
    }
    pub fn get_update(&mut self, ctx: &egui::Context) {
        let u = &mut self.update;
        let (Some(r), None) = (u.found.clone(), &u.loading) else { return };
        u.text.clear();
        u.got = Arc::default();
        let got = u.got.clone();
        u.loading = Some(Task::run(ctx, move || install(&r, &std::env::current_exe().map_err(|e| e.to_string())?, &got)));
    }
    /// Asks GitHub at the start and every few hours, and takes what came back.
    pub fn watch_update(&mut self, ctx: &egui::Context) {
        if self.update.checked.is_none_or(|t| t.elapsed() > PAUSE) {
            self.check_update(ctx, false);
        }
        let u = &mut self.update;
        match Task::poll(&mut u.checking) {
            Some(Ok(found)) => {
                if found.is_none() && u.asked {
                    u.text = "Loom is up to date".into();
                }
                u.found = found;
            }
            // Without internet nobody wants to read about updates.
            Some(Err(e)) if u.asked => u.text = e,
            _ => {}
        }
        match Task::poll(&mut u.loading) {
            Some(Ok(())) => u.ready = true,
            Some(Err(e)) => u.text = e,
            None => {}
        }
    }
    /// The lower right corner: the version, or what is new.
    pub fn update_corner(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        let (right, y) = (d.w - 48.0, 1028.0);
        let playing = !self.session.games().is_empty();
        let u = &self.update;
        let say = |text: &str, right: f32, alpha: f32| d.text(right, y, Align2::RIGHT_CENTER, 17.0, text, alpha);
        let Some(r) = &u.found else {
            let text = if u.checking.is_some() && u.asked {
                "Looking for updates"
            } else if u.text.is_empty() {
                concat!("Loom ", env!("CARGO_PKG_VERSION"))
            } else {
                &u.text
            };
            let w = d.text_width(17.0, text);
            let hover = d.button("version", "Look for updates", d.rect(right - w - 12.0, y - 20.0, w + 24.0, 40.0), true);
            say(text, right, if hover.hovered() { 1.0 } else { 0.45 });
            if hover.clicked() {
                self.check_update(&ctx, true);
            }
            return;
        };
        if u.ready {
            if playing {
                say(&format!("Loom {} starts next time", r.version), right, 0.74);
                return;
            }
            let (clicked, left) = d.chip("Restart", right, y - 20.0);
            say(&format!("Loom {} is ready", r.version), left - 16.0, 1.0);
            if clicked {
                match std::env::current_exe().and_then(|exe| std::process::Command::new(exe).spawn()) {
                    Ok(_) => ctx.send_viewport_cmd(ViewportCommand::Close),
                    Err(e) => self.update.text = e.to_string(),
                }
            }
        } else if u.loading.is_some() {
            let part = u.got.load(Ordering::Relaxed) as f32 / r.size as f32;
            say(&format!("Downloading Loom {}  ·  {:.0}%", r.version, part.min(1.0) * 100.0), right, 0.74);
            d.painter.rect_filled(d.rect(right - 260.0, y + 16.0, 260.0, 3.0), 0.0, d.white(0.16));
            d.painter.rect_filled(d.rect(right - 260.0, y + 16.0, 260.0 * part.min(1.0), 3.0), 0.0, d.white(1.0));
            ctx.request_repaint_after(Duration::from_millis(100));
        } else {
            let (clicked, left) = d.chip("Download", right, y - 20.0);
            let text = if u.text.is_empty() { format!("Loom {} is available", r.version) } else { u.text.clone() };
            d.painter.with_clip_rect(d.rect(d.w / 2.0 + 120.0, y - 30.0, left - d.w / 2.0 - 120.0, 60.0)).text(d.at(left - 16.0, y), Align2::RIGHT_CENTER, text, egui::FontId::proportional(17.0 * d.s), d.white(1.0));
            if clicked {
                self.get_update(&ctx);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    const FROM: &str = "https://github.com/zqqqqx/loom/releases/";
    fn release(tag: &str, url: &str, digest: Value) -> Value {
        json!({ "tag_name": tag, "assets": [{ "name": "source.zip" }, { "name": "Loom.exe", "browser_download_url": url, "digest": digest, "size": 3 }] })
    }

    #[test]
    fn only_a_newer_release_with_a_checksum_from_the_own_repository_counts() {
        let (good, sum) = (format!("{FROM}download/v0.10.0/Loom.exe"), json!(format!("sha256:{}", "A".repeat(64))));
        let version = |r: Value, now: &str| newer(&r, now, FROM).map(|r| r.version);
        assert_eq!(version(release("v0.10.0", &good, sum.clone()), "0.9.3").as_deref(), Some("0.10.0"));
        for (r, now) in [
            (release("v0.10.0", &good, sum.clone()), "0.10.0"),
            (release("v0.10.0", &good, sum.clone()), "1.0.0"),
            (release("v0.10.0", &good, Value::Null), "0.1.0"),
            (release("v0.10.0", "https://github.com/other/loom/releases/download/v0.10.0/Loom.exe", sum.clone()), "0.1.0"),
            (release("nightly", &good, sum.clone()), "0.1.0"),
            (json!({ "tag_name": "v0.10.0", "assets": [] }), "0.1.0"),
            (json!({ "message": "Not Found" }), "0.1.0"),
        ] {
            assert_eq!(version(r, now), None);
        }
        let mut early = release("v0.10.0", &good, sum);
        early["prerelease"] = true.into();
        assert_eq!(version(early, "0.1.0"), None);
    }

    #[test]
    fn a_damaged_download_changes_nothing_and_a_good_one_takes_its_place() {
        let dir = std::env::temp_dir().join(format!("loom-update-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let exe = dir.join("loom.exe");
        fs::write(&exe, "old").unwrap();
        let mut r = Release { version: "9.0.0".into(), url: crate::net::tests::serve(b"abc"), sha256: "0".repeat(64), size: 3 };
        assert!(install(&r, &exe, &AtomicU64::new(0)).unwrap_err().contains("damaged"));
        assert!(fs::read(&exe).unwrap() == b"old" && !beside(&exe, "new").exists() && !beside(&exe, "old").exists());
        r.sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad".into();
        // Longer than GitHub said is not the file either.
        r.size = 2;
        r.url = crate::net::tests::serve(b"abcd");
        assert!(install(&r, &exe, &AtomicU64::new(0)).is_err());
        r.size = 3;
        r.url = crate::net::tests::serve(b"abc");
        let got = AtomicU64::new(0);
        install(&r, &exe, &got).unwrap();
        assert!(fs::read(&exe).unwrap() == b"abc" && fs::read(beside(&exe, "old")).unwrap() == b"old" && got.into_inner() == 3);
        // The new one cannot be put in place: the old one stays.
        assert!(swap(&exe, &dir.join("missing")).is_err() && fs::read(&exe).unwrap() == b"abc");
        fs::remove_dir_all(dir).unwrap();
    }
}
