//! Pages around modpack files: sharing a pack and finding packs on Modrinth.
use crate::{
    app::{App, Page},
    draw::Draw,
    export::{self, Shared},
    game, import,
    modrinth::{self, Hit},
    net::{self, File, Result},
    packs::{self, Source, Take},
    task::Task,
};
use eframe::egui::{self, Align2, Color32};
use std::{
    path::PathBuf,
    time::{Duration, Instant},
};

/// State of the share page.
pub struct Share {
    take: Take,
    saving: Option<Task<Option<Result<(PathBuf, Shared)>>>>,
    done: Option<Result<(PathBuf, Shared)>>,
}
impl Default for Share {
    fn default() -> Self {
        Self { take: Take { settings: true, mod_settings: true, packs: true, servers: false, worlds: false, client: false }, saving: None, done: None }
    }
}

/// State of the modpack search.
#[derive(Default)]
pub struct Finder {
    text: String,
    typed: Option<Instant>,
    hits: Vec<Hit>,
    searching: Option<Task<(String, Result<Vec<Hit>>)>>,
    getting: Option<Task<Result<Source>>>,
    message: String,
    scroll: f32,
}

fn mega(bytes: u64) -> String {
    format!("{:.1} MB", bytes as f32 / 1_048_576.0)
}

impl App {
    pub fn open_share(&mut self) {
        // The list has to match the files before they are packed.
        let problem = self.packs.get_mut(self.current).and_then(|(folder, pack)| packs::sync(folder, pack).err());
        self.share = Share { done: problem.map(Err), ..Share::default() };
        self.show_page(Page::Share);
    }

    /// Saves the pack to `to`, or asks where.
    pub fn save_share(&mut self, ctx: &egui::Context, to: Option<PathBuf>) {
        let Some((folder, pack)) = self.packs.get(self.current).cloned() else { return };
        let (take, loader) = (self.share.take, self.meta.loader.clone());
        self.share.done = None;
        self.share.saving = Some(Task::run(ctx, move || {
            let name: String = pack.title.chars().map(|c| if r#"<>:"/\|?*"#.contains(c) || c.is_control() { '-' } else { c }).collect();
            let to = to.or_else(|| rfd::FileDialog::new().set_file_name(format!("{name}.mrpack")).add_filter("Modpack", &["mrpack"]).save_file())?;
            Some(export::mrpack(&folder, &pack, take, &loader, &to).map(|s| (to, s)))
        }));
    }

    pub fn share_page(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        let Some((_, pack)) = self.packs.get(self.current) else { return };
        d.pixel("Share", x, 136.0, 8.0, false, Color32::WHITE);
        d.short_text(x, 238.0, 20.0, &format!("{}, Minecraft {}. One file that every launcher can open.", pack.title, pack.version), w, 0.66);
        let busy = self.share.saving.is_some();
        let rows: [(&str, &str, fn(&mut Take) -> &mut bool); 4] = [
            ("Game settings", "Video, sound, controls", |t| &mut t.settings),
            ("Mod settings", "Files that may hold private data are left out", |t| &mut t.mod_settings),
            ("Resource packs and shaders", "Everything in their folders", |t| &mut t.packs),
            ("Servers", "Your server list", |t| &mut t.servers),
        ];
        d.strong(x, 304.0, "Mods");
        d.text(x, 330.0, Align2::LEFT_CENTER, 17.0, "Always included, also the ones that are off", 0.66);
        for (i, (title, text, part)) in rows.into_iter().enumerate() {
            let value = part(&mut self.share.take);
            if d.setting(title, text, x, 356.0 + 72.0 * i as f32, w, *value) && !busy {
                *value = !*value;
                self.share.done = None;
            }
        }
        let card = |title: &str, lines: &[String]| {
            d.fill(d.rect(x, 676.0, w, 76.0 + 28.0 * lines.len() as f32), 0.06);
            d.strong(x + 24.0, 714.0, title);
            for (i, line) in lines.iter().enumerate() {
                d.short_text(x + 24.0, 746.0 + 28.0 * i as f32, 17.0, line, w - 48.0, 0.66);
            }
        };
        let mut show = None;
        match &self.share.done {
            Some(Ok((path, s))) => {
                let mut lines = vec![format!("{}  ·  {}", path.file_name().unwrap_or_default().to_string_lossy(), mega(s.size))];
                lines.push(match s.packed {
                    0 => format!("{} files come from Modrinth", s.linked),
                    1 => format!("{} files come from Modrinth, 1 is packed inside", s.linked),
                    n => format!("{} files come from Modrinth, {n} are packed inside", s.linked),
                });
                if !s.private.is_empty() {
                    lines.push(format!("Left out, may be private: {}", s.private.join(", ")));
                }
                card("Ready to send", &lines);
                show = Some(path.clone());
            }
            Some(Err(e)) => card("That did not work", std::slice::from_ref(e)),
            None => {}
        }
        if d.primary(if busy { "Saving" } else { "Save file" }, d.rect(x, 952.0, 260.0, 64.0), !busy && !self.meta.loader.is_empty()) {
            self.save_share(&ctx, None);
        }
        if let Some(path) = show
            && d.secondary("show", "Show file", d.rect(x + 276.0, 952.0, 150.0, 64.0), true).clicked()
        {
            crate::app::show_file(&path);
        }
    }

    pub fn open_finder(&mut self) {
        self.finder = Finder { typed: Some(Instant::now()), ..Finder::default() };
        self.show_page(Page::Modpacks);
    }

    pub fn collect_sharing(&mut self, ctx: &egui::Context) {
        if let Some(done) = Task::poll(&mut self.share.saving) {
            self.share.done = done;
        }
        if let Some((text, hits)) = Task::poll(&mut self.finder.searching)
            && text == self.finder.text.trim()
        {
            self.finder.scroll = 0.0;
            match hits {
                Ok(h) => (self.finder.hits, self.finder.message) = (h, String::new()),
                Err(e) => self.finder.message = e,
            }
        }
        if let Some(result) = Task::poll(&mut self.finder.getting) {
            match result {
                // Going back in the meantime means the player changed their mind.
                Ok(source) if self.page == Page::Modpacks => self.start_from_file(ctx, source),
                Ok(_) => {}
                Err(e) => self.finder.message = e,
            }
        }
    }

    pub fn modpacks_page(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        d.pixel("Modpacks", x, 112.0, 7.0, false, Color32::WHITE);
        let find = &mut self.finder;
        if d.input("modpacks", d.rect(x, 200.0, w, 56.0), &mut find.text, "Search Fabric modpacks on Modrinth") {
            find.typed = Some(Instant::now());
        }
        if let Some(t) = find.typed {
            let pause = Duration::from_millis(if find.text.is_empty() { 0 } else { 350 });
            if t.elapsed() < pause || self.meta.versions.is_empty() {
                ctx.request_repaint_after(Duration::from_millis(100));
            } else {
                find.typed = None;
                let (text, versions) = (find.text.trim().to_owned(), self.meta.versions.clone());
                find.searching = Some(Task::run(&ctx, move || {
                    let hits = modrinth::search_modpacks(&text, &versions);
                    (text, hits)
                }));
            }
        }
        let busy = find.getting.is_some();
        let waiting = find.searching.is_some() || find.typed.is_some();
        let area = d.rect(x - 16.0, 276.0, w + 32.0, 640.0);
        let l = d.clipped(area);
        let hits = find.hits.clone();
        let mut y = 284.0 - find.scroll;
        let mut chosen = None;
        for h in &hits {
            if (200.0..920.0).contains(&y) {
                let icon = h.icon_url.clone().unwrap_or_default();
                self.icon(&l, &icon, &h.title, x, y + 12.0, 56.0);
                l.strong(x + 76.0, y + 28.0, &h.title);
                l.short_text(x + 76.0, y + 55.0, 17.0, &format!("{}  ·  {}", h.author, h.description), w - 180.0, 0.66);
                if l.chip("Use", x + w, y + 20.0).0 && !busy {
                    chosen = Some(h.clone());
                }
            }
            y += 80.0;
        }
        let find = &mut self.finder;
        if hits.is_empty() {
            l.text(x, 306.0, Align2::LEFT_CENTER, 20.0, if waiting { "Searching" } else { "No Fabric modpack found" }, 0.66);
        }
        if d.ui.rect_contains_pointer(area) {
            let wheel = ctx.input(|i| i.smooth_scroll_delta().y) / d.s;
            find.scroll = (find.scroll - wheel).clamp(0.0, (80.0 * hits.len() as f32 - 620.0).max(0.0));
        }
        if let Some(h) = chosen {
            find.message = format!("Getting {}", h.title);
            let versions = self.meta.versions.clone();
            find.getting = Some(Task::run(&ctx, move || get(&h.project_id, &versions)));
        }
        d.short_text(x, 980.0, 20.0, &find.message.clone(), w, 0.74);
    }
}

/// Downloads the newest modpack file and reads it.
fn get(project: &str, versions: &[String]) -> Result<Source> {
    let version = modrinth::newest_modpack(project, versions)?;
    let file = version.file().ok_or("This modpack has no file")?;
    let path = game::root().join("import").join(format!("{}.mrpack", file.hashes.sha1));
    net::download(&[File { url: file.url.clone(), path: path.clone(), sha1: file.hashes.sha1.clone(), size: file.size }], &|_, _| true)?;
    import::mrpack(&path)
}
