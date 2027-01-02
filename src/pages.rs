//! Creating packs, looking into a pack, and choosing islands.
use crate::{
    app::{App, Page, Popup},
    draw::Draw,
    game, islands,
    modrinth::{self, Hit, Kind},
    net::{Result, get_json},
    packs::{self, Change, Item, PackFile, Plan, Source, Take},
    task::Task,
};
use eframe::egui::{self, Align2, Color32, Sense};
use std::{
    path::PathBuf,
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

/// Minecraft versions with Fabric, newest first, and the newest stable loader.
#[derive(Clone, Debug)]
pub struct Meta {
    pub versions: Vec<String>,
    pub loader: String,
}
impl Default for Meta {
    fn default() -> Self {
        Self { versions: vec!["26.4.1".into(), "26.3".into()], loader: "0.20.1".into() }
    }
}
pub fn load_meta() -> Result<Meta> {
    let stable = |url: &str| -> Result<Vec<String>> {
        let list = get_json(url)?;
        Ok(list.as_array().into_iter().flatten().filter(|v| v["stable"] == true).filter_map(|v| v["version"].as_str().map(str::to_owned)).collect())
    };
    let versions = stable("https://meta.fabricmc.net/v2/versions/game")?.into_iter().take(12).collect();
    let loader = stable("https://meta.fabricmc.net/v2/versions/loader")?.into_iter().next().ok_or("No Fabric loader found")?;
    Ok(Meta { versions, loader })
}

/// Mods that only make the game faster. Loom shows them as one entry.
const FAST: [&str; 7] = ["AANobbMI", "gvQqBUqZ", "uXXizFIs", "5ZwdcRci", "NNAgCjsB", "51shyZVL", "LQ3K71Q1"];

/// A pack that is being put together.
pub struct Draft {
    pub sources: Vec<Source>,
    /// None starts empty.
    pub from: Option<usize>,
    pub version: String,
    pub title: String,
    /// The player typed a name, so it no longer follows the choices.
    named: bool,
    take: Take,
    plan: Option<Result<(Source, Plan)>>,
    planning: Option<Task<Result<(Source, Plan)>>>,
    creating: Option<Task<Result<String>>>,
    /// Finished and total bytes while the pack is created.
    loaded: Arc<Mutex<(u64, u64)>>,
    pub island: usize,
    /// Another client whose settings can come along, and how many.
    client: Option<(&'static str, usize)>,
}

impl Draft {
    pub fn ready(&self) -> bool {
        self.creating.is_none() && !self.title.trim().is_empty() && (self.from.is_none() || matches!(self.plan, Some(Ok(_))))
    }
}

#[derive(Clone, Copy, PartialEq)]
pub enum Tab {
    Items(Kind),
    Worlds,
    Pictures,
    Client,
    Settings,
}

/// What a background change of a pack gives back.
pub struct Done {
    folder: String,
    pack: PackFile,
    result: Result<Change>,
    verb: &'static str,
}

/// State of the pack page.
#[derive(Default)]
pub struct Inside {
    pub search: String,
    typed: Option<Instant>,
    asked: String,
    hits: Vec<Hit>,
    searching: Option<Task<(String, Result<Vec<Hit>>)>>,
    updates: Vec<(usize, Item)>,
    checking: Option<Task<(String, Result<Vec<(usize, Item)>>, Vec<usize>)>>,
    /// Waiting mods that exist by now.
    ready: Vec<usize>,
    pub working: Option<Task<Done>>,
    pub message: String,
    /// The file, its settings before a setup was chosen and after that, for going back.
    pub before: Option<(PathBuf, crate::client::Settings, crate::client::Settings)>,
    fast_open: bool,
    pub scroll: f32,
    pub places: Option<crate::worlds::Places>,
    pub looking: Option<Task<crate::worlds::Places>>,
    take: Option<Take>,
    copy_from: usize,
    sources: Vec<Source>,
    /// The next click on delete really deletes.
    pub sure: bool,
    /// Client settings as last read, with the time of the file.
    client: Option<(PathBuf, Option<std::time::SystemTime>, crate::client::Settings)>,
}
impl Inside {
    /// Reads the file only if it changed.
    pub fn client(&mut self, file: &std::path::Path) -> Result<crate::client::Settings> {
        let time = std::fs::metadata(file).and_then(|m| m.modified()).ok();
        if let Some((path, seen, s)) = &self.client
            && path == file
            && *seen == time
        {
            return Ok(s.clone());
        }
        let s = crate::client::Settings::load(file)?;
        self.client = Some((file.into(), time, s.clone()));
        Ok(s)
    }
}

const ALL: Take = Take { settings: true, mod_settings: true, packs: true, servers: true, worlds: false, client: true };

impl App {
    pub fn start_draft(&mut self, ctx: &egui::Context, from: Option<(&str, &str)>) {
        let sources = packs::sources();
        let from = from.and_then(|(origin, title)| sources.iter().position(|s| s.origin == origin && s.title == title));
        let random = Instant::now().elapsed().subsec_nanos() as usize ^ std::process::id() as usize ^ self.started.elapsed().subsec_nanos() as usize;
        let version = self.meta.versions.first().cloned().unwrap_or_default();
        self.draft = Some(Draft {
            sources,
            from,
            version,
            title: String::new(),
            named: false,
            take: ALL,
            plan: None,
            planning: None,
            creating: None,
            loaded: Arc::default(),
            client: None,
            island: random / 97 % islands::NAMES.len(),
        });
        self.show_page(Page::New);
        self.replan(ctx);
    }

    /// Works out again what the new pack will contain.
    fn replan(&mut self, ctx: &egui::Context) {
        let (loader, Some(d)) = (self.meta.loader.clone(), &mut self.draft) else { return };
        if !d.named {
            d.title = d.from.map_or_else(
                || format!("Fabric {}", d.version),
                |i| {
                    let s = &d.sources[i];
                    // "Fabric 26.3" becomes "Fabric 26.4.1", other names stay.
                    if s.version.is_empty() { s.title.clone() } else { s.title.replace(&s.version, &d.version) }
                },
            );
        }
        d.client = d.from.and_then(|i| crate::client::find(&d.sources[i])).map(|(name, s)| (name, s.values.len())).filter(|(_, n)| *n > 0);
        d.plan = None;
        d.planning = d.from.map(|i| {
            let (mut source, version) = (d.sources[i].clone(), d.version.clone());
            Task::run(ctx, move || {
                packs::complete(&mut source)?;
                let plan = packs::plan(&source, &version, &loader)?;
                Ok((source, plan))
            })
        });
    }

    pub fn create_draft(&mut self, ctx: &egui::Context) {
        let Some(draft) = &mut self.draft else { return };
        let (title, version, take, island) = (draft.title.trim().to_owned(), draft.version.clone(), draft.take, islands::NAMES[draft.island].to_owned());
        let planned = draft.plan.take().and_then(Result::ok);
        let (loaded, repaint) = (draft.loaded.clone(), ctx.clone());
        draft.creating = Some(Task::run(ctx, move || {
            let progress = |done, total| {
                *loaded.lock().unwrap() = (done, total);
                repaint.request_repaint();
                true
            };
            match planned {
                Some((source, plan)) => packs::create(&title, &version, &island, Some((&source, take)), plan, &progress),
                None => packs::create(&title, &version, &island, None, Plan::default(), &progress),
            }
        }));
    }

    pub fn open_mrpack(&mut self, ctx: &egui::Context, path: PathBuf) {
        match crate::import::mrpack(&path) {
            Ok(source) => self.start_from_file(ctx, source),
            Err(e) => {
                self.start_draft(ctx, None);
                if let Some(d) = &mut self.draft {
                    d.plan = Some(Err(e));
                }
            }
        }
    }
    pub fn start_from_file(&mut self, ctx: &egui::Context, source: Source) {
        self.start_draft(ctx, None);
        if let Some(d) = &mut self.draft {
            d.version.clone_from(&source.version);
            d.sources.push(source);
            d.from = Some(d.sources.len() - 1);
        }
        self.replan(ctx);
    }

    /// Takes results from the background.
    pub fn collect(&mut self, ctx: &egui::Context) {
        self.collect_sharing(ctx);
        self.collect_library();
        if let Some(Ok(meta)) = Task::poll(&mut self.loading_meta) {
            self.meta = meta;
            if let Some(d) = &mut self.draft
                && d.from.is_none()
                && !d.named
            {
                d.version = self.meta.versions.first().cloned().unwrap_or_default();
                self.replan(ctx);
            }
        }
        if let Some(d) = &mut self.draft {
            if let Some(plan) = Task::poll(&mut d.planning) {
                d.plan = Some(plan);
            }
            if let Some(result) = Task::poll(&mut d.creating) {
                match result {
                    Ok(folder) => {
                        self.draft = None;
                        self.reload_packs(Some(&folder));
                        self.show_page(Page::Home);
                    }
                    Err(e) => d.plan = Some(Err(e)),
                }
            }
        }
        if let Some(done) = Task::poll(&mut self.inside.working) {
            let mut saved = Ok(());
            if let Some((_, p)) = self.packs.iter_mut().find(|(f, _)| *f == done.folder) {
                *p = packs::merge(std::mem::take(p), done.pack);
                saved = packs::save(&done.folder, p);
            }
            self.inside.message = match saved.and(done.result) {
                Err(e) => e,
                Ok(c) => describe(&c, done.verb),
            };
            self.inside.updates.clear();
            self.inside.ready.clear();
            self.check_updates(ctx);
        }
        if let Some((folder, updates, ready)) = Task::poll(&mut self.inside.checking)
            && folder == self.folder()
        {
            self.inside.updates = updates.unwrap_or_default();
            self.inside.ready = ready;
        }
        if let Some((text, hits)) = Task::poll(&mut self.inside.searching)
            && text == self.inside.asked
        {
            match hits {
                Ok(h) => self.inside.hits = h,
                Err(e) => self.inside.message = e,
            }
        }
        if let Some(Some(path)) = Task::poll(&mut self.picking) {
            self.take_file(ctx, path);
        }
        let dropped: Vec<PathBuf> = ctx.input(|i| i.raw.dropped_files.iter().map(|f| f.path().to_path_buf()).filter(|p| p.is_absolute()).collect());
        for path in dropped {
            self.take_file(ctx, path);
        }
    }

    /// Decides by its ending what to do with a file the player chose or dropped.
    pub fn take_file(&mut self, ctx: &egui::Context, path: PathBuf) {
        let ending = path.extension().and_then(|e| e.to_str()).unwrap_or_default().to_lowercase();
        match ending.as_str() {
            "mrpack" => self.open_mrpack(ctx, path),
            "schem" | "litematic" | "nbt" | "schematic" if !self.packs.is_empty() => self.use_build(&path),
            "jar" | "zip" if !self.packs.is_empty() => {
                if self.page != Page::Pack {
                    self.open_pack(ctx);
                }
                self.work("added", ctx, move |folder, pack, _| packs::add_file(folder, pack, &path));
            }
            _ => self.inside.message = "Loom cannot use this kind of file".into(),
        }
    }
    fn pick(&mut self, ctx: &egui::Context, name: &'static str, endings: &'static [&'static str]) {
        self.picking = Some(Task::run(ctx, move || rfd::FileDialog::new().add_filter(name, endings).pick_file()));
    }

    pub fn open_pack(&mut self, ctx: &egui::Context) {
        self.show_page(Page::Pack);
        self.inside = Inside::default();
        self.tab = Tab::Items(Kind::Mod);
        let Some((folder, pack)) = self.packs.get_mut(self.current) else { return };
        if let Err(e) = packs::sync(folder, pack) {
            self.inside.message = e;
        }
        self.check_updates(ctx);
    }
    fn check_updates(&mut self, ctx: &egui::Context) {
        let Some((folder, pack)) = self.packs.get(self.current).cloned() else { return };
        self.inside.checking = Some(Task::run(ctx, move || {
            let there = |w: &packs::Waiting| !w.project.is_empty() && modrinth::versions(Kind::Mod, &w.project, &pack.version).is_ok_and(|v| !v.is_empty());
            let ready = modrinth::in_parallel(&pack.waiting, there).into_iter().enumerate().filter(|(_, r)| *r).map(|(i, _)| i).collect();
            (folder, packs::find_updates(&pack), ready)
        }));
    }
    /// Changes the open pack in the background. Only one change runs at a time.
    pub fn work(&mut self, verb: &'static str, ctx: &egui::Context, change: impl FnOnce(&str, &mut PackFile, &str) -> Result<Change> + Send + 'static) {
        if self.inside.working.is_some() {
            return;
        }
        let Some((folder, mut pack)) = self.packs.get(self.current).cloned() else { return };
        let loader = self.meta.loader.clone();
        self.inside.message = "Working".into();
        self.inside.working = Some(Task::run(ctx, move || {
            let result = change(&folder, &mut pack, &loader);
            Done { folder, pack, result, verb }
        }));
    }

    pub fn new_page(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        let Some(draft) = &self.draft else { return };
        let busy = draft.creating.is_some();
        d.pixel("New pack", x, 112.0, 7.0, false, Color32::WHITE);
        let half = (w - 16.0) / 2.0;
        d.text(x, 211.0, Align2::LEFT_CENTER, 20.0, "Start from", 0.66);
        d.text(x + half + 16.0, 211.0, Align2::LEFT_CENTER, 20.0, "Minecraft", 0.66);
        let from = draft.from.map_or("Nothing, an empty pack".to_owned(), |i| source_name(&draft.sources[i]));
        if d.field("from", &from, d.rect(x, 234.0, half, 56.0)) && !busy {
            self.popup = Popup::From;
        }
        let version = draft.version.clone();
        if d.field("version", &version, d.rect(x + half + 16.0, 234.0, half, 56.0)) && !busy {
            self.popup = Popup::Version;
        }

        let card = d.rect(x, 310.0, w, 276.0);
        d.fill(card, 0.06);
        let (from, sources) = (draft.from, draft.sources.len());
        let (done, total) = *draft.loaded.lock().unwrap();
        match (&draft.plan, draft.planning.is_some()) {
            _ if busy => {
                d.strong(x + 24.0, 348.0, "Creating your pack");
                let text = if total > 0 { format!("{} of {} MB", done >> 20, total >> 20) } else { "Copying your settings".into() };
                d.text(x + 24.0, 380.0, Align2::LEFT_CENTER, 17.0, &text, 0.66);
            }
            (None, _) if from.is_none() => {
                d.strong(x + 24.0, 348.0, "An empty pack with Fabric");
                let text = if sources > 0 {
                    if self.packs.is_empty() { "To bring a pack from another launcher, choose it under Start from" } else { "Or start from one of your packs and keep everything you set up" }
                } else {
                    "Add mods afterwards, or drop a .mrpack file here"
                };
                d.text(x + 24.0, 380.0, Align2::LEFT_CENTER, 17.0, text, 0.66);
            }
            (_, true) | (None, _) => {
                d.strong(x + 24.0, 348.0, "Looking for the right versions");
                d.text(x + 24.0, 380.0, Align2::LEFT_CENTER, 17.0, "Every mod is checked against the others", 0.66);
            }
            (Some(Err(e)), _) => {
                d.strong(x + 24.0, 348.0, "That did not work");
                d.text(x + 24.0, 380.0, Align2::LEFT_CENTER, 17.0, e, 0.66);
            }
            (Some(Ok((source, plan))), _) => {
                let mods = |l: &[Item]| l.iter().filter(|i| i.kind == Kind::Mod).count();
                let (ready, all) = (mods(&plan.items), mods(&source.items).max(mods(&plan.items)));
                d.painter.text(
                    d.at(x + 24.0, 348.0),
                    Align2::LEFT_CENTER,
                    if all == 0 { "No mods in this pack".into() } else { format!("{ready} of {all} mods are ready") },
                    egui::FontId::new(24.0 * d.s, crate::draw::bold()),
                    d.white(1.0),
                );
                d.text(x + 24.0, 380.0, Align2::LEFT_CENTER, 17.0, if source.version == version { "The same versions as before" } else { "Updated and checked against each other" }, 0.66);
                d.line(x + 24.0, 406.0, w - 48.0);
                let chips = |list: Vec<(String, String)>, y: f32, app: &mut Self| {
                    let (mut cx, mut cy) = (x + 24.0, y);
                    for (title, icon) in list {
                        let cw = d.text_width(20.0, &title) + 64.0;
                        if cx + cw > x + w - 24.0 {
                            (cx, cy) = (x + 24.0, cy + 58.0);
                        }
                        if cy > 530.0 {
                            break;
                        }
                        d.fill(d.rect(cx, cy, cw, 48.0), 0.1);
                        app.icon(d, &icon, &title, cx + 8.0, cy + 8.0, 32.0);
                        d.text(cx + 50.0, cy + 24.0, Align2::LEFT_CENTER, 20.0, &title, 1.0);
                        cx += cw + 10.0;
                    }
                };
                let list: Vec<(String, String)> = plan.waiting.iter().map(|w| (w.title.clone(), w.icon.clone())).collect();
                let text = match list.len() {
                    0 => "Nothing is missing.".to_owned(),
                    1 => format!("1 is not ready for {version}. Loom tells you when it is, then one click adds it."),
                    n => format!("{n} are not ready for {version}. Loom tells you when they are, then one click adds them."),
                };
                d.text(x + 24.0, 436.0, Align2::LEFT_CENTER, 17.0, &text, 0.66);
                chips(list, 458.0, self);
            }
        }

        if from.is_some() {
            let rows: [(&str, &str, fn(&mut Take) -> &mut bool); 5] = [
                ("Game settings", "Video, sound, controls", |t| &mut t.settings),
                ("Mod settings", "For every mod that comes along", |t| &mut t.mod_settings),
                ("Resource packs and shaders", "Everything in their folders", |t| &mut t.packs),
                ("Servers", "Your server list", |t| &mut t.servers),
                ("Worlds", "Copied. The old pack keeps its own", |t| &mut t.worlds),
            ];
            let Some(draft) = &mut self.draft else { return };
            for (i, (title, text, part)) in rows.into_iter().enumerate() {
                let (rx, ry) = (x + (i % 2) as f32 * (half + 16.0), 606.0 + 68.0 * (i / 2) as f32);
                let value = part(&mut draft.take);
                if d.setting(title, text, rx, ry, half - 16.0, *value) && !busy {
                    *value = !*value;
                }
            }
            if let Some((client, count)) = draft.client {
                let value = &mut draft.take.client;
                if d.setting("Client settings", &format!("{count} from {client}, for Loom's modules"), x + half + 16.0, 742.0, half - 16.0, *value) && !busy {
                    *value = !*value;
                }
            }
        }
        d.text(x, 836.0, Align2::LEFT_CENTER, 20.0, "Name", 0.66);
        let Some(draft) = &mut self.draft else { return };
        if d.input("title", d.rect(x, 856.0, half, 56.0), &mut draft.title, "Name") {
            draft.named = true;
        }
        let ready = draft.ready();
        if d.primary(if busy { "Creating" } else { "Create" }, d.rect(x, 952.0, 260.0, 64.0), ready) {
            self.create_draft(&ctx);
        }
        if d.secondary("mrpack", "Open .mrpack", d.rect(x + 276.0, 952.0, 172.0, 64.0), !busy).clicked() {
            self.pick(&ctx, "Modpack", &["mrpack"]);
        }
        if d.secondary("modpacks", "Find modpacks", d.rect(x + 464.0, 952.0, 190.0, 64.0), !busy).clicked() {
            return self.open_finder();
        }
        if from.is_some() {
            d.text(x + 678.0, 984.0, Align2::LEFT_CENTER, 17.0, "The original stays as it is", 0.66);
        }
    }

    pub fn pack_page(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        let Some((_, pack)) = self.packs.get(self.current).cloned() else { return };
        d.short_pixel(&pack.title, x, 136.0, 8.0, w, false);
        let mut tx = x;
        for (tab, label) in
            [(Tab::Items(Kind::Mod), "Mods"), (Tab::Items(Kind::ResourcePack), "Resource packs"), (Tab::Items(Kind::Shader), "Shaders"), (Tab::Worlds, "Worlds"), (Tab::Pictures, "Screenshots"), (Tab::Client, "Client"), (Tab::Settings, "Settings")]
        {
            let tw = d.text_width(20.0, label);
            let on = self.tab == tab;
            if d.button(("tab", label), label, d.rect(tx - 12.0, 228.0, tw + 24.0, 48.0), true).clicked() && !on {
                self.tab = tab;
                self.inside.scroll = 0.0;
                self.inside.hits.clear();
                self.inside.asked.clear();
                self.inside.typed = Some(Instant::now());
                self.inside.sure = false;
                self.inside.places = None;
                self.inside.message.clear();
            }
            d.text(tx, 250.0, Align2::LEFT_CENTER, 20.0, label, if on { 1.0 } else { 0.66 });
            if on {
                d.painter.rect_filled(d.rect(tx, 272.0, tw, 3.0), 0.0, d.white(1.0));
            }
            tx += tw + 36.0;
        }
        match self.tab {
            Tab::Items(kind) => self.items_tab(d, &ctx, &pack, kind, x, w),
            Tab::Worlds => self.worlds_tab(d, x, w),
            Tab::Pictures => self.pictures_tab(d, x, w),
            Tab::Client => self.client_tab(d, &pack, x, w),
            Tab::Settings => self.settings_tab(d, &ctx, &pack, x, w),
        }
    }

    fn items_tab(&mut self, d: &Draw, ctx: &egui::Context, pack: &PackFile, kind: Kind, x: f32, w: f32) {
        let busy = self.inside.working.is_some();
        if d.input("find", d.rect(x, 296.0, w - 308.0, 56.0), &mut self.inside.search, "Search Modrinth or this pack") {
            self.inside.typed = Some(Instant::now());
        }
        if d.secondary("file", "Add file", d.rect(x + w - 124.0, 296.0, 124.0, 56.0), !busy).clicked() {
            self.pick(ctx, "Mod, resource pack or shader", &["jar", "zip"]);
        }
        self.folder_button(d, kind.folder(), x + w - 292.0, 296.0);
        let find = self.inside.search.trim().to_owned();
        if let Some(t) = self.inside.typed {
            let pause = Duration::from_millis(350);
            if find.is_empty() {
                self.inside.typed = None;
                self.inside.hits.clear();
                self.inside.asked.clear();
            } else if t.elapsed() >= pause {
                self.inside.typed = None;
                self.inside.asked.clone_from(&find);
                let (version, text) = (pack.version.clone(), find.clone());
                self.inside.searching = Some(Task::run(ctx, move || {
                    let hits = modrinth::search(kind, &text, &version);
                    (text, hits)
                }));
            } else {
                ctx.request_repaint_after(pause);
            }
        }

        // The list scrolls below the search field.
        let area = d.rect(x - 16.0, 368.0, w + 32.0, 568.0);
        let l = d.clipped(area);
        let lower = find.to_lowercase();
        let (top, mut y) = (376.0, 376.0 - self.inside.scroll);
        let is_fast = |i: &Item| kind == Kind::Mod && FAST.contains(&i.project.as_str());
        let fast: Vec<usize> = pack.items.iter().enumerate().filter(|(_, i)| is_fast(i)).map(|(n, _)| n).collect();
        if kind == Kind::Mod && find.is_empty() {
            let on = fast.iter().any(|i| pack.items[*i].on);
            let rect = l.rect(x - 16.0, y, w + 32.0, 84.0);
            let r = l.button("fast", "Performance", l.rect(x - 16.0, y, w - 60.0, 84.0), !fast.is_empty());
            l.fill(rect, if r.hovered() { 0.09 } else { 0.06 });
            for (n, i) in fast.iter().take(3).enumerate() {
                self.icon(&l, &pack.items[*i].icon, &pack.items[*i].title, x + 24.0 * n as f32, y + 24.0, 36.0);
            }
            let tx = if fast.is_empty() { x } else { x + 104.0 };
            l.strong(tx, y + 30.0, "Performance");
            let text = if fast.is_empty() {
                "Sodium, Lithium and others. Switch on to add them".to_owned()
            } else {
                format!("{} of {} mods on, only for more speed", fast.iter().filter(|i| pack.items[**i].on).count(), fast.len())
            };
            l.text(tx, y + 57.0, Align2::LEFT_CENTER, 17.0, &text, 0.66);
            if r.clicked() {
                self.inside.fast_open ^= true;
            }
            if l.toggle("fast-on", "Performance", x + w - 44.0, y + 30.0, on) && !busy {
                self.switch_fast(ctx, !on, fast.is_empty());
            }
            y += 92.0;
        }
        let mut rows: Vec<usize> = (0..pack.items.len()).filter(|i| pack.items[*i].kind == kind && pack.items[*i].title.to_lowercase().contains(&lower)).collect();
        if find.is_empty() && !self.inside.fast_open {
            rows.retain(|i| !is_fast(&pack.items[*i]));
        }
        // What the player chose comes first, libraries last.
        rows.sort_by_key(|i| (!is_fast(&pack.items[*i]), pack.items[*i].library, pack.items[*i].title.to_lowercase()));
        let (gap, high) = (12.0, 128.0);
        let tile = (w + 16.0 - 2.0 * gap) / 3.0;
        let (own, libraries): (Vec<usize>, Vec<usize>) = rows.into_iter().partition(|i| !pack.items[*i].library);
        for (list, title) in [(own, ""), (libraries, "Used by other mods")] {
            if list.is_empty() {
                continue;
            }
            if !title.is_empty() {
                l.text(x, y + 26.0, Align2::LEFT_CENTER, 20.0, title, 0.66);
                y += 52.0;
            }
            for (n, i) in list.iter().enumerate() {
                let at = (x - 8.0 + (n % 3) as f32 * (tile + gap), y + (n / 3) as f32 * (high + gap));
                self.item_tile(&l, ctx, &pack.items[*i], *i, at, (tile, high), busy);
            }
            y += list.len().div_ceil(3) as f32 * (high + gap);
        }
        let waiting: Vec<usize> = if kind == Kind::Mod && find.is_empty() { (0..pack.waiting.len()).collect() } else { Vec::new() };
        if !waiting.is_empty() {
            l.text(x, y + 30.0, Align2::LEFT_CENTER, 20.0, &format!("Not ready for {}", pack.version), 0.66);
            y += 56.0;
        }
        for i in waiting {
            let it = &pack.waiting[i];
            self.icon(&l, &it.icon, &it.title, x, y + 12.0, 48.0);
            l.strong(x + 68.0, y + 26.0, &it.title);
            let ready = self.inside.ready.contains(&i);
            l.text(x + 68.0, y + 52.0, Align2::LEFT_CENTER, 17.0, if ready { "Ready now" } else { "Loom keeps looking for it" }, 0.66);
            if ready && l.chip("Add", x + w, y + 16.0).0 && !busy {
                let (project, title, icon) = (it.project.clone(), it.title.clone(), it.icon.clone());
                self.work("added", ctx, move |f, p, loader| packs::install(f, p, kind, &project, &title, &icon, loader));
            }
            y += 72.0;
        }
        if !find.is_empty() {
            let hits: Vec<Hit> = self.inside.hits.iter().filter(|h| !pack.items.iter().any(|i| i.project == h.project_id)).cloned().collect();
            l.text(
                x,
                y + 30.0,
                Align2::LEFT_CENTER,
                20.0,
                if self.inside.searching.is_some() || self.inside.typed.is_some() {
                    "Searching"
                } else if hits.is_empty() {
                    "Nothing else on Modrinth"
                } else {
                    "On Modrinth"
                },
                0.66,
            );
            y += 56.0;
            for h in hits {
                if y < 940.0 && y > 290.0 {
                    let icon = h.icon_url.clone().unwrap_or_default();
                    self.icon(&l, &icon, &h.title, x, y + 12.0, 48.0);
                    l.strong(x + 68.0, y + 26.0, &h.title);
                    l.short_text(x + 68.0, y + 52.0, 17.0, &format!("{}  ·  {}", h.author, h.description), w - 180.0, 0.66);
                    if l.chip("Add", x + w, y + 16.0).0 && !busy {
                        let (project, title) = (h.project_id.clone(), h.title.clone());
                        self.work("added", ctx, move |f, p, loader| packs::install(f, p, kind, &project, &title, &icon, loader));
                    }
                }
                y += 72.0;
            }
        } else if pack.items.iter().all(|i| i.kind != kind) && kind != Kind::Mod {
            l.text(x, y + 30.0, Align2::LEFT_CENTER, 20.0, "Nothing here yet. Search above, or drop a file into the window.", 0.66);
        }
        let height = y + self.inside.scroll - top;
        if d.ui.rect_contains_pointer(area) {
            let wheel = ctx.input(|i| i.smooth_scroll_delta().y) / d.s;
            self.inside.scroll = (self.inside.scroll - wheel).clamp(0.0, (height - 552.0).max(0.0));
        }

        // The line below the list: what happened, updates and undo.
        let (updates, undo) = (self.inside.updates.len(), pack.before.is_some());
        let text = if !self.inside.message.is_empty() {
            self.inside.message.clone()
        } else {
            match updates {
                0 => String::new(),
                1 => "1 update".into(),
                n => format!("{n} updates"),
            }
        };
        let mut right = x + w;
        if d.primary("Play", d.rect(right - 200.0, 952.0, 200.0, 56.0), !busy) {
            self.show_page(Page::Home);
            self.play();
            return;
        }
        right -= 216.0;
        if updates > 0 {
            if d.secondary("update", "Update all", d.rect(right - 140.0, 952.0, 140.0, 56.0), !busy).clicked() {
                let list = self.inside.updates.clone();
                self.work("updated", ctx, move |f, p, loader| packs::update(f, p, &list, loader));
            }
            right -= 156.0;
        }
        if undo {
            if d.secondary("undo", "Undo", d.rect(right - 100.0, 952.0, 100.0, 56.0), !busy).clicked() {
                self.work("", ctx, |f, p, _| packs::undo(f, p).map(|()| Change::default()));
            }
            right -= 116.0;
        }
        d.short_text(x, 980.0, 20.0, &text, right - x, 0.74);
    }

    fn switch_fast(&mut self, ctx: &egui::Context, on: bool, missing: bool) {
        self.work(if on { "switched on" } else { "switched off" }, ctx, move |folder, pack, loader| {
            let mut change = Change::default();
            if missing {
                for p in modrinth::projects(&FAST.map(str::to_owned))? {
                    // One that is not ready must not stop the others.
                    match packs::install(folder, pack, Kind::Mod, &p.id, &p.title, &p.icon_url.unwrap_or_default(), loader) {
                        Ok(c) => change.done.extend(c.done),
                        Err(_) => change.kept.push(p.title),
                    }
                }
                return Ok(change);
            }
            for id in FAST {
                if let Some(i) = pack.items.iter().position(|i| i.project == id && i.on != on) {
                    change.done.push(pack.items[i].title.clone());
                    change.done.extend(packs::switch(folder, pack, i, on)?.done);
                }
            }
            change.done.sort();
            change.done.dedup();
            Ok(change)
        });
    }

    /// Opens a folder of this pack in Windows.
    pub fn folder_button(&self, d: &Draw, folder: &str, x: f32, y: f32) {
        if d.secondary("folder", "Open folder", d.rect(x, y, 156.0, 56.0), true).clicked() {
            let folder = game::pack_dir(self.folder()).join(folder);
            let _ = std::fs::create_dir_all(&folder);
            crate::app::open(folder);
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn item_tile(&mut self, d: &Draw, ctx: &egui::Context, item: &Item, index: usize, (x, y): (f32, f32), (w, h): (f32, f32), busy: bool) {
        // Only what can be seen is drawn and loads its picture.
        if y + h < 368.0 || y > 940.0 {
            return;
        }
        let rect = d.rect(x, y, w, h);
        let hover = d.ui.rect_contains_pointer(rect.intersect(d.painter.clip_rect()));
        d.fill(rect, if hover { 0.1 } else { 0.05 });
        let row = d.faded(if item.on { 1.0 } else { 0.5 });
        self.icon(&row, &item.icon, &item.title, x + 14.0, y + 14.0, 48.0);
        row.short_strong(x + 14.0, y + 82.0, &item.title, w - 28.0);
        let update = self.inside.updates.iter().find(|(i, _)| *i == index).map(|(_, n)| n.version.clone());
        let text = match (item.on, update) {
            (false, _) => "Off. Not loaded, file is kept".to_owned(),
            (_, Some(new)) => format!("{new} is available"),
            _ => item.version.clone(),
        };
        row.short_text(x + 14.0, y + 107.0, 17.0, &text, w - 28.0, 0.66);
        if hover && !busy && d.chip("Remove", x + w - 72.0, y + 14.0).0 {
            self.work("removed", ctx, move |f, p, _| {
                let title = p.items[index].title.clone();
                packs::remove(f, p, index).map(|()| Change { done: vec![title], kept: Vec::new() })
            });
        }
        if d.toggle(("item", index), &item.title, x + w - 58.0, y + 22.0, item.on) && !busy {
            let on = !item.on;
            self.work(if on { "also switched on" } else { "also switched off" }, ctx, move |f, p, _| packs::switch(f, p, index, on));
        }
    }

    fn settings_tab(&mut self, d: &Draw, ctx: &egui::Context, pack: &PackFile, x: f32, w: f32) {
        let folder = self.folder().to_owned();
        let half = (w - 16.0) / 2.0;
        d.text(x, 318.0, Align2::LEFT_CENTER, 20.0, "Name", 0.66);
        d.text(x + half + 16.0, 318.0, Align2::LEFT_CENTER, 20.0, "Memory for the game", 0.66);
        let mut title = pack.title.clone();
        if d.input("rename", d.rect(x, 338.0, half, 56.0), &mut title, "Name") && !title.trim().is_empty() {
            self.change_pack(|p| p.title = title);
        }
        let mut cx = x + half + 16.0;
        for (gb, label) in [(0, "Automatic"), (4, "4 GB"), (6, "6 GB"), (8, "8 GB")] {
            let cw = d.text_width(20.0, label) + 28.0;
            let rect = d.rect(cx, 346.0, cw, 40.0);
            let r = d.button(("memory", gb), label, rect, true);
            let on = pack.memory == gb;
            d.fill(
                rect,
                if on {
                    1.0
                } else if r.hovered() {
                    0.18
                } else {
                    0.1
                },
            );
            d.painter.text(rect.center(), Align2::CENTER_CENTER, label, egui::FontId::proportional(20.0 * d.s), if on { Color32::from_rgb(8, 8, 10).gamma_multiply(d.alpha) } else { d.white(1.0) });
            if r.clicked() {
                self.change_pack(|p| p.memory = gb);
            }
            cx += cw + 10.0;
        }
        let row = |label: &str, text: &str, button: &str, y: f32| {
            d.strong(x, y + 24.0, label);
            d.text(x, y + 50.0, Align2::LEFT_CENTER, 17.0, text, 0.66);
            d.chip(button, x + w, y + 17.0).0
        };
        if row("Minecraft version", &format!("{}. A new version becomes a new pack, this one stays", pack.version), "New version", 418.0) {
            return self.start_draft(ctx, Some(("Loom", &pack.title)));
        }
        if row("Island", if pack.island == "own" { "Your own build" } else { &pack.island }, "Change", 492.0) {
            return self.show_page(Page::Islands);
        }
        if row("Folder", "Worlds, screenshots and everything else", "Open", 566.0) {
            crate::app::open(game::pack_dir(&folder));
        }

        if self.inside.take.is_none() {
            self.inside.take = Some(Take { packs: false, ..ALL });
            self.inside.sources = packs::sources().into_iter().filter(|s| s.dir != game::pack_dir(&folder)).collect();
        }
        d.line(x, 654.0, w);
        d.strong(x, 686.0, "Copy settings from another pack");
        if self.inside.sources.is_empty() {
            d.text(x, 716.0, Align2::LEFT_CENTER, 17.0, "There is no other pack yet", 0.66);
        } else {
            let from = source_name(&self.inside.sources[self.inside.copy_from]);
            if d.field("copy", &from, d.rect(x, 710.0, half, 56.0)) {
                self.popup = Popup::CopyFrom;
            }
            let mut take = self.inside.take.unwrap_or(ALL);
            let parts: [(&str, &mut bool); 4] = [("Game", &mut take.settings), ("Mods", &mut take.mod_settings), ("Packs", &mut take.packs), ("Servers", &mut take.servers)];
            let mut cx = x;
            for (label, value) in parts {
                let cw = d.text_width(20.0, label) + 66.0;
                if d.toggle(("part", label), label, cx, 794.0, *value) {
                    *value = !*value;
                }
                d.text(cx + 56.0, 806.0, Align2::LEFT_CENTER, 20.0, label, 1.0);
                cx += cw + 24.0;
            }
            self.inside.take = Some(take);
            if d.secondary("do-copy", "Copy", d.rect(x + half + 16.0, 710.0, 120.0, 56.0), true).clicked() {
                let result = packs::copy_settings(&folder, &self.inside.sources[self.inside.copy_from], take);
                self.inside.message = result.err().unwrap_or_else(|| "Settings copied".into());
            }
            if packs::has_backup(&folder) && d.secondary("undo-copy", "Undo", d.rect(x + half + 152.0, 710.0, 120.0, 56.0), true).clicked() {
                self.inside.message = packs::restore_settings(&folder).err().unwrap_or_else(|| "The old settings are back".into());
            }
        }
        d.short_text(x, 866.0, 20.0, &self.inside.message.clone(), w, 0.74);
        if d.primary("Share", d.rect(x + w - 200.0, 952.0, 200.0, 56.0), self.inside.working.is_none()) {
            return self.open_share();
        }
        let running = self.session.games().iter().any(|g| g.pack.folder == folder);
        let label = if self.inside.sure { "Really delete" } else { "Delete pack" };
        if d.secondary("delete", label, d.rect(x, 952.0, 180.0, 56.0), !running && self.inside.working.is_none()).clicked() {
            self.delete_pack(ctx);
        }
    }

    pub fn change_pack(&mut self, edit: impl FnOnce(&mut PackFile)) {
        if let Some((folder, pack)) = self.packs.get_mut(self.current) {
            edit(pack);
            if let Err(e) = packs::save(folder, pack) {
                self.inside.message = e;
            }
        }
    }

    pub fn islands_page(&mut self, d: &Draw) {
        let ctx = d.painter.ctx().clone();
        d.pixel("Choose an island", 80.0, 132.0, 7.0, false, Color32::WHITE);
        let now = self.packs.get(self.current).map(|(_, p)| p.island.clone()).unwrap_or_default();
        let mut chosen = None;
        if d.secondary("surprise", "Surprise me", d.rect(d.w - 470.0, 132.0, 160.0, 56.0), true).clicked() {
            let others: Vec<&str> = islands::NAMES.into_iter().filter(|n| *n != now).collect();
            chosen = Some(others[self.started.elapsed().subsec_micros() as usize % others.len()].to_owned());
        }
        if d.secondary("own", "Use your own build", d.rect(d.w - 294.0, 132.0, 214.0, 56.0), true).clicked() {
            self.pick(&ctx, "Schematic", &["schem", "litematic", "nbt", "schematic"]);
        }
        let own = self.packs.get(self.current).is_some_and(|(f, _)| game::pack_dir(f).join("island.txt").exists());
        let mut names: Vec<(&str, usize)> = islands::NAMES.iter().enumerate().map(|(i, n)| (*n, i)).collect();
        if own && let Some(i) = self.own_index(self.current) {
            names.push(("own", i));
        }
        let gap = 20.0;
        let tw = (d.w - 160.0 - 5.0 * gap) / 6.0;
        for (i, (name, thumb)) in names.into_iter().enumerate() {
            let (tx, ty) = (80.0 + (i % 6) as f32 * (tw + gap), 240.0 + (i / 6) as f32 * 252.0);
            let rect = d.rect(tx, ty, tw, 232.0);
            let label = if name == "own" { "Your build" } else { name };
            let r = d.button(("island", i), label, rect, true);
            let on = now == name;
            d.fill(
                rect,
                if on {
                    0.11
                } else if r.hovered() {
                    0.08
                } else {
                    0.04
                },
            );
            if on {
                d.painter.rect_stroke(rect, 6.0 * d.s, egui::Stroke::new(2.0 * d.s, d.white(1.0)), egui::StrokeKind::Inside);
            }
            if let Some(t) = self.thumbs.get(thumb) {
                d.image(*t, d.rect(tx + tw / 2.0 - 98.0, ty + 2.0, 196.0, 196.0));
            }
            d.text(tx + tw / 2.0, ty + 206.0, Align2::CENTER_CENTER, 20.0, label, if on { 1.0 } else { 0.66 });
            if r.clicked() {
                chosen = Some(name.to_owned());
            }
        }
        if let Some(name) = chosen {
            self.change_pack(|p| p.island = name);
        }
        if own && now == "own" && d.secondary("turn", "Turn your build", d.rect(80.0, 1000.0, 190.0, 48.0), true).clicked() {
            let path = game::pack_dir(self.folder()).join("island.txt");
            if let Ok(text) = std::fs::read_to_string(&path) {
                let _ = std::fs::write(path, islands::turn(&text));
                self.new_scene = true;
            }
        }
        let text = if self.inside.message.is_empty() { "New packs get a random island. Your own build can be a .schem, .litematic or .nbt file." } else { &self.inside.message };
        d.text(if now == "own" { 290.0 } else { 80.0 }, 1024.0, Align2::LEFT_CENTER, 20.0, text, 0.66);
    }

    fn use_build(&mut self, path: &std::path::Path) {
        let Some((folder, _)) = self.packs.get(self.current).cloned() else { return };
        match islands::read_schematic(path).and_then(|text| {
            let count = islands::count(&text);
            std::fs::write(game::pack_dir(&folder).join("island.txt"), text).map_err(|e| e.to_string())?;
            Ok(count)
        }) {
            Ok(count) => {
                self.change_pack(|p| p.island = "own".into());
                self.new_scene = true;
                self.inside.message = format!("{count} blocks. It builds itself up like the others.");
            }
            Err(e) => self.inside.message = e,
        }
    }

    /// The open list of a field. Returns true if it was handled.
    pub fn choice_popup(&mut self, d: &Draw) -> bool {
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        let half = (w - 16.0) / 2.0;
        let (entries, left, top): (Vec<String>, f32, f32) = match self.popup {
            Popup::From => {
                let Some(draft) = &self.draft else { return false };
                (std::iter::once("Nothing, an empty pack".to_owned()).chain(draft.sources.iter().map(source_name)).collect(), x, 296.0)
            }
            Popup::Version => (self.meta.versions.clone(), x + half + 16.0, 296.0),
            Popup::CopyFrom => (self.inside.sources.iter().map(source_name).collect(), x, 772.0),
            _ => return false,
        };
        let shown = entries.len().min(if self.popup == Popup::CopyFrom { 4 } else { 9 });
        let panel = d.rect(left, top, half, 56.0 * shown as f32 + 16.0);
        d.ui.interact(panel, d.ui.scope_id().with("choices"), Sense::click());
        d.painter.rect_filled(panel, 6.0 * d.s, Color32::from_rgb(20, 21, 24));
        // Long lists scroll, one line at a time.
        let (ctx, id) = (d.painter.ctx(), d.ui.scope_id().with(("choice-scroll", entries.len())));
        let hidden = (entries.len() - shown) as f32;
        let mut scroll = ctx.data(|m| m.get_temp::<f32>(id)).unwrap_or(0.0);
        if d.ui.rect_contains_pointer(panel) {
            scroll = (scroll - ctx.input(|i| i.smooth_scroll_delta().y) / d.s / 56.0).clamp(0.0, hidden);
            ctx.data_mut(|m| m.insert_temp(id, scroll));
        }
        if hidden > 0.0 {
            let (track, part) = (56.0 * shown as f32, shown as f32 / entries.len() as f32);
            d.painter.rect_filled(d.rect(left + half - 7.0, top + 8.0 + track * (1.0 - part) * scroll / hidden, 3.0, track * part), 0.0, d.white(0.4));
        }
        let first = scroll.round() as usize;
        for (line, (i, e)) in entries.iter().enumerate().skip(first).take(shown).enumerate() {
            let y = top + 8.0 + 56.0 * line as f32;
            let rect = d.rect(left + 8.0, y, half - 16.0, 56.0);
            let r = d.button(("choice", i), e, rect, true);
            if r.hovered() {
                d.fill(rect, 0.12);
            }
            d.text(left + 24.0, y + 28.0, Align2::LEFT_CENTER, 20.0, e, 1.0);
            if r.clicked() {
                let which = std::mem::replace(&mut self.popup, Popup::None);
                if which == Popup::CopyFrom {
                    self.inside.copy_from = i;
                } else if let Some(draft) = &mut self.draft {
                    if which == Popup::From {
                        draft.from = i.checked_sub(1)
                    } else {
                        draft.version.clone_from(e)
                    }
                    self.replan(d.painter.ctx());
                }
                break;
            }
        }
        true
    }

    /// The picture of a mod, or its first letter.
    pub fn icon(&mut self, d: &Draw, url: &str, title: &str, x: f32, y: f32, size: f32) {
        let texture = self.icons.get(d.painter.ctx(), url);
        d.face(texture, title, x, y, size);
    }

    /// Part of the island that is built while a new pack is put together.
    pub fn draft_progress(&self) -> f32 {
        match &self.draft {
            Some(d) if d.creating.is_some() => {
                let (done, total) = *d.loaded.lock().unwrap();
                0.6 + 0.4 * if total > 0 { done as f32 / total as f32 } else { 0.0 }
            }
            Some(d) if d.from.is_some() => {
                if matches!(d.plan, Some(Ok(_))) {
                    0.6
                } else {
                    0.35
                }
            }
            _ => 1.0,
        }
    }
}

fn source_name(s: &Source) -> String {
    if s.origin == "Loom" { s.title.clone() } else { format!("{}  ·  {}", s.title, s.origin) }
}

/// "3 mods updated. Sodium stays as it is, it would break another mod."
fn describe(change: &Change, verb: &str) -> String {
    let names = |l: &[String]| match l {
        [] => String::new(),
        [one] => one.clone(),
        [a, b] => format!("{a} and {b}"),
        more => format!("{} mods", more.len()),
    };
    let done = if change.done.is_empty() || verb.is_empty() { String::new() } else { format!("{} {verb}", names(&change.done)) };
    let kept = if change.kept.is_empty() {
        String::new()
    } else if verb == "updated" {
        format!("{} kept, the new version would break another mod", names(&change.kept))
    } else {
        format!("{} left out, not ready yet", names(&change.kept))
    };
    [done, kept].into_iter().filter(|s| !s.is_empty()).collect::<Vec<_>>().join("  ·  ")
}
