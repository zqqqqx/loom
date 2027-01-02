//! Worlds, servers and screenshots of a pack, with a button that goes straight there.
use crate::{app::App, draw::Draw, game, islands, task::Task};
use eframe::egui::{self, Align2};
use std::{
    fs,
    io::Read as _,
    path::{Path, PathBuf},
    time::SystemTime,
};

/// Where a game goes right after its start.
#[derive(Clone, PartialEq, Debug)]
pub enum Join {
    /// Folder of a world.
    World(String),
    /// Address of a server.
    Server(String),
}
impl Join {
    pub fn args(&self) -> [&str; 2] {
        match self {
            Self::World(folder) => ["--quickPlaySingleplayer", folder],
            Self::Server(address) => ["--quickPlayMultiplayer", address],
        }
    }
}

#[derive(Clone, PartialEq, Debug)]
pub struct Place {
    pub name: String,
    /// "Yesterday", or the address of a server.
    pub text: String,
    pub icon: String,
    pub join: Join,
}
#[derive(Default)]
pub struct Places {
    worlds: Vec<Place>,
    servers: Vec<Place>,
    pictures: Vec<PathBuf>,
}

/// Minecraft's data files are packed or not, depending on the file.
fn data(path: &Path) -> Option<islands::Nbt> {
    let bytes = fs::read(path).ok().filter(|b| b.len() < 16 << 20)?;
    if !bytes.starts_with(&[0x1f, 0x8b]) {
        return islands::nbt(&bytes);
    }
    let mut open = Vec::new();
    flate2::read::GzDecoder::new(&*bytes).take(64 << 20).read_to_end(&mut open).ok()?;
    islands::nbt(&open)
}
fn ago(time: SystemTime) -> String {
    let minutes = time.elapsed().unwrap_or_default().as_secs() / 60;
    match minutes {
        0..=59 => "Played just now".into(),
        60..=119 => "Played an hour ago".into(),
        120..=1439 => format!("Played {} hours ago", minutes / 60),
        1440..=2879 => "Played yesterday".into(),
        _ => format!("Played {} days ago", minutes / 1440),
    }
}
fn worlds(dir: &Path) -> Vec<Place> {
    let mut all: Vec<(SystemTime, Place)> = fs::read_dir(dir.join("saves"))
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|e| {
            let played = fs::metadata(e.path().join("level.dat")).and_then(|m| m.modified()).ok()?;
            let folder = e.file_name().into_string().ok()?;
            let name = data(&e.path().join("level.dat")).and_then(|d| Some(d.get("Data")?.get("LevelName")?.text()?.to_owned())).filter(|n| !n.trim().is_empty());
            let icon = e.path().join("icon.png");
            Some((played, Place { name: name.unwrap_or_else(|| folder.clone()), text: ago(played), icon: if icon.exists() { icon.display().to_string() } else { String::new() }, join: Join::World(folder) }))
        })
        .collect();
    all.sort_by_key(|(played, _)| std::cmp::Reverse(*played));
    all.into_iter().map(|(_, p)| p).collect()
}
fn servers(dir: &Path) -> Vec<Place> {
    let list = data(&dir.join("servers.dat"));
    let list = list.as_ref().and_then(|d| d.get("servers")?.list()).unwrap_or_default();
    list.iter()
        .filter(|s| s.get("hidden").and_then(|h| h.number()) != Some(1))
        .filter_map(|s| {
            let address = s.get("ip")?.text()?.trim().to_owned();
            // An address must not turn into another option of the game.
            (!address.is_empty() && !address.starts_with('-')).then(|| Place { name: s.get("name").and_then(|n| n.text()).filter(|n| !n.trim().is_empty()).unwrap_or(&address).to_owned(), text: address.clone(), icon: String::new(), join: Join::Server(address) })
        })
        .collect()
}
fn pictures(dir: &Path) -> Vec<PathBuf> {
    let mut all: Vec<(SystemTime, PathBuf)> = fs::read_dir(dir.join("screenshots"))
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| e.path().extension().is_some_and(|x| x.eq_ignore_ascii_case("png")))
        .filter_map(|e| Some((e.metadata().ok()?.modified().ok()?, e.path())))
        .collect();
    all.sort();
    all.into_iter().rev().map(|(_, p)| p).collect()
}
impl Places {
    /// Only for trying it out without a mouse.
    pub fn first_world(&self) -> Option<Join> {
        self.worlds.first().map(|w| w.join.clone())
    }
}
pub fn places(dir: &Path) -> Places {
    Places { worlds: worlds(dir), servers: servers(dir), pictures: pictures(dir) }
}

impl App {
    /// Reads the folder once per visit of a tab, in the background.
    fn places(&mut self, ctx: &egui::Context) {
        if let Some(found) = Task::poll(&mut self.inside.looking) {
            self.inside.places = Some(found);
        }
        if self.inside.places.is_none() && self.inside.looking.is_none() {
            let dir = game::pack_dir(self.folder());
            self.inside.looking = Some(Task::run(ctx, move || places(&dir)));
        }
    }
    fn wheel(&mut self, d: &Draw, area: egui::Rect, height: f32, shown: f32) {
        if d.ui.rect_contains_pointer(area) {
            let wheel = d.painter.ctx().input(|i| i.smooth_scroll_delta().y) / d.s;
            self.inside.scroll = (self.inside.scroll - wheel).clamp(0.0, (height - shown).max(0.0));
        }
    }

    pub fn worlds_tab(&mut self, d: &Draw, x: f32, w: f32) {
        self.places(d.painter.ctx());
        let Some(places) = self.inside.places.take() else { return };
        let area = d.rect(x - 16.0, 290.0, w + 32.0, 690.0);
        let l = d.clipped(area);
        let top = 300.0;
        let mut y = top - self.inside.scroll;
        let mut go = None;
        for (title, list, none) in [("Worlds", &places.worlds, "No worlds yet"), ("Servers", &places.servers, "No servers yet. Add them in the game")] {
            l.strong(x, y + 24.0, title);
            y += 52.0;
            if list.is_empty() {
                l.text(x, y + 20.0, Align2::LEFT_CENTER, 20.0, none, 0.66);
                y += 52.0;
            }
            for (i, p) in list.iter().enumerate() {
                if (200.0..990.0).contains(&y) {
                    let rect = d.rect(x - 16.0, y, w + 32.0, 72.0);
                    let hover = d.ui.rect_contains_pointer(rect.intersect(area));
                    if hover {
                        l.fill(rect, 0.06);
                    }
                    let picture = if p.icon.is_empty() { None } else { self.icons.file(d.painter.ctx(), &p.icon, 96) };
                    l.face(picture, &p.name, x, y + 12.0, 48.0);
                    l.short_strong(x + 68.0, y + 26.0, &p.name, w - 220.0);
                    l.short_text(x + 68.0, y + 52.0, 17.0, if p.text == p.name { "Server" } else { &p.text }, w - 220.0, 0.66);
                    // The whole line can be clicked, the button says what happens.
                    let clicked = l.button((title, i), &format!("Play {}", p.name), rect, true).clicked();
                    if (hover && l.chip("Play", x + w, y + 16.0).0) || clicked {
                        go = Some(p.join.clone());
                    }
                }
                y += 72.0;
            }
            y += 24.0;
        }
        self.wheel(d, area, y + self.inside.scroll - top, 670.0);
        self.inside.places = Some(places);
        if go.is_some() {
            self.show_page(crate::app::Page::Home);
            self.play_at(go);
        }
    }

    pub fn pictures_tab(&mut self, d: &Draw, x: f32, w: f32) {
        let ctx = d.painter.ctx().clone();
        self.places(&ctx);
        let Some(places) = self.inside.places.take() else { return };
        let dir = game::pack_dir(self.folder());
        let area = d.rect(x - 8.0, 290.0, w + 16.0, 640.0);
        let l = d.clipped(area);
        let (gap, top) = (16.0, 300.0);
        let cw = (w - 2.0 * gap) / 3.0;
        let ch = (cw * 9.0 / 16.0).round();
        if places.pictures.is_empty() {
            d.text(x, 326.0, Align2::LEFT_CENTER, 20.0, "No screenshots yet. F2 takes one in the game", 0.66);
        }
        for (i, path) in places.pictures.iter().enumerate() {
            let (cx, cy) = (x + (i % 3) as f32 * (cw + gap), top - self.inside.scroll + (i / 3) as f32 * (ch + gap));
            // Only what can be seen is loaded.
            if cy + ch < 280.0 || cy > 940.0 {
                continue;
            }
            let rect = d.rect(cx, cy, cw, ch);
            l.fill(rect, 0.07);
            if let Some(t) = self.icons.file(&ctx, &path.display().to_string(), 480) {
                l.image(t, rect);
            }
            let hover = d.ui.rect_contains_pointer(rect.intersect(area));
            let name = path.file_stem().unwrap_or_default().to_string_lossy().into_owned();
            let opens = l.button(("picture", i), &name, rect, true).clicked();
            if hover {
                l.painter.rect_stroke(rect, 2.0 * d.s, egui::Stroke::new(2.0 * d.s, d.white(1.0)), egui::StrokeKind::Inside);
                if l.chip("Copy", cx + cw - 12.0, cy + ch - 52.0).0 {
                    let (path, dir) = (path.clone(), dir.clone());
                    self.inside.message = "Copied".into();
                    std::thread::spawn(move || crate::session::copy(&path, &dir));
                    continue;
                }
            }
            if opens {
                crate::app::open(path);
            }
        }
        self.wheel(d, area, places.pictures.len().div_ceil(3) as f32 * (ch + gap), 630.0);
        self.inside.places = Some(places);
        d.short_text(x, 980.0, 20.0, &self.inside.message.clone(), w - 220.0, 0.66);
        if d.secondary("folder", "Open folder", d.rect(x + w - 160.0, 952.0, 160.0, 56.0), true).clicked() {
            let folder = dir.join("screenshots");
            let _ = fs::create_dir_all(&folder);
            crate::app::open(folder);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write as _;

    fn text(out: &mut Vec<u8>, name: &str, value: &str) {
        out.push(8);
        for s in [name, value] {
            out.extend((s.len() as u16).to_be_bytes());
            out.extend(s.as_bytes());
        }
    }

    #[test]
    fn worlds_and_servers_are_found_with_their_names() {
        let dir = game::pack_dir("places");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join("saves/New World (1)")).unwrap();
        fs::create_dir_all(dir.join("saves/broken")).unwrap();
        fs::create_dir_all(dir.join("saves/no world")).unwrap();
        // { Data: { LevelName: "Mein Haus" } }, packed
        let mut level = vec![10, 0, 0, 10, 0, 4];
        level.extend(b"Data");
        text(&mut level, "LevelName", "Mein Haus");
        level.extend([0, 0]);
        let mut zip = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast());
        zip.write_all(&level).unwrap();
        fs::write(dir.join("saves/New World (1)/level.dat"), zip.finish().unwrap()).unwrap();
        fs::write(dir.join("saves/broken/level.dat"), "nothing").unwrap();
        // { servers: [ {ip, name}, {ip}, {ip} ] }, not packed
        let mut list = vec![10, 0, 0, 9, 0, 7];
        list.extend(b"servers");
        list.extend([10, 0, 0, 0, 3]);
        text(&mut list, "ip", "play.example.net");
        text(&mut list, "name", "Example");
        list.push(0);
        text(&mut list, "ip", "10.0.0.1");
        list.push(0);
        text(&mut list, "ip", "--demo");
        list.extend([0, 0]);
        fs::write(dir.join("servers.dat"), list).unwrap();

        let found = places(&dir);
        let mut names: Vec<_> = found.worlds.iter().map(|w| (w.name.as_str(), w.join.args())).collect();
        names.sort_unstable();
        assert_eq!(names, [("Mein Haus", ["--quickPlaySingleplayer", "New World (1)"]), ("broken", ["--quickPlaySingleplayer", "broken"])]);
        assert_eq!(found.servers.iter().map(|s| (s.name.as_str(), s.join.args()[1])).collect::<Vec<_>>(), [("Example", "play.example.net"), ("10.0.0.1", "10.0.0.1")]);
        fs::remove_dir_all(dir).unwrap();
    }
}
