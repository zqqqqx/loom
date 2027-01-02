//! Accounts and running games. Work happens on threads, the window only looks at the current state.
use crate::{
    account::{self, Account, Accounts},
    bridge::{self, Line, Said},
    client, game,
    games::{self, Game, Pack, Step},
    logs,
    net::AGENT,
};
use serde_json::json;
use std::{
    collections::HashMap,
    fs,
    path::PathBuf,
    sync::{
        Arc, Mutex, MutexGuard,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
    time::{Duration, Instant},
};

#[derive(Clone, PartialEq, Debug)]
pub enum SignIn {
    Idle,
    Contacting,
    /// Waiting for the player to enter this code on Microsoft's page.
    Code {
        code: String,
        url: String,
    },
}

/// A problem shown until the next action, with the log if that helps.
#[derive(Clone, PartialEq, Debug)]
pub struct Notice {
    pub text: String,
    pub log: Option<PathBuf>,
}

/// 8x8 pixels of a player's face.
pub type Face = Vec<[u8; 4]>;

struct Shared {
    accounts: Mutex<Accounts>,
    sign_in: Mutex<SignIn>,
    games: Mutex<Vec<Game>>,
    notice: Mutex<Option<Notice>>,
    faces: Mutex<HashMap<String, Face>>,
    cancel: AtomicBool,
    /// Games may ask for another account by themselves.
    ask: AtomicBool,
    next: AtomicU64,
    /// Two starts must not download the same files at the same time.
    prepare: Mutex<()>,
    changed: Box<dyn Fn() + Send + Sync>,
}

#[derive(Clone)]
pub struct Session(Arc<Shared>);

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

impl Session {
    pub fn new(changed: impl Fn() + Send + Sync + 'static) -> Self {
        let session = Self(Arc::new(Shared {
            accounts: Mutex::new(Accounts::load()),
            sign_in: Mutex::new(SignIn::Idle),
            games: Mutex::default(),
            notice: Mutex::default(),
            faces: Mutex::default(),
            cancel: AtomicBool::new(false),
            ask: AtomicBool::new(true),
            next: AtomicU64::new(1),
            prepare: Mutex::new(()),
            changed: Box::new(changed),
        }));
        session.load_faces();
        session
    }

    pub fn accounts(&self) -> Accounts {
        lock(&self.0.accounts).clone()
    }
    pub fn sign_in_state(&self) -> SignIn {
        lock(&self.0.sign_in).clone()
    }
    pub fn games(&self) -> Vec<Game> {
        lock(&self.0.games).clone()
    }
    pub fn notice(&self) -> Option<Notice> {
        lock(&self.0.notice).clone()
    }
    pub fn face(&self, uuid: &str) -> Option<Face> {
        lock(&self.0.faces).get(uuid).cloned()
    }
    fn changed(&self) {
        (self.0.changed)();
    }
    pub fn tell(&self, text: impl Into<String>, log: Option<PathBuf>) {
        *lock(&self.0.notice) = Some(Notice { text: text.into(), log });
        self.changed();
    }
    pub fn clear_notice(&self) {
        *lock(&self.0.notice) = None;
    }

    fn edit_accounts(&self, edit: impl FnOnce(&mut Accounts)) {
        let result = {
            let mut all = lock(&self.0.accounts);
            edit(&mut all);
            all.save()
        };
        if let Err(e) = result {
            self.tell(e, None);
        }
        self.send_accounts();
        self.changed();
    }

    pub fn sign_in(&self) {
        if *lock(&self.0.sign_in) != SignIn::Idle {
            return;
        }
        self.0.cancel.store(false, Ordering::Relaxed);
        self.clear_notice();
        *lock(&self.0.sign_in) = SignIn::Contacting;
        self.changed();
        let s = self.clone();
        std::thread::spawn(move || {
            let cancelled = || s.0.cancel.load(Ordering::Relaxed);
            let show = |code: &str, url: &str| {
                *lock(&s.0.sign_in) = SignIn::Code { code: code.into(), url: url.into() };
                s.changed();
            };
            let result = account::sign_in_with_code(&show, &cancelled);
            *lock(&s.0.sign_in) = SignIn::Idle;
            match result {
                Ok(account) => {
                    s.edit_accounts(|all| all.put(account));
                    s.load_faces();
                }
                Err(_) if cancelled() => s.changed(),
                Err(e) => s.tell(e, None),
            }
        });
    }
    pub fn cancel_sign_in(&self) {
        self.0.cancel.store(true, Ordering::Relaxed);
    }
    pub fn sign_out(&self, uuid: &str) {
        self.edit_accounts(|all| all.remove(uuid));
    }
    pub fn set_default(&self, uuid: &str) {
        self.edit_accounts(|all| all.default = uuid.into());
    }

    fn load_faces(&self) {
        let s = self.clone();
        std::thread::spawn(move || {
            for mut a in s.accounts().list {
                if s.face(&a.uuid).is_some() {
                    continue;
                }
                if a.skin.is_empty() {
                    a.skin = account::find_skin(&a);
                }
                if let Some(face) = a.skin.starts_with("https://").then(|| face(&a.skin)).flatten() {
                    lock(&s.0.faces).insert(a.uuid.clone(), face);
                    s.changed();
                }
            }
        });
    }

    fn update(&self, id: u64, edit: impl FnOnce(&mut Game)) {
        if let Some(g) = lock(&self.0.games).iter_mut().find(|g| g.id == id) {
            edit(g);
        }
        self.changed();
    }
    fn stopping(&self, id: u64) -> bool {
        lock(&self.0.games).iter().any(|g| g.id == id && g.step == Step::Stopping)
    }

    /// Starts a pack with an account. Returns the number of the new game.
    pub fn play(&self, pack: &Pack, account: &Account) -> u64 {
        self.clear_notice();
        let id = self.0.next.fetch_add(1, Ordering::Relaxed);
        lock(&self.0.games).push(Game {
            id,
            pack: pack.clone(),
            player: account.name.clone(),
            uuid: account.uuid.clone(),
            since: Instant::now(),
            step: Step::Checking,
            place: "Starting".into(),
            log: PathBuf::new(),
            tail: Arc::default(),
            dir: None,
            pid: None,
            line: Default::default(),
            settings: PathBuf::new(),
        });
        self.changed();
        let (s, pack, account) = (self.clone(), pack.clone(), account.clone());
        std::thread::spawn(move || {
            let result = s.run(id, &pack, &account);
            let stopped = s.stopping(id);
            lock(&s.0.games).retain(|g| g.id != id);
            match result {
                Err(notice) if !stopped => s.tell(notice.text, notice.log),
                _ => s.changed(),
            }
        });
        id
    }

    fn run(&self, id: u64, pack: &Pack, account: &Account) -> std::result::Result<(), Notice> {
        let plain = |text: String| Notice { text, log: None };
        let account = match account::fresh(account) {
            Ok(a) => a,
            Err(e) => {
                if e == account::SIGN_IN_AGAIN {
                    self.edit_accounts(|all| all.list.iter_mut().filter(|a| a.uuid == account.uuid).for_each(Account::expire));
                }
                return Err(plain(e));
            }
        };
        self.edit_accounts(|all| all.put(account.clone()));
        let ready = {
            let _one_at_a_time = lock(&self.0.prepare);
            let progress = |done, total| {
                if self.stopping(id) {
                    return false;
                }
                self.update(id, |g| g.step = Step::Loading { done, total });
                true
            };
            game::prepare(&pack.version, &progress).map_err(plain)?
        };
        if self.stopping(id) {
            return Ok(());
        }
        // The folder is taken in the same step, so two starts cannot get the same one.
        let (dir, number) = {
            let mut games = lock(&self.0.games);
            let taken: Vec<PathBuf> = games.iter().filter_map(|g| g.dir.clone()).collect();
            let (dir, number) = games::choose_dir(&pack.folder, &taken);
            games.iter_mut().filter(|g| g.id == id).for_each(|g| {
                g.dir = Some(dir.clone());
                g.step = Step::Starting;
            });
            (dir, number)
        };
        self.changed();
        if number > 1 {
            games::mirror(&game::pack_dir(&pack.folder), &dir).map_err(plain)?;
        }
        let log = games::new_log(&pack.folder, number).map_err(plain)?;
        fs::create_dir_all(&dir).and_then(|()| fs::write(dir.join("loom-run.txt"), log.to_string_lossy().as_bytes())).map_err(|e| plain(format!("Could not write to the pack folder: {e}")))?;
        let client = if pack.plain { None } else { self.client(id, pack).map_err(plain)? };
        let mut child = game::start(&ready, &account, &dir, &log, pack.memory, client.as_ref(), pack.join.as_ref()).map_err(plain)?;
        let mut tail = Arc::default();
        self.update(id, |g| {
            g.log = log.clone();
            g.pid = Some(child.id());
            g.step = Step::Running;
            tail = g.tail.clone();
        });
        logs::tidy(&self.games().into_iter().map(|g| g.log).collect::<Vec<_>>());
        let status = loop {
            let status = child.try_wait().map_err(|e| plain(e.to_string()))?;
            let place = {
                let mut tail = lock(&tail);
                let added = tail.read(&log);
                let start = tail.lines.len().saturating_sub(added);
                (added > 0).then(|| tail.lines[start..].iter().rev().find_map(|l| logs::place(&l.text)))
            };
            if let Some(place) = place {
                self.update(id, |g| g.place = place.unwrap_or_else(|| std::mem::take(&mut g.place)));
            }
            if let Some(status) = status {
                break status;
            }
            std::thread::sleep(Duration::from_millis(250));
        };
        if status.success() || self.stopping(id) {
            return Ok(());
        }
        let crashed = log.with_extension("crashed.log");
        let log = if fs::rename(&log, &crashed).is_ok() { crashed } else { log };
        Err(Notice { text: format!("{} closed unexpectedly", pack.title), log: Some(log) })
    }

    /// Loom's mod for a game that is about to start, and the connection to it.
    fn client(&self, id: u64, pack: &Pack) -> crate::net::Result<Option<game::Client>> {
        let Some(jar) = client::install(&pack.version)? else { return Ok(None) };
        let (line, settings, folder) = (Line::default(), client::file(&pack.folder), game::pack_dir(&pack.folder));
        let (s, own) = (self.clone(), line.clone());
        let bridge = bridge::open(&line, move |said| match said {
            Said::Connected => s.send_accounts(),
            Said::Switch(uuid) if s.0.ask.load(Ordering::Relaxed) => s.switch(id, &uuid),
            Said::Switch(_) => {}
            Said::Playing(uuid) => {
                let name = lock(&s.0.accounts).list.iter().find(|a| a.uuid == uuid).map(|a| a.name.clone());
                s.update(id, |g| {
                    g.player = name.unwrap_or_default();
                    g.uuid = uuid;
                });
            }
            Said::Music(yes) => crate::music::want(id, &own, yes),
            Said::Saved => s.settings_changed(id),
            Said::Copy(path) => {
                if let Err(e) = copy(&path, &folder) {
                    eprintln!("Could not copy the screenshot: {e}");
                }
            }
        })?;
        self.update(id, |g| {
            g.line = line;
            g.settings.clone_from(&settings);
        });
        Ok(Some(game::Client { jar, settings, bridge }))
    }
    /// Whether games may switch accounts by themselves. Every mod in a game could use that.
    pub fn let_games_ask(&self, yes: bool) {
        self.0.ask.store(yes, Ordering::Relaxed);
        self.send_accounts();
    }
    fn send_accounts(&self) {
        let list = if self.0.ask.load(Ordering::Relaxed) { self.accounts().list } else { Vec::new() };
        let message = bridge::accounts(&list);
        for g in self.games() {
            g.line.send(&message);
        }
    }
    /// Tells every game with the same settings file to read it again, except the one that wrote it.
    pub fn settings_changed(&self, by: u64) {
        let games = self.games();
        let Some(file) = games.iter().find(|g| g.id == by).map(|g| g.settings.clone()) else { return };
        for g in games.iter().filter(|g| g.id != by && g.settings == file) {
            g.line.send(&json!({ "settings": true }));
        }
    }
    /// The launcher itself changed a settings file.
    pub fn settings_written(&self, file: &std::path::Path) {
        for g in self.games().iter().filter(|g| g.settings == file) {
            g.line.send(&json!({ "settings": true }));
        }
    }
    /// Gives a running game another account. It leaves the server and joins it again by itself.
    pub fn switch(&self, id: u64, uuid: &str) {
        let Some(account) = lock(&self.0.accounts).list.iter().find(|a| a.uuid == uuid).cloned() else { return };
        let s = self.clone();
        std::thread::spawn(move || {
            let result = account::fresh(&account);
            let Some(line) = s.games().into_iter().find(|g| g.id == id).map(|g| g.line) else { return };
            match result {
                Ok(a) => {
                    s.edit_accounts(|all| all.put(a.clone()));
                    line.send(&bridge::session(&a));
                }
                Err(e) => {
                    line.send(&json!({ "problem": e }));
                }
            }
        });
    }

    /// Closes the game like its own X button. A second call ends it by force.
    pub fn stop(&self, id: u64) {
        let Some(game) = self.games().into_iter().find(|g| g.id == id) else {
            return;
        };
        let again = game.step == Step::Stopping;
        self.update(id, |g| g.step = Step::Stopping);
        let Some(pid) = game.pid else { return };
        if again || !games::close_windows(pid) {
            let _ = std::process::Command::new("taskkill").args(["/F", "/PID", &pid.to_string()]).output();
        }
    }
}

/// Cuts the face with its hat layer out of a skin.
fn face(url: &str) -> Option<Face> {
    let bytes = AGENT.get(url).call().ok()?.body_mut().read_to_vec().ok()?;
    cut_face(&image::load_from_memory(&bytes).ok()?.to_rgba8())
}
fn cut_face(skin: &image::RgbaImage) -> Option<Face> {
    if skin.width() != 64 || skin.height() < 32 {
        return None;
    }
    let pixel = |i: u32| {
        let (x, y) = (8 + i % 8, 8 + i / 8);
        let hat = skin.get_pixel(x + 32, y).0;
        if hat[3] > 127 { hat } else { skin.get_pixel(x, y).0 }
    };
    Some((0..64).map(pixel).map(|[r, g, b, _]| [r, g, b, 255]).collect())
}

/// Puts a picture of this pack into the clipboard. Other files are none of a game's business.
pub fn copy(path: &std::path::Path, folder: &std::path::Path) -> Result<(), String> {
    let text = |e: std::io::Error| e.to_string();
    if !path.canonicalize().map_err(text)?.starts_with(folder.canonicalize().map_err(text)?) {
        return Err("not in this pack".into());
    }
    let image = image::open(path).map_err(|e| e.to_string())?.into_rgba8();
    let (width, height) = (image.width() as usize, image.height() as usize);
    let data = arboard::ImageData { width, height, bytes: image.into_raw().into() };
    arboard::Clipboard::new().and_then(|mut c| c.set_image(data)).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_game_cannot_read_other_folders_into_the_clipboard() {
        let (pack, other) = (game::pack_dir("copy"), game::pack_dir("copy-other"));
        std::fs::create_dir_all(&pack).unwrap();
        std::fs::create_dir_all(&other).unwrap();
        std::fs::write(other.join("a.png"), "x").unwrap();
        assert!(copy(&other.join("a.png"), &pack).unwrap_err().contains("not in this pack"));
        assert!(copy(&pack.join("../copy-other/a.png"), &pack).unwrap_err().contains("not in this pack"));
        assert!(copy(&pack.join("missing.png"), &pack).is_err());
    }

    #[test]
    fn faces_show_the_hat_where_there_is_one() {
        let mut skin = image::RgbaImage::new(64, 64);
        skin.put_pixel(8, 8, image::Rgba([1, 2, 3, 255]));
        skin.put_pixel(9, 8, image::Rgba([1, 2, 3, 255]));
        skin.put_pixel(41, 8, image::Rgba([9, 9, 9, 255]));
        let face = cut_face(&skin).unwrap();
        assert_eq!((face.len(), face[0], face[1]), (64, [1, 2, 3, 255], [9, 9, 9, 255]));
        assert!(cut_face(&image::RgbaImage::new(16, 16)).is_none());
    }
}
