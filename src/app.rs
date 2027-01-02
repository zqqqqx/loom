//! The window: start view, accounts, running games and logs.
use crate::{
    account::Account,
    draw::{Draw, ERROR, WARNING, black, bold},
    game,
    games::{Game, Pack, Step},
    islands,
    logs::{self, Level, Line, Past, Tail},
    modrinth::Kind,
    net::Result,
    packs::{self, PackFile},
    pages::{Draft, Inside, Meta, Tab},
    scene::{self, SWITCH, Scene, View},
    session::{Session, SignIn},
    task::{Icons, Task},
};
use eframe::{
    egui::{self, Align2, Color32, FontFamily, FontId, Key, Rect, Sense, TextureHandle, TextureId, Vec2, ViewportCommand, pos2, vec2},
    egui_wgpu, wgpu,
};
use serde::{Deserialize, Serialize};
use std::{
    collections::{HashMap, HashSet},
    path::PathBuf,
    sync::Arc,
    time::Instant,
};

const SWITCH_TIME: f32 = 1.1;
const DIVE_TIME: f32 = 1.7;
const RETURN_TIME: f32 = 0.5;
/// Seconds of a switch in which only the old island is to be seen.
const NOTHING_BUILT: f32 = (scene::BUILD.start - SWITCH.start) / (SWITCH.end - SWITCH.start) * SWITCH_TIME;

enum Motion {
    Still,
    Switch { from: usize, since: Instant },
    Dive { since: Instant },
    Return { since: Instant },
}

#[derive(Clone, Copy, PartialEq)]
pub enum Page {
    Home,
    Accounts,
    Logs,
    New,
    Pack,
    Islands,
    Share,
    Modpacks,
    /// All packs in a list, to manage them.
    Library,
    /// Asked once: which modules the client starts with.
    Modules,
}
#[derive(Clone, Copy, PartialEq)]
pub enum Popup {
    None,
    Packs,
    Games,
    PackAccount,
    /// Another account for this running game.
    Switch(u64),
    /// Lists of the fields on the pages.
    From,
    Version,
    CopyFrom,
}
/// Which log is open.
#[derive(Clone, PartialEq)]
enum Shown {
    Game(u64),
    Past(PathBuf),
}

/// Developer option: start something after a second, save a picture `delay` seconds later, then quit.
pub struct Shot {
    pub path: String,
    pub action: String,
    pub delay: f32,
    /// Nothing happens before this time.
    pub pause: f32,
}

/// What Loom itself remembers.
#[derive(Serialize, Deserialize)]
#[serde(default)]
struct Config {
    /// All packs side by side instead of one alone.
    shelf: bool,
    /// Pages and islands change without moving.
    calm: bool,
    /// Folder of the pack that was open last.
    last: String,
    /// Accounts can be switched from inside a game.
    switch_in_game: bool,
    /// The player chose the modules, or Vanilla.
    asked: bool,
}
impl Default for Config {
    fn default() -> Self {
        Self { shelf: true, calm: false, last: String::new(), switch_in_game: true, asked: false }
    }
}
impl Config {
    fn load() -> Self {
        std::fs::read(game::root().join("config.json")).ok().and_then(|t| serde_json::from_slice(&t).ok()).unwrap_or_default()
    }
    fn save(&self) {
        // Losing this only costs the player one click.
        let _ = std::fs::create_dir_all(game::root()).and_then(|()| std::fs::write(game::root().join("config.json"), serde_json::to_vec(self)?));
    }
}

pub struct App {
    font: Option<Vec<bool>>,
    gpu: String,
    pub session: Session,
    config: Config,
    /// Folder and content of every pack.
    pub packs: Vec<(String, PackFile)>,
    pub current: usize,
    motion: Motion,
    pub page: Page,
    /// The pages that lead here, for going back.
    trail: Vec<Page>,
    pub popup: Popup,
    shown: Option<Shown>,
    /// The open earlier log, read once.
    past: Option<(PathBuf, Tail)>,
    level: Level,
    search: String,
    /// Games that already had their dive.
    dived: HashSet<u64>,
    pub library: crate::library::Library,
    pub share: crate::sharing::Share,
    pub finder: crate::sharing::Finder,
    /// Input that a test plays back, one entry per frame.
    events: std::collections::VecDeque<Vec<egui::Event>>,
    faces: HashMap<String, TextureHandle>,
    pub thumbs: Vec<TextureId>,
    pub icons: Icons,
    /// When the name in the corner started to be woven.
    woven_since: f64,
    over_mark: bool,
    pub meta: Meta,
    pub loading_meta: Option<Task<Result<Meta>>>,
    pub draft: Option<Draft>,
    pub tab: Tab,
    pub inside: Inside,
    /// The client's settings while the first question is open.
    pub choice: Option<crate::client::Settings>,
    pub update: crate::update::Update,
    pub picking: Option<Task<Option<PathBuf>>>,
    /// The islands changed and have to be loaded again.
    pub new_scene: bool,
    sway: Vec2,
    show_speed: bool,
    /// The sign-in code is in the clipboard.
    copied: bool,
    shot: Option<Shot>,
    pub started: Instant,
}

struct Islands {
    view: View,
    size: [u32; 2],
}
impl egui_wgpu::CallbackTrait for Islands {
    fn prepare(
        &self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        _: &egui_wgpu::ScreenDescriptor,
        encoder: &mut wgpu::CommandEncoder,
        resources: &mut egui_wgpu::CallbackResources,
    ) -> Vec<wgpu::CommandBuffer> {
        if let Some(scene) = resources.get_mut::<Scene>() {
            scene.render(device, queue, encoder, self.size, &self.view);
        }
        Vec::new()
    }
    fn paint(&self, _: egui::PaintCallbackInfo, pass: &mut wgpu::RenderPass<'static>, resources: &egui_wgpu::CallbackResources) {
        if let Some(scene) = resources.get::<Scene>() {
            scene.paint(pass);
        }
    }
}

/// Keeps the way back when `page` opens. A page that was already on the way is where the way ends.
fn walk(trail: &mut Vec<Page>, from: Page, page: Page) {
    match trail.iter().position(|p| *p == page) {
        Some(i) => trail.truncate(i),
        None if from != page => trail.push(from),
        None => {}
    }
}
fn ramp(t: f32, from: f32, to: f32) -> f32 {
    ((t - from) / (to - from)).clamp(0.0, 1.0)
}
fn minutes(since: Instant) -> String {
    match since.elapsed().as_secs() / 60 {
        m if m >= 60 => format!("{} h {} min", m / 60, m % 60),
        m => format!("{m} min"),
    }
}

/// Opens the folder with this file selected.
pub fn show_file(path: &std::path::Path) {
    use std::os::windows::process::CommandExt;
    let _ = std::process::Command::new("explorer").raw_arg(format!("/select,\"{}\"", path.display())).spawn();
}

/// Opens a web page or file with the program Windows uses for it.
pub fn open(target: impl AsRef<std::ffi::OsStr>) {
    let _ = std::process::Command::new("explorer").arg(target).spawn();
}

fn load_fonts(ctx: &egui::Context) {
    let windows = std::env::var("WINDIR").unwrap_or_else(|_| "C:/Windows".into());
    let mut fonts = egui::FontDefinitions::default();
    let fallback = fonts.families[&FontFamily::Proportional].clone();
    for (family, file) in [(FontFamily::Proportional, "SegUIVar.ttf"), (bold(), "seguisb.ttf"), (FontFamily::Monospace, "CascadiaMono.ttf")] {
        let list = fonts.families.entry(family).or_insert_with(|| fallback.clone());
        if let Ok(bytes) = std::fs::read(format!("{windows}/Fonts/{file}")) {
            list.insert(0, file.into());
            fonts.font_data.insert(file.into(), Arc::new(egui::FontData::from_owned(bytes)));
        }
    }
    ctx.set_fonts(fonts);
}

impl App {
    pub fn new(cc: &eframe::CreationContext<'_>, shot: Option<Shot>) -> Self {
        load_fonts(&cc.egui_ctx);
        // Unpacked modpack files from last time.
        let _ = std::fs::remove_dir_all(game::root().join("import"));
        let ctx = cc.egui_ctx.clone();
        let loading = Task::run(&cc.egui_ctx, crate::pages::load_meta);
        let gpu = cc.wgpu_render_state.as_ref().expect("wgpu backend");
        let mut app = Self {
            font: None,
            gpu: gpu.adapter.get_info().name,
            session: Session::new(move || ctx.request_repaint()),
            config: Config::load(),
            packs: Vec::new(),
            current: 0,
            icons: Icons::default(),
            woven_since: 0.0,
            over_mark: false,
            meta: Meta::default(),
            loading_meta: Some(loading),
            draft: None,
            tab: Tab::Items(Kind::Mod),
            inside: Inside::default(),
            choice: None,
            update: Default::default(),
            picking: None,
            new_scene: false,
            motion: Motion::Still,
            page: Page::Home,
            trail: Vec::new(),
            popup: Popup::None,
            shown: None,
            past: None,
            level: Level::Info,
            search: String::new(),
            dived: HashSet::new(),
            library: Default::default(),
            share: Default::default(),
            finder: Default::default(),
            events: Default::default(),
            faces: HashMap::new(),
            thumbs: Vec::new(),
            sway: Vec2::ZERO,
            show_speed: false,
            copied: false,
            shot,
            started: Instant::now(),
        };
        let last = app.config.last.clone();
        app.reload_packs(Some(&last));
        app.load_scene(gpu);
        // Settings that cannot be read are not touched. Their own page says what is wrong.
        app.choice = crate::client::Settings::load(&crate::client::shared()).ok();
        if !app.config.asked && app.shot.is_none() && app.choice.is_some() {
            app.page = Page::Modules;
        } else if app.packs.is_empty() {
            app.start_draft(&cc.egui_ctx, None);
        }
        app.session.let_games_ask(app.config.switch_in_game);
        app
    }

    fn load_scene(&mut self, gpu: &egui_wgpu::RenderState) {
        let own: Vec<String> = self.own_builds().into_iter().filter_map(|f| std::fs::read_to_string(f).ok()).collect();
        let (mut scene, font) = scene::load(&gpu.device, &gpu.queue, &own, gpu.target_format);
        let views = scene.thumbnails(&gpu.device, &gpu.queue, 192);
        let mut renderer = gpu.renderer.write();
        self.thumbs.drain(..).for_each(|t| renderer.free_texture(&t));
        self.thumbs = views.iter().map(|v| renderer.register_native_texture(&gpu.device, v, wgpu::FilterMode::Linear)).collect();
        renderer.callback_resources.insert(scene);
        self.font = font;
    }

    /// Files of the packs' own islands, in the order the scene knows them.
    fn own_builds(&self) -> Vec<PathBuf> {
        self.packs.iter().map(|(f, _)| game::pack_dir(f).join("island.txt")).filter(|p| p.exists()).collect()
    }
    /// Place of a pack's own island in the scene.
    pub fn own_index(&self, pack: usize) -> Option<usize> {
        let file = game::pack_dir(&self.packs.get(pack)?.0).join("island.txt");
        self.own_builds().iter().position(|p| *p == file).map(|i| islands::NAMES.len() + i)
    }
    /// Which island a pack shows.
    pub fn island(&self, pack: usize) -> usize {
        let Some((_, p)) = self.packs.get(pack) else { return 0 };
        let own = if p.island == "own" { self.own_index(pack) } else { None };
        own.filter(|i| *i < self.thumbs.len().max(islands::NAMES.len())).or_else(|| islands::NAMES.iter().position(|n| *n == p.island)).unwrap_or(0)
    }
    /// Reads the packs again and shows `folder` if it is there.
    pub fn reload_packs(&mut self, folder: Option<&str>) {
        self.packs = packs::all();
        let wanted = folder.and_then(|f| self.packs.iter().position(|(p, _)| p == f));
        self.current = wanted.unwrap_or(self.current).min(self.packs.len().saturating_sub(1));
        self.new_scene = true;
    }
    pub fn folder(&self) -> &str {
        self.packs.get(self.current).map_or("", |(f, _)| f)
    }
    pub fn title(&self, pack: usize) -> String {
        self.packs.get(pack).map(|(_, p)| p.title.clone()).unwrap_or_default()
    }

    /// The account the current pack would start with.
    fn account(&self) -> Option<Account> {
        let wanted = self.packs.get(self.current).map(|(_, p)| p.account.as_str());
        self.session.accounts().pick(wanted).cloned()
    }
    /// The game of the current pack that is still getting ready.
    pub fn starting<'a>(&self, games: &'a [Game]) -> Option<&'a Game> {
        games.iter().rev().find(|g| g.pack.folder == self.folder() && g.pid.is_none())
    }

    fn go_to(&mut self, pack: usize) {
        if self.page == Page::Home && matches!(self.motion, Motion::Still) {
            self.switch_to(pack);
        }
    }
    /// Puts another pack in front, also while the last change still runs.
    pub fn switch_to(&mut self, pack: usize) {
        if pack >= self.packs.len() || pack == self.current {
            return;
        }
        self.finish_rename();
        // On the shelf the islands glide, alone one falls apart and the next is built.
        if !self.config.calm && (!self.config.shelf || self.page == Page::Library) {
            self.motion = match self.motion {
                // Nothing of the next island is there yet, so it can still become another one.
                Motion::Switch { from, since } if since.elapsed().as_secs_f32() < NOTHING_BUILT => Motion::Switch { from, since },
                _ => Motion::Switch { from: self.current, since: Instant::now() },
            };
        }
        self.current = pack;
        self.config.last = self.folder().to_owned();
        self.config.save();
        self.popup = Popup::None;
        self.inside.message.clear();
        self.inside.sure = false;
        self.session.clear_notice();
    }
    pub fn back(&mut self) {
        self.show_page(self.trail.last().copied().unwrap_or(Page::Home));
    }
    pub fn show_page(&mut self, page: Page) {
        self.finish_rename();
        walk(&mut self.trail, self.page, page);
        if page == Page::Library {
            self.library.open();
            self.inside.message.clear();
            self.inside.sure = false;
        } else if page == Page::Home && self.config.shelf && matches!(self.motion, Motion::Switch { .. }) {
            self.motion = Motion::Still;
        }
        self.page = page;
        self.popup = Popup::None;
        self.past = None;
    }
    fn show_log(&mut self, shown: Shown) {
        self.show_page(Page::Logs);
        self.shown = Some(shown);
    }

    /// The first question is answered.
    pub fn asked(&mut self, ctx: &egui::Context) {
        self.config.asked = true;
        self.config.save();
        self.page = Page::Home;
        self.trail.clear();
        if self.packs.is_empty() {
            self.start_draft(ctx, None);
        }
    }
    pub fn play(&mut self) {
        self.play_at(None);
    }
    /// Starts the pack and goes straight to a world or server.
    pub fn play_at(&mut self, join: Option<crate::worlds::Join>) {
        match self.account() {
            Some(a) if !a.expired() => {
                let Some((folder, p)) = self.packs.get(self.current) else { return };
                let pack = Pack { title: p.title.clone(), folder: folder.clone(), version: p.version.clone(), island: self.island(self.current), memory: p.memory, plain: p.plain, join };
                self.session.play(&pack, &a);
            }
            _ => self.session.sign_in(),
        }
    }
    fn copy_code(&mut self, ctx: &egui::Context) {
        if let SignIn::Code { code, .. } = self.session.sign_in_state() {
            ctx.copy_text(code);
            self.copied = true;
        }
    }
    fn open_sign_in_page(&mut self, ctx: &egui::Context) {
        if let SignIn::Code { url, .. } = self.session.sign_in_state() {
            self.copy_code(ctx);
            if url.starts_with("https://") {
                open(url);
            }
        }
    }

    fn input(&mut self, ctx: &egui::Context) {
        let typing = ctx.memory(|m| m.focused().is_some());
        let (keys, enter) = ctx.input(|i| (i.key_pressed(Key::ArrowDown) as isize - i.key_pressed(Key::ArrowUp) as isize, i.key_pressed(Key::Enter)));
        let (step, speed, back) = ctx.input(|i| {
            let wheel: f32 = i.events.iter().filter_map(|e| if let egui::Event::MouseWheel { delta, .. } = e { Some(delta.y + delta.x) } else { None }).sum();
            let next = i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::ArrowDown) || wheel < 0.0;
            let before = i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::ArrowUp) || wheel > 0.0;
            (next as i32 - before as i32, i.key_pressed(Key::F), i.key_pressed(Key::Escape))
        });
        self.show_speed ^= speed && !typing;
        if back && self.popup != Popup::None {
            self.popup = Popup::None;
        } else if back && self.library.rename.take().is_none() && !self.packs.is_empty() {
            self.back();
        }
        // Tests only ask when they want to.
        if self.shot.is_none() || self.update_asked() {
            self.watch_update(ctx);
        }
        self.library_keys(keys, enter);
        if step != 0 && self.popup == Popup::None {
            self.go_to(self.current.wrapping_add_signed(step as isize));
        }
    }

    /// Starts the dive when a game comes up, and picks up textures and faces that arrived.
    fn follow(&mut self, ctx: &egui::Context, frame: &eframe::Frame, games: &[Game]) {
        for g in games.iter().filter(|g| g.step == Step::Running) {
            if self.dived.insert(g.id) && self.page == Page::Home && g.pack.folder == self.folder() && matches!(self.motion, Motion::Still) && !self.config.calm {
                self.motion = Motion::Dive { since: Instant::now() };
                self.popup = Popup::None;
            }
        }
        // The first download brings the textures and the font.
        let came = self.font.is_none() && games.iter().any(|g| g.pid.is_some());
        if (came || self.new_scene)
            && let Some(gpu) = frame.wgpu_render_state()
        {
            self.new_scene = false;
            self.load_scene(gpu);
        }
        for a in &self.session.accounts().list {
            if !self.faces.contains_key(&a.uuid)
                && let Some(face) = self.session.face(&a.uuid)
            {
                let image = egui::ColorImage::from_rgba_unmultiplied([8, 8], &face.concat());
                self.faces.insert(a.uuid.clone(), ctx.load_texture(&a.uuid, image, egui::TextureOptions::NEAREST));
            }
        }
        if self.session.sign_in_state() == SignIn::Idle {
            self.copied = false;
        }
    }
    fn face(&self, uuid: &str) -> Option<TextureId> {
        self.faces.get(uuid).map(TextureHandle::id)
    }
}

impl eframe::App for App {
    fn raw_input_hook(&mut self, _: &egui::Context, input: &mut egui::RawInput) {
        input.events.extend(self.events.pop_front().unwrap_or_default());
    }

    fn clear_color(&self, _: &egui::Visuals) -> [f32; 4] {
        [0.0, 0.0, 0.0, 1.0]
    }

    fn ui(&mut self, ui: &mut egui::Ui, frame: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
        let games = self.session.games();
        self.follow(&ctx, frame, &games);
        self.collect(&ctx);
        self.input(&ctx);
        let screen = ctx.content_rect();
        let s = screen.height() / 1080.0;

        // Where the animation stands: title and interface opacity, darkness, and the 3D view.
        let island = self.island(self.current);
        let (mut title, mut shown, mut interface, mut dark) = (1.0, self.current, 1.0, 0.0);
        let id = ui.scope_id();
        let calm = self.config.calm;
        let secs = |t: f32| if calm { 0.0 } else { t };
        let front = ctx.animate_value_with_time(id.with("shelf"), self.current as f32, secs(0.3));
        let mut view = if self.config.shelf && !matches!(self.page, Page::New | Page::Modpacks) {
            let all: Vec<usize> = (0..self.packs.len()).map(|i| self.island(i)).collect();
            View::shelf(&all, front)
        } else {
            View::still(island)
        };
        match self.motion {
            Motion::Still => {}
            Motion::Switch { from, since } => {
                let t = since.elapsed().as_secs_f32();
                view = View::switching(self.island(from), island, SWITCH.start + (SWITCH.end - SWITCH.start) * t / SWITCH_TIME);
                (title, shown) = if t < 0.25 { (1.0 - ramp(t, 0.05, 0.25), from) } else { (ramp(t, 0.3, 0.55), shown) };
                if t >= SWITCH_TIME {
                    self.motion = Motion::Still;
                }
            }
            Motion::Dive { since } => {
                let t = since.elapsed().as_secs_f32();
                interface = 1.0 - ramp(t, 0.0, 0.35);
                dark = ramp(t, DIVE_TIME - 0.3, DIVE_TIME);
                view.dive = t / DIVE_TIME;
                if t >= DIVE_TIME + 0.4 {
                    self.motion = Motion::Return { since: Instant::now() };
                }
            }
            Motion::Return { since } => {
                let t = since.elapsed().as_secs_f32();
                interface = ramp(t, 0.1, RETURN_TIME);
                dark = 1.0 - ramp(t, 0.0, RETURN_TIME);
                if t >= RETURN_TIME {
                    self.motion = Motion::Still;
                }
            }
        }
        let build = |t: f32| scene::BUILD.start + (scene::BUILD.end - scene::BUILD.start) * t;
        // While downloading, the island is the progress bar.
        if let Some(Step::Loading { done, total }) = self.starting(&games).map(|g| g.step)
            && total > 0
            && let Some(front) = view.placed.first_mut()
        {
            front.frame = build(done as f32 / total as f32);
        }
        // A new pack's island grows while its parts come together.
        if matches!(self.page, Page::New | Page::Modpacks) {
            let part = ctx.animate_value_with_time(id.with("draft"), self.draft_progress(), secs(0.7));
            view = View::building(self.draft.as_ref().map_or(0, |d| d.island), build(part));
        }
        // The island glides aside for pages and disappears behind those that need all the room.
        let ease = |t: f32| t * t * (3.0 - 2.0 * t);
        let aside = ease(ctx.animate_bool_with_time(id.with("aside"), self.page != Page::Home, secs(0.35)));
        let covered = ease(ctx.animate_bool_with_time(id.with("covered"), matches!(self.page, Page::Logs | Page::Islands), secs(0.25)));
        let left = ease(ctx.animate_bool_with_time(id.with("left"), !matches!(self.page, Page::Home | Page::Library), secs(0.35)));
        let right = ease(ctx.animate_bool_with_time(id.with("right"), self.page == Page::Library, secs(0.35)));
        view.shift = glam::vec2(-0.52, -0.16) * left + glam::vec2(crate::library::middle(screen.width() / s) * 2.0 * s / screen.width() - 1.0, 0.09) * right;
        view.placed.iter_mut().skip(1).filter(|p| !p.leaving).for_each(|p| p.light *= 1.0 - aside);
        view.placed.retain(|p| p.light > 0.01);

        // The island turns a little with the mouse and rests when the mouse does.
        let goal = ctx.pointer_hover_pos().filter(|_| !calm).map_or(Vec2::ZERO, |p| (p - screen.center()) / screen.size() * vec2(-0.12, 0.06));
        self.sway += (goal - self.sway) * (1.0 - (-6.0 * ctx.input(|i| i.stable_dt).min(0.1)).exp());
        view.sway = glam::vec2(self.sway.x, self.sway.y);
        if !matches!(self.motion, Motion::Still) || (covered < 1.0 && (goal - self.sway).length() > 2e-4) {
            ctx.request_repaint();
        } else if games.iter().any(|g| g.pid.is_some()) {
            // Playing times change once a minute.
            ctx.request_repaint_after(std::time::Duration::from_secs(20));
        }

        let painter = ui.painter().clone();
        if covered < 1.0 {
            let size = (screen.size() * ctx.pixels_per_point()).round();
            painter.add(egui_wgpu::Callback::new_paint_callback(screen, Islands { view, size: [size.x as u32, size.y as u32] }));
        }
        painter.rect_filled(screen, 0.0, Color32::from_rgba_unmultiplied(4, 5, 7, (covered * 255.0) as u8));

        // Title bar: drag to move, double click to maximise.
        let bar = ui.interact(Rect::from_min_size(screen.min, vec2(screen.width(), 104.0 * s)), id.with("bar"), Sense::click_and_drag());
        if bar.drag_started() {
            ctx.send_viewport_cmd(ViewportCommand::StartDrag);
        }
        if bar.double_clicked() {
            let full = ctx.input(|i| i.viewport().maximized.unwrap_or(false));
            ctx.send_viewport_cmd(ViewportCommand::Maximized(!full));
        }
        let font = self.font.clone();
        let mut d = Draw { ui, painter, origin: screen.min, s, w: screen.width() / s, font: font.as_ref(), alpha: interface };
        let busy = !matches!(self.motion, Motion::Still | Motion::Switch { .. });
        self.top_bar(&d, &games, busy);
        d.alpha = interface * (1.0 - aside);
        if self.page == Page::Home {
            self.home(&d, &games, title, shown);
        }
        d.alpha = interface * aside;
        match self.page {
            Page::Home => {}
            Page::Accounts => self.accounts_page(&d, &games),
            Page::Logs => self.logs_page(&d, &games),
            Page::New => self.new_page(&d),
            Page::Pack => self.pack_page(&d),
            Page::Islands => self.islands_page(&d),
            Page::Share => self.share_page(&d),
            Page::Modpacks => self.modpacks_page(&d),
            Page::Library => self.library_page(&d, &games),
            Page::Modules => self.modules_page(&d),
        }
        d.alpha = interface;
        self.popups(&d, &games);
        d.painter.rect_filled(screen, 0.0, black(dark));
        if self.show_speed {
            ctx.request_repaint();
            let ms = ctx.input(|i| i.stable_dt) * 1000.0;
            d.text(48.0, 110.0, Align2::LEFT_TOP, 18.0, &format!("{:.0} fps  {}", 1000.0 / ms.max(0.1), self.gpu), 0.8);
        }
        self.save_shot(&ctx);
    }
}

impl App {
    fn top_bar(&mut self, d: &Draw, games: &[Game], busy: bool) {
        let ctx = d.painter.ctx();
        let home = self.page == Page::Home;
        let first = self.page == Page::Modules;
        if !home && !first {
            d.strokes(&[(60.0, 47.0), (52.0, 56.0), (60.0, 65.0)], 1.0);
            if d.button("back", "Back", d.rect(36.0, 28.0, 156.0, 56.0), !self.packs.is_empty() || self.page == Page::Modpacks).clicked() {
                self.back();
            }
        }
        // Woven once at the start, and again whenever the mouse comes.
        let left = if home || first { 48.0 } else { 84.0 };
        let (over, time) = (d.ui.rect_contains_pointer(d.rect(left, 32.0, 128.0, 44.0)), ctx.input(|i| i.time));
        if over && !self.over_mark {
            self.woven_since = time;
        }
        self.over_mark = over;
        let woven = if self.config.calm { 1.0 } else { ((time - self.woven_since) / 0.9).min(1.0) as f32 };
        if woven < 1.0 {
            ctx.request_repaint();
        }
        d.mark(left, 42.0, 4.0, woven);
        for (i, label) in ["Close", "Minimize"].into_iter().enumerate() {
            let x = d.w - 58.0 - 56.0 * i as f32;
            let r = d.button(label, label, d.rect(x - 26.0, 30.0, 52.0, 52.0), true);
            let (a, k) = (if r.hovered() { 1.0 } else { 0.75 }, 6.5);
            if i == 0 {
                d.strokes(&[(x - k, 56.0 - k), (x + k, 56.0 + k)], a);
                d.strokes(&[(x - k, 56.0 + k), (x + k, 56.0 - k)], a);
            } else {
                d.strokes(&[(x - k, 56.0), (x + k, 56.0)], a);
            }
            if r.clicked() {
                ctx.send_viewport_cmd(if i == 0 { ViewportCommand::Close } else { ViewportCommand::Minimized(true) });
            }
        }
        let accounts = self.session.accounts();
        let mut right = d.w - 176.0;
        if let Some(a) = accounts.pick(None) {
            let w = d.text_width(20.0, &a.name) + 104.0;
            let rect = d.rect(right - w, 28.0, w, 56.0);
            let r = d.button("account", "Accounts", rect, !busy);
            if r.hovered() {
                d.fill(rect, 0.08);
            }
            d.face(self.face(&a.uuid), &a.name, right - w + 8.0, 36.0, 40.0);
            d.text(right - w + 64.0, 56.0, Align2::LEFT_CENTER, 20.0, &a.name, 1.0);
            d.strokes(&[(right - 30.0, 53.0), (right - 24.0, 59.0), (right - 18.0, 53.0)], 1.0);
            if r.clicked() {
                self.show_page(Page::Accounts);
            }
            right -= w + 8.0;
        }
        if !games.is_empty() {
            let rect = d.rect(right - 84.0, 28.0, 84.0, 56.0);
            let r = d.button("games", "Running games", rect, !busy);
            if r.hovered() || self.popup == Popup::Games {
                d.fill(rect, 0.12);
            }
            d.block(right - 72.0, 34.0, games.len());
            if r.clicked() {
                self.popup = if self.popup == Popup::Games { Popup::None } else { Popup::Games };
            }
        }
    }

    fn home(&mut self, d: &Draw, games: &[Game], title: f32, shown: usize) {
        let ctx = d.painter.ctx().clone();
        let x = d.w / 2.0;
        // A soft shade keeps the text readable.
        let mut shade = egui::Mesh::default();
        for (y, a) in [(520.0, 0.0), (1080.0, 0.82 * d.alpha)] {
            shade.colored_vertex(d.at(0.0, y), black(a));
            shade.colored_vertex(d.at(d.w, y), black(a));
        }
        shade.add_triangle(0, 1, 2);
        shade.add_triangle(1, 2, 3);
        d.painter.add(shade);

        let sign_in = self.session.sign_in_state();
        let heading = if let SignIn::Code { code, .. } = &sign_in { code.clone() } else { self.title(shown) };
        d.faded(title * (1.0 - self.picker_open(&ctx))).short_pixel(&heading, x, 726.0, 11.0, d.w - 160.0, true);
        let line = |text: &str| d.text(x, 850.0, Align2::CENTER_CENTER, 20.0, text, 0.74);
        let main = |label: &str, width: f32, enabled: bool, left: f32| d.primary(label, d.rect(left, 900.0, width, 64.0), enabled);
        let second = |label: &str, left: f32, width: f32, enabled: bool| d.secondary(("second", label), label, d.rect(left, 900.0, width, 64.0), enabled).clicked();

        let running = games.iter().any(|g| g.pack.folder == self.folder() && g.pid.is_some());
        if let SignIn::Code { url, .. } = &sign_in {
            let page = url.trim_start_matches("https://").trim_start_matches("www.");
            line(&if self.copied { format!("Copied  ·  Paste it on {page}") } else { format!("Click the code to copy it, then enter it on {page}") });
            if d.button("code", "Copy code", d.rect(x - 320.0, 715.0, 640.0, 110.0), true).clicked() {
                self.copy_code(&ctx);
            }
            if main("Open page", 288.0, true, x - 220.0) {
                self.open_sign_in_page(&ctx);
            }
            if second("Cancel", x + 84.0, 136.0, true) {
                self.session.cancel_sign_in();
            }
        } else if sign_in == SignIn::Contacting {
            line("Contacting Microsoft");
            main("Wait", 244.0, false, x - 122.0);
        } else if let Some(g) = self.starting(games) {
            let (id, step) = (g.id, g.step);
            let part = if let Step::Loading { done, total } = step
                && total > 0
            {
                line(&format!("Downloading  ·  {} of {} MB", done >> 20, total >> 20));
                done as f32 / total as f32
            } else {
                line(match step {
                    Step::Stopping => "Stopping",
                    Step::Starting => "Starting",
                    _ => "Checking files",
                });
                0.0
            };
            d.painter.rect_filled(d.rect(x - 180.0, 904.0, 360.0, 4.0), 0.0, d.white(0.16));
            d.painter.rect_filled(d.rect(x - 180.0, 904.0, 360.0 * part, 4.0), 0.0, d.white(1.0));
            let (cancel, _) = d.chip("Cancel", x + 46.0, 936.0);
            if cancel {
                self.session.stop(id);
            }
        } else {
            let account = self.account();
            let notice = self.session.notice();
            let expired = account.as_ref().is_none_or(Account::expired);
            match (&notice, &account) {
                (Some(n), _) => _ = line(&n.text),
                (None, None) => _ = line("Sign in with the Microsoft account that owns Minecraft"),
                _ => self.picker_button(d),
            }
            let label = match (expired, notice.is_some(), running) {
                (true, ..) => "Sign in",
                (_, true, _) => "Try again",
                (_, _, true) => "Play again",
                _ => "Play",
            };
            let width = if label.len() > 7 { 288.0 } else { 232.0 };
            let Some(a) = account else {
                if main(label, width, true, x - width / 2.0) {
                    self.session.sign_in();
                }
                return self.dots(d);
            };
            let who = d.text_width(20.0, &a.name) + 112.0;
            let last = if notice.as_ref().is_some_and(|n| n.log.is_some()) { "Open log" } else { "Mods" };
            let left = x - (width + 16.0 + who + 16.0 + 124.0) / 2.0;
            if main(label, width, true, left) {
                self.play();
            }
            let rect = d.rect(left + width + 16.0, 900.0, who, 64.0);
            let r = d.secondary("who", "", rect, true);
            d.face(self.face(&a.uuid), &a.name, left + width + 40.0, 918.0, 28.0);
            d.text(left + width + 80.0, 932.0, Align2::LEFT_CENTER, 20.0, &a.name, 1.0);
            let cx = left + width + 16.0 + who - 26.0;
            d.strokes(&[(cx - 6.0, 929.0), (cx, 935.0), (cx + 6.0, 929.0)], 1.0);
            if r.clicked() {
                self.popup = Popup::PackAccount;
            }
            if second(last, left + width + 32.0 + who, 124.0, true) {
                match notice.and_then(|n| n.log) {
                    Some(log) => self.show_log(Shown::Past(log)),
                    None => self.open_pack(&ctx),
                }
            }
        }
        self.dots(d);
    }

    /// The packs as dots, a new pack, and the version of Loom.
    fn dots(&mut self, d: &Draw) {
        let n = self.packs.len() as f32;
        let gap = ((d.w - 640.0) / n).min(22.0);
        for i in 0..self.packs.len() {
            let x = d.w / 2.0 + (i as f32 - (n - 1.0) / 2.0) * gap;
            let label = self.title(i);
            if d.button(("pack", i), &label, d.rect(x - gap / 2.0, 1008.0, gap, 40.0), true).clicked() {
                self.go_to(i);
            }
            d.painter.rect_filled(d.rect(x - 4.0, 1024.0, 8.0, 8.0), 0.0, d.white(if i == self.current { 1.0 } else { 0.32 }));
        }
        self.new_pack_button(d);
        self.update_corner(d);
    }
    /// A setting of Loom itself: all islands or only one on the start view.
    /// How long something moves, nothing if the player does not like that.
    pub fn secs(&self, time: f32) -> f32 {
        if self.config.calm { 0.0 } else { time }
    }
    pub fn view_setting(&mut self, d: &Draw) {
        d.text(d.w - 108.0, 1028.0, Align2::RIGHT_CENTER, 20.0, "Show all islands on the start view", 0.66);
        if d.toggle("view", "Show all islands on the start view", d.w - 92.0, 1016.0, self.config.shelf) {
            self.config.shelf ^= true;
            self.config.save();
        }
        let x = d.w - 108.0 - d.text_width(20.0, "Show all islands on the start view") - 48.0;
        d.text(x - 56.0, 1028.0, Align2::RIGHT_CENTER, 20.0, "Animations", 0.66);
        if d.toggle("calm", "Animations", x - 44.0, 1016.0, !self.config.calm) {
            self.config.calm ^= true;
            self.config.save();
        }
    }

    pub fn new_pack_button(&mut self, d: &Draw) {
        let r = d.button("new", "New pack", d.rect(40.0, 1000.0, 150.0, 56.0), true);
        let strength = if r.hovered() { 1.0 } else { 0.66 };
        d.strokes(&[(56.0, 1028.0), (72.0, 1028.0)], strength);
        d.strokes(&[(64.0, 1020.0), (64.0, 1036.0)], strength);
        d.text(86.0, 1028.0, Align2::LEFT_CENTER, 20.0, "New pack", strength);
        if r.clicked() {
            self.start_draft(d.painter.ctx(), None);
        }
    }

    /// One running game as a row. Returns whether the row and its stop button were clicked.
    fn game_row(&mut self, d: &Draw, g: &Game, x: f32, y: f32, w: f32, selected: bool) -> (bool, bool) {
        let rect = d.rect(x, y, w, 92.0);
        let r = d.button(("game", g.id, x as i32), &g.pack.title, rect, true);
        let hover = d.ui.rect_contains_pointer(rect);
        if hover || selected {
            d.fill(rect, 0.09);
        }
        if let Some(t) = self.thumbs.get(g.pack.island) {
            d.image(*t, d.rect(x + 8.0, y + 4.0, 84.0, 84.0));
        }
        d.strong(x + 104.0, y + 32.0, &g.pack.title);
        d.face(self.face(&g.uuid), &g.player, x + 104.0, y + 52.0, 20.0);
        let place = match g.step {
            Step::Running => g.place.as_str(),
            Step::Stopping => "Stopping",
            Step::Loading { .. } => "Downloading",
            _ => "Starting",
        };
        d.text(x + 132.0, y + 62.0, Align2::LEFT_CENTER, 17.0, &format!("{}  ·  {place}", g.player), 0.66);
        if hover {
            let label = if g.step == Step::Stopping { "Force" } else { "Stop" };
            let (stop, left) = d.chip(label, x + w - 16.0, y + 26.0);
            if g.line.is_open() && self.session.accounts().list.len() > 1 && d.chip("Switch", left - 8.0, y + 26.0).0 {
                self.popup = Popup::Switch(g.id);
            }
            return (r.clicked(), stop);
        }
        d.text(x + w - 16.0, y + 46.0, Align2::RIGHT_CENTER, 17.0, &minutes(g.since), 0.66);
        (r.clicked(), false)
    }

    fn popups(&mut self, d: &Draw, games: &[Game]) {
        if self.popup == Popup::Games && games.is_empty() {
            self.popup = Popup::None;
        }
        if self.popup == Popup::None {
            return;
        }
        // A click anywhere else closes the popup. Everything drawn after this lies above it.
        let outside = d.ui.interact(d.rect(0.0, 104.0, d.w, 976.0), d.ui.scope_id().with("outside"), Sense::click());
        let panel = |rect: Rect| {
            let blocker = d.ui.interact(rect, d.ui.scope_id().with("panel"), Sense::click());
            d.painter.rect_filled(rect, 6.0 * d.s, Color32::from_rgb(15, 16, 18));
            blocker
        };
        if self.picker(d, games) || self.choice_popup(d) {
            if outside.clicked() {
                self.popup = Popup::None;
            }
            return;
        }
        if self.popup == Popup::Games {
            let (w, rows) = (600.0, games.len().min(7));
            let (x, h) = (d.w - 176.0 - w, 92.0 * rows as f32 + 90.0);
            panel(d.rect(x, 100.0, w, h));
            for (i, g) in games.iter().rev().take(rows).enumerate() {
                let (open, stop) = self.game_row(d, g, x + 12.0, 112.0 + 92.0 * i as f32, w - 24.0, false);
                if stop {
                    self.session.stop(g.id);
                } else if open {
                    return self.show_log(Shown::Game(g.id));
                }
            }
            let y = 112.0 + 92.0 * rows as f32;
            d.line(x + 28.0, y + 8.0, w - 56.0);
            let r = d.button("earlier", "Earlier logs", d.rect(x + 12.0, y + 14.0, 200.0, 52.0), true);
            d.text(x + 28.0, y + 40.0, Align2::LEFT_CENTER, 20.0, "Earlier logs", if r.hovered() { 1.0 } else { 0.66 });
            if r.clicked() {
                let newest = games.last().map(|g| Shown::Game(g.id));
                self.show_page(Page::Logs);
                self.shown = newest;
            }
            if games.len() > 1 {
                let r = d.button("all", "Stop all", d.rect(x + w - 140.0, y + 14.0, 128.0, 52.0), true);
                d.text(x + w - 28.0, y + 40.0, Align2::RIGHT_CENTER, 20.0, "Stop all", if r.hovered() { 1.0 } else { 0.66 });
                if r.clicked() {
                    games.iter().filter(|g| g.step != Step::Stopping).for_each(|g| self.session.stop(g.id));
                }
            }
        } else {
            let accounts = self.session.accounts();
            let game = if let Popup::Switch(id) = self.popup { games.iter().find(|g| g.id == id) } else { None };
            let now = game.map(|g| g.uuid.clone()).or(self.account().map(|a| a.uuid));
            let (w, h) = (420.0, 64.0 * (accounts.list.len() + 1) as f32 + 24.0);
            let (x, top) = if game.is_some() { (d.w - 176.0 - w, 100.0) } else { (d.w / 2.0 - w / 2.0 + 60.0, 884.0 - h) };
            panel(d.rect(x, top, w, h));
            for (i, a) in accounts.list.iter().enumerate() {
                let y = top + 12.0 + 64.0 * i as f32;
                let rect = d.rect(x + 12.0, y, w - 24.0, 64.0);
                let r = d.button(("choose", &a.uuid), &a.name, rect, true);
                if r.hovered() || now.as_ref() == Some(&a.uuid) {
                    d.fill(rect, if r.hovered() { 0.14 } else { 0.08 });
                }
                d.face(self.face(&a.uuid), &a.name, x + 28.0, y + 14.0, 36.0);
                d.text(x + 80.0, y + 32.0, Align2::LEFT_CENTER, 20.0, &a.name, 1.0);
                if r.clicked() {
                    if let Some(g) = game {
                        if now.as_ref() != Some(&a.uuid) {
                            self.session.switch(g.id, &a.uuid);
                        }
                    } else {
                        let uuid = a.uuid.clone();
                        self.change_pack(|p| p.account = uuid);
                    }
                    self.popup = Popup::None;
                }
            }
            let y = top + h - 76.0;
            let rect = d.rect(x + 12.0, y, w - 24.0, 64.0);
            let r = d.button("manage", "Manage accounts", rect, true);
            if r.hovered() {
                d.fill(rect, 0.14);
            }
            d.text(x + 28.0, y + 32.0, Align2::LEFT_CENTER, 20.0, "Manage accounts", 0.8);
            if r.clicked() {
                self.show_page(Page::Accounts);
            }
        }
        if outside.clicked() {
            self.popup = Popup::None;
        }
    }

    fn accounts_page(&mut self, d: &Draw, games: &[Game]) {
        let ctx = d.painter.ctx().clone();
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        d.pixel("Accounts", x, 200.0, 8.0, false, Color32::WHITE);
        let accounts = self.session.accounts();
        let mut y = 312.0;
        for a in &accounts.list {
            let rect = d.rect(x - 16.0, y, w, 84.0);
            let r = d.button(("default", &a.uuid), &a.name, rect, true);
            let (hover, main) = (d.ui.rect_contains_pointer(rect), accounts.default == a.uuid);
            if main || hover {
                d.fill(rect, if main { 0.09 } else { 0.05 });
            }
            d.face(self.face(&a.uuid), &a.name, x, y + 16.0, 52.0);
            d.strong(x + 72.0, y + 30.0, &a.name);
            let playing: Vec<&str> = games.iter().filter(|g| g.uuid == a.uuid && g.step == Step::Running).map(|g| g.place.as_str()).collect();
            let line = match (a.expired(), playing.is_empty()) {
                (true, _) => "Has to sign in again".to_owned(),
                (_, true) => "Ready".into(),
                _ => format!("Playing  ·  {}", playing.join(", ")),
            };
            d.text(x + 72.0, y + 58.0, Align2::LEFT_CENTER, 17.0, &line, 0.66);
            if hover {
                let (out, _) = d.chip("Sign out", x - 16.0 + w - 16.0, y + 22.0);
                if out {
                    self.session.sign_out(&a.uuid);
                } else if r.clicked() {
                    self.session.set_default(&a.uuid);
                }
            } else if main {
                d.text(x - 16.0 + w - 16.0, y + 42.0, Align2::RIGHT_CENTER, 20.0, "Default", 0.66);
            }
            y += 92.0;
        }
        y += 24.0;
        if d.setting("Switch inside the game", "All mods in a game could then use your accounts. Loom can always switch them", x, 940.0, w - 32.0, self.config.switch_in_game) {
            self.config.switch_in_game ^= true;
            self.config.save();
            self.session.let_games_ask(self.config.switch_in_game);
        }
        match self.session.sign_in_state() {
            SignIn::Idle => {
                if d.primary("Add account", d.rect(x, y, 340.0, 64.0), true) {
                    self.session.sign_in();
                }
                let notice = self.session.notice().map(|n| n.text);
                let text = notice.as_deref().unwrap_or(if accounts.list.is_empty() { "Your password stays with Microsoft" } else { "Click an account to make it the default" });
                d.text(x + 364.0, y + 32.0, Align2::LEFT_CENTER, 17.0, text, 0.66);
            }
            SignIn::Contacting => {
                d.text(x, y + 32.0, Align2::LEFT_CENTER, 20.0, "Contacting Microsoft", 0.74);
            }
            SignIn::Code { code, url } => {
                d.pixel(&code, x, y, 8.0, false, Color32::WHITE);
                if d.button("code", "Copy code", d.rect(x, y - 10.0, 460.0, 84.0), true).clicked() {
                    self.copy_code(&ctx);
                }
                let page = url.trim_start_matches("https://").trim_start_matches("www.");
                d.text(
                    x,
                    y + 100.0,
                    Align2::LEFT_CENTER,
                    20.0,
                    &if self.copied { format!("Copied  ·  Paste it on {page}") } else { format!("Click the code to copy it, then enter it on {page}") },
                    0.74,
                );
                if d.primary("Open page", d.rect(x, y + 132.0, 288.0, 64.0), true) {
                    self.open_sign_in_page(&ctx);
                }
                if d.secondary("cancel", "Cancel", d.rect(x + 304.0, y + 132.0, 136.0, 64.0), true).clicked() {
                    self.session.cancel_sign_in();
                }
            }
        }
    }

    fn logs_page(&mut self, d: &Draw, games: &[Game]) {
        let (x, w) = (72.0, 520.0);
        let mut y = 150.0;
        for g in games.iter().rev().take(5) {
            let (open, stop) = self.game_row(d, g, x, y, w, self.shown == Some(Shown::Game(g.id)));
            if stop {
                self.session.stop(g.id);
            } else if open {
                self.shown = Some(Shown::Game(g.id));
            }
            y += 92.0;
        }
        let running: Vec<PathBuf> = games.iter().map(|g| g.log.clone()).collect();
        let earlier = logs::earlier(&running);
        // A game that just ended stays open as an earlier log.
        if let Some(Shown::Game(id)) = self.shown
            && !games.iter().any(|g| g.id == id)
        {
            self.shown = earlier.first().map(|p| Shown::Past(p.path.clone()));
        }
        if !earlier.is_empty() {
            y += if games.is_empty() { 0.0 } else { 36.0 };
            d.text(x + 16.0, y + 12.0, Align2::LEFT_CENTER, 20.0, "Earlier logs", 0.66);
            y += 40.0;
        }
        for p in earlier.iter().take(((1040.0 - y) / 60.0).max(0.0) as usize) {
            self.past_row(d, p, x, y, w);
            y += 60.0;
        }

        let (px, pw) = (680.0, d.w - 760.0);
        d.painter.rect_filled(d.rect(px, 150.0, pw, 866.0), 6.0 * d.s, Color32::from_rgb(13, 14, 16).gamma_multiply(d.alpha));
        let live = match &self.shown {
            Some(Shown::Game(id)) => games.iter().find(|g| g.id == *id).map(|g| g.tail.clone()),
            _ => None,
        };
        if let Some(Shown::Past(path)) = &self.shown
            && self.past.as_ref().is_none_or(|(p, _)| p != path)
        {
            let mut tail = Tail::default();
            tail.read(path);
            self.past = Some((path.clone(), tail));
        }
        d.pixel(if live.is_some() { "Live log" } else { "Log" }, px + 36.0, 178.0, 5.0, false, Color32::WHITE);
        if live.is_some() {
            d.painter.rect_filled(d.rect(px + 230.0, 194.0, 10.0, 10.0), 0.0, d.white(1.0));
        }
        let fits = |l: &Line, search: &str| l.level >= self.level && (search.is_empty() || l.text.to_lowercase().contains(search));
        let search = self.search.to_lowercase();
        let lines: Vec<Line> = match (&live, &self.past) {
            (Some(tail), _) => tail.lock().map(|t| t.lines.iter().filter(|l| fits(l, &search)).cloned().collect()).unwrap_or_default(),
            (None, Some((_, tail))) => tail.lines.iter().filter(|l| fits(l, &search)).cloned().collect(),
            _ => Vec::new(),
        };
        let (copy, left) = d.chip("Copy", px + pw - 36.0, 178.0);
        if copy {
            let text: Vec<String> = lines.iter().map(|l| format!("{} {}", l.time, l.text)).collect();
            d.painter.ctx().copy_text(text.join("\n"));
        }
        let level = match self.level {
            Level::Info => "All",
            Level::Warning => "Warnings",
            Level::Error => "Errors",
        };
        let (next, left) = d.chip(level, left - 12.0, 178.0);
        if next {
            self.level = match self.level {
                Level::Info => Level::Warning,
                Level::Warning => Level::Error,
                Level::Error => Level::Info,
            };
        }
        d.line(px + 36.0, 242.0, pw - 72.0);
        let field = d.rect(left - 272.0, 178.0, 260.0, 40.0);
        d.fill(field, 0.07);
        let size = 20.0 * d.s;
        let child = |name: &str, rect: Rect| egui::Ui::new(d.painter.ctx().clone(), d.ui.scope_id().with(name), egui::UiBuilder::new().layer_id(d.ui.layer_id()).max_rect(rect));
        let mut input = child("search", field.shrink2(vec2(14.0, 7.0) * d.s));
        let edit = egui::TextEdit::singleline(&mut self.search).hint_text("Search").frame(egui::Frame::NONE).font(FontId::proportional(size)).text_color(d.white(1.0)).desired_width(f32::INFINITY);
        input.add(edit);

        let area = d.rect(px + 36.0, 256.0, pw - 60.0, 736.0);
        let row = 32.0 * d.s;
        let mut list = child("lines", area);
        list.set_clip_rect(area);
        list.spacing_mut().item_spacing = Vec2::ZERO;
        let scroll = egui::ScrollArea::both().id_salt(("log", live.is_some())).auto_shrink(false).stick_to_bottom(live.is_some());
        let mono = FontId::monospace(17.0 * d.s);
        scroll.show_rows(&mut list, row, lines.len(), |ui, range| {
            for l in &lines[range] {
                let color = match l.level {
                    Level::Info => d.white(0.74),
                    Level::Warning => WARNING,
                    Level::Error => ERROR,
                };
                let galley = ui.painter().layout_no_wrap(l.text.clone(), mono.clone(), color);
                let (rect, _) = ui.allocate_exact_size(vec2(galley.size().x + 130.0 * d.s, row), Sense::hover());
                ui.painter().text(rect.left_center(), Align2::LEFT_CENTER, &l.time, mono.clone(), d.white(0.45));
                ui.painter().galley(pos2(rect.left() + 120.0 * d.s, rect.center().y - galley.size().y / 2.0), galley, color);
            }
        });
        if lines.is_empty() {
            let text = if self.shown.is_none() { "Choose a log on the left" } else { "Nothing here" };
            d.text(px + 36.0, 290.0, Align2::LEFT_CENTER, 20.0, text, 0.6);
        }
    }

    fn past_row(&mut self, d: &Draw, p: &Past, x: f32, y: f32, w: f32) {
        let rect = d.rect(x, y, w, 60.0);
        let r = d.button(("past", &p.path), &p.pack, rect, true);
        if r.hovered() || self.shown == Some(Shown::Past(p.path.clone())) {
            d.fill(rect, 0.09);
        }
        let title = self.packs.iter().find(|(f, _)| *f == p.pack).map_or(p.pack.as_str(), |(_, k)| &k.title);
        let end = d.text(x + 16.0, y + 30.0, Align2::LEFT_CENTER, 20.0, title, 1.0);
        if p.crashed {
            d.painter.text(pos2(end.right() + 10.0 * d.s, end.center().y), Align2::LEFT_CENTER, "crashed", FontId::proportional(20.0 * d.s), ERROR);
        }
        d.text(x + w - 16.0, y + 30.0, Align2::RIGHT_CENTER, 17.0, &p.when, 0.66);
        if r.clicked() {
            self.shown = Some(Shown::Past(p.path.clone()));
        }
    }

    fn save_shot(&mut self, ctx: &egui::Context) {
        let time = self.started.elapsed().as_secs_f32() - 1.0;
        let Some(shot) = &mut self.shot else { return };
        ctx.request_repaint();
        let due = time > shot.delay;
        // `first|second`: the second part runs one second before the picture.
        let (first, second) = shot.action.split_once('|').map(|(a, b)| (a.to_owned(), b.to_owned())).unwrap_or((shot.action.clone(), String::new()));
        let actions = if time > shot.pause && !first.is_empty() {
            shot.action = format!("|{second}");
            first
        } else if time > shot.delay - 1.0 && !second.is_empty() {
            shot.action.clear();
            second.clone()
        } else {
            String::new()
        };
        let mut rest = actions.split('+');
        while let Some(action) = rest.next() {
            // `click:640x360` in points, `type:text`, `wheel:-90`, and `wait:2` seconds before the rest.
            if let Some((x, y)) = action.strip_prefix("click:").and_then(|p| p.split_once('x')) {
                let pos = pos2(x.parse().expect("x"), y.parse().expect("y"));
                let button = |pressed| egui::Event::PointerButton { pos, button: egui::PointerButton::Primary, pressed, modifiers: egui::Modifiers::NONE };
                self.events.extend([vec![egui::Event::PointerMoved(pos)], vec![button(true)], vec![button(false)]]);
                continue;
            }
            if let Some((x, y)) = action.strip_prefix("hover:").and_then(|p| p.split_once('x')) {
                self.events.push_back(vec![egui::Event::PointerMoved(pos2(x.parse().expect("x"), y.parse().expect("y")))]);
                continue;
            }
            if let Some(key) = action.strip_prefix("key:").and_then(Key::from_name) {
                let press = |pressed| vec![egui::Event::Key { key, physical_key: None, pressed, repeat: false, modifiers: egui::Modifiers::NONE }];
                self.events.extend([press(true), press(false)]);
                continue;
            }
            if let Some((w, h)) = action.strip_prefix("size:").and_then(|p| p.split_once('x')) {
                ctx.send_viewport_cmd(ViewportCommand::InnerSize(vec2(w.parse().expect("width"), h.parse().expect("height"))));
                continue;
            }
            if let Some(text) = action.strip_prefix("type:") {
                self.events.push_back(vec![egui::Event::Text(text.to_owned())]);
                continue;
            }
            if let Some(lines) = action.strip_prefix("wheel:") {
                // Over the list, wherever the click before went. `wheel:-90@200x400` scrolls somewhere else.
                let (lines, at) = lines.split_once('@').unwrap_or((lines, "700x300"));
                let (x, y) = at.split_once('x').expect("position");
                self.events.push_back(vec![egui::Event::PointerMoved(pos2(x.parse().expect("x"), y.parse().expect("y")))]);
                let delta = vec2(0.0, lines.parse().expect("points"));
                self.events.push_back(vec![egui::Event::MouseWheel {
                    unit: egui::MouseWheelUnit::Point,
                    source: egui::MouseWheelSource::Wheel,
                    delta,
                    phase: egui::TouchPhase::Move,
                    modifiers: egui::Modifiers::NONE,
                }]);
                continue;
            }
            if let Some(seconds) = action.strip_prefix("wait:") {
                if let Some(shot) = &mut self.shot {
                    shot.pause = time + seconds.parse::<f32>().expect("seconds");
                    shot.action = format!("{}|{second}", rest.collect::<Vec<_>>().join("+"));
                }
                break;
            }
            match action {
                "switch" => self.go_to(self.current + 1),
                "dive" => self.motion = Motion::Dive { since: Instant::now() },
                "play" => self.play(),
                "accounts" => self.show_page(Page::Accounts),
                "new" => self.start_draft(ctx, self.packs.first().map(|(_, p)| ("Loom".to_owned(), p.title.clone())).as_ref().map(|(a, b)| (a.as_str(), b.as_str()))),
                "pack" => self.open_pack(ctx),
                "settings" => self.tab = Tab::Settings,
                "client" => self.tab = Tab::Client,
                "join" => {
                    let world = crate::worlds::places(&crate::game::pack_dir(self.folder())).first_world();
                    self.play_at(world);
                }
                "worlds" => self.tab = Tab::Worlds,
                "pictures" => self.tab = Tab::Pictures,
                "islands" => self.show_page(Page::Islands),
                "update" => self.check_update(ctx, true),
                "download" => self.get_update(ctx),
                "modules" => self.page = Page::Modules,
                "import" => {
                    let from = std::env::var("LOOM_FROM").unwrap_or("NoRisk|Test".into());
                    self.start_draft(ctx, from.split_once('|'));
                }
                // Waits until the plan is ready.
                "create" if self.draft.as_ref().is_some_and(Draft::ready) => self.create_draft(ctx),
                "create" => {
                    if let Some(shot) = &mut self.shot {
                        shot.action = "create".into();
                    }
                }
                "share" => self.open_share(),
                "save" => self.save_share(ctx, std::env::var_os("LOOM_FILE").map(Into::into)),
                "modpacks" => self.open_finder(),
                "library" => self.show_page(Page::Library),
                "packs" => self.open_picker(),
                "one" => self.config.shelf = false,
                "file" => self.take_file(ctx, std::env::var("LOOM_FILE").unwrap_or_default().into()),
                "logs" => {
                    let first = self.session.games().first().map(|g| Shown::Game(g.id));
                    self.show_page(Page::Logs);
                    self.shown = first;
                }
                "games" => self.popup = Popup::Games,
                "who" => self.popup = Popup::PackAccount,
                "stop" => self.session.games().iter().for_each(|g| self.session.stop(g.id)),
                "signin" => self.session.sign_in(),
                _ => {}
            }
        }
        if let Some(Shot { path, .. }) = self.shot.take_if(|_| due) {
            let close = ctx.clone();
            ctx.request_screenshot(move |image| {
                image::save_buffer(path, image.as_raw(), image.width() as u32, image.height() as u32, image::ColorType::Rgba8).expect("write png");
                close.send_viewport_cmd(ViewportCommand::Close);
            });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Page, walk};

    #[test]
    fn back_leads_to_where_a_page_was_opened() {
        let (mut trail, mut page) = (Vec::new(), Page::Home);
        let mut go = |next| {
            walk(&mut trail, page, next);
            page = next;
            trail.clone()
        };
        go(Page::Library);
        assert!(go(Page::Share) == [Page::Home, Page::Library]);
        assert!(go(Page::Library) == [Page::Home]);
        go(Page::New);
        go(Page::Modpacks);
        // A found modpack opens the page for new packs again.
        assert!(go(Page::New) == [Page::Home, Page::Library]);
        assert!(go(Page::New) == [Page::Home, Page::Library]);
        assert!(go(Page::Home).is_empty());
    }

    /// Without eframe's clipboard feature, copying the sign-in code silently does nothing.
    #[test]
    fn clipboard_support_is_compiled_in() {
        let manifest = include_str!("../Cargo.toml");
        assert!(manifest.lines().any(|l| l.starts_with("eframe") && l.contains("\"clipboard\"")));
    }
}
