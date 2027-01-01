//! The window: start view, pack switch, sign-in, loading and the dive into the game.
// shortcut: packs are still fixed and only the first one can be played, real packs come with stage 3
use crate::{
    game,
    scene::{self, SETTLED, SWITCH, Scene, View},
    session::{Session, Stage},
};
use eframe::{
    egui::{
        self, Align2, Color32, FontId, Key, Pos2, Rect, Sense, Stroke, Vec2, ViewportCommand, pos2,
        vec2,
    },
    egui_wgpu, wgpu,
};
use std::{
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    time::Instant,
};

const PACKS: [&str; 4] = ["Fabric 26.3", "Survival", "Adventure", "PvP"];
const VERSION: &str = "26.3";
const FOLDER: &str = "fabric-26.3";
const SWITCH_TIME: f32 = 1.1;
const DIVE_TIME: f32 = 1.7;
const RETURN_TIME: f32 = 0.5;

enum Motion {
    Still,
    Switch {
        from: usize,
        since: Instant,
    },
    Dive {
        since: Instant,
    },
    /// The game is running and the window is hidden.
    Away,
    Return {
        since: Instant,
    },
}

/// Developer option: start a motion after a second, save a picture `delay` seconds later, then quit.
pub struct Shot {
    pub path: String,
    pub action: String,
    pub delay: f32,
}

pub struct App {
    font: Option<Vec<bool>>,
    gpu: String,
    session: Session,
    last_stage: Stage,
    show_window: Arc<dyn Fn(bool) + Send + Sync>,
    /// Set by the tray icon and when the game ends.
    wake: Arc<AtomicBool>,
    tray: Option<tray_icon::TrayIcon>,
    /// The sign-in code is in the clipboard.
    copied: bool,
    current: usize,
    motion: Motion,
    sway: Vec2,
    show_speed: bool,
    shot: Option<Shot>,
    started: Instant,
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
    fn paint(
        &self,
        _: egui::PaintCallbackInfo,
        pass: &mut wgpu::RenderPass<'static>,
        resources: &egui_wgpu::CallbackResources,
    ) {
        if let Some(scene) = resources.get::<Scene>() {
            scene.paint(pass);
        }
    }
}

fn white(alpha: f32) -> Color32 {
    Color32::from_white_alpha((alpha.clamp(0.0, 1.0) * 255.0) as u8)
}
fn ramp(t: f32, from: f32, to: f32) -> f32 {
    ((t - from) / (to - from)).clamp(0.0, 1.0)
}

/// Text in the game's bitmap font. `pos` is the top centre, or the top left corner if `left`.
fn pixel_text(
    painter: &egui::Painter,
    font: Option<&Vec<bool>>,
    text: &str,
    pos: Pos2,
    px: f32,
    left: bool,
    color: Color32,
) {
    let Some(font) = font else {
        painter.text(
            pos,
            if left {
                Align2::LEFT_TOP
            } else {
                Align2::CENTER_TOP
            },
            text,
            FontId::monospace(px * 8.0),
            color,
        );
        return;
    };
    let scale = painter.ctx().pixels_per_point();
    let px = (px * scale).round().max(1.0) / scale;
    let (mut x, mut dots) = (0, Vec::new());
    for c in text.bytes().filter(u8::is_ascii) {
        let (cx, cy) = (usize::from(c % 16) * 8, usize::from(c / 16) * 8);
        let glyph: Vec<(usize, usize)> = (0..64)
            .map(|i| (i % 8, i / 8))
            .filter(|(i, j)| font[(cy + j) * 128 + cx + i])
            .collect();
        x += match glyph.iter().map(|g| g.0).max() {
            Some(width) => {
                dots.extend(glyph.iter().map(|(i, j)| (x + i, *j)));
                width + 2
            }
            None => 4,
        };
    }
    let origin = if left {
        pos
    } else {
        pos2(pos.x - x as f32 * px / 2.0, pos.y)
    };
    let origin = pos2(
        (origin.x * scale).round() / scale,
        (origin.y * scale).round() / scale,
    );
    let mut mesh = egui::Mesh::default();
    for (i, j) in dots {
        mesh.add_colored_rect(
            Rect::from_min_size(origin + vec2(i as f32, j as f32) * px, Vec2::splat(px)),
            color,
        );
    }
    painter.add(mesh);
}

/// A small grass block for the tray.
fn tray_image() -> tray_icon::Icon {
    let pixel = |i: u32| {
        let (x, y) = (i % 16, i / 16);
        if y < 4 + (x * 7 + 3) % 3 {
            [106, 170, 64, 255]
        } else if (x * 5 + y * 3) % 7 == 0 {
            [110, 78, 54, 255]
        } else {
            [134, 96, 67, 255]
        }
    };
    tray_icon::Icon::from_rgba((0..256).flat_map(pixel).collect(), 16, 16).expect("16x16 icon")
}

/// Opens a web page or file with the program Windows uses for it.
fn open(target: impl AsRef<std::ffi::OsStr>) {
    let _ = std::process::Command::new("explorer").arg(target).spawn();
}

/// Texts of the two buttons and the line above them.
struct Controls {
    line: String,
    main: &'static str,
    enabled: bool,
    second: Option<(&'static str, bool)>,
}

fn controls(stage: &Stage, playable: bool, copied: bool) -> Controls {
    let c = |line: &str, main, enabled, second| Controls {
        line: line.into(),
        main,
        enabled,
        second,
    };
    match stage {
        _ if !playable => c("Sample pack", "Play", false, None),
        Stage::SignedOut => c(
            "Sign in with the Microsoft account that owns Minecraft",
            "Sign in",
            true,
            None,
        ),
        Stage::Code { url, .. } => {
            let page = url
                .trim_start_matches("https://")
                .trim_start_matches("www.");
            let line = if copied {
                format!("Copied  ·  Paste it on {page}")
            } else {
                format!("Click the code to copy it, then enter it on {page}")
            };
            c(&line, "Open page", true, Some(("Cancel", true)))
        }
        Stage::Busy(what) => c(what, "Wait", false, None),
        Stage::Ready => c(
            "Minecraft 26.3  ·  Fabric",
            "Play",
            true,
            Some(("Mods", false)),
        ),
        Stage::Loading { done, total } => c(
            &format!("Downloading  ·  {} of {} MB", done >> 20, total >> 20),
            "",
            false,
            None,
        ),
        Stage::Running => c("Minecraft is running", "Playing", false, None),
        Stage::Failed(message, log) => c(
            message,
            "Try again",
            true,
            log.then_some(("Open log", true)),
        ),
    }
}

impl App {
    pub fn new(cc: &eframe::CreationContext<'_>, shot: Option<Shot>) -> Self {
        let gpu = cc.wgpu_render_state.as_ref().expect("wgpu backend");
        let (scene, font) = scene::load(&gpu.device, &gpu.queue, gpu.target_format);
        gpu.renderer.write().callback_resources.insert(scene);
        let windows = std::env::var("WINDIR").unwrap_or_else(|_| "C:/Windows".into());
        if let Ok(bytes) = std::fs::read(format!("{windows}/Fonts/SegUIVar.ttf")) {
            let mut fonts = egui::FontDefinitions::default();
            fonts
                .font_data
                .insert("segoe".into(), Arc::new(egui::FontData::from_owned(bytes)));
            fonts
                .families
                .entry(egui::FontFamily::Proportional)
                .or_default()
                .insert(0, "segoe".into());
            cc.egui_ctx.set_fonts(fonts);
        }
        // Hidden windows are not redrawn, so the tray and the game thread talk to the window directly.
        // Weak, because the program only ends once nobody holds the window any more.
        let window = cc.winit_window().map(Arc::downgrade);
        let take_focus = shot.is_none();
        let show_window: Arc<dyn Fn(bool) + Send + Sync> = Arc::new(move |show| {
            if let Some(w) = window.as_ref().and_then(std::sync::Weak::upgrade) {
                w.set_visible(show);
                if show && take_focus {
                    w.focus_window();
                }
            }
        });
        let wake = Arc::new(AtomicBool::new(false));
        let come_back = {
            let (show, wake, ctx) = (show_window.clone(), wake.clone(), cc.egui_ctx.clone());
            move |back: bool| {
                if back {
                    wake.store(true, Ordering::Relaxed);
                    show(true);
                }
                ctx.request_repaint();
            }
        };
        let from_tray = come_back.clone();
        tray_icon::TrayIconEvent::set_event_handler(Some(move |e| {
            if matches!(
                e,
                tray_icon::TrayIconEvent::Click {
                    button_state: tray_icon::MouseButtonState::Up,
                    ..
                }
            ) {
                from_tray(true);
            }
        }));
        let session = Session::new(come_back);
        Self {
            font,
            gpu: gpu.adapter.get_info().name,
            last_stage: session.stage(),
            session,
            show_window,
            wake,
            tray: None,
            copied: false,
            current: 0,
            motion: Motion::Still,
            sway: Vec2::ZERO,
            show_speed: false,
            shot,
            started: Instant::now(),
        }
    }

    fn go_to(&mut self, pack: usize) {
        let free = matches!(
            self.last_stage,
            Stage::SignedOut | Stage::Ready | Stage::Failed(..)
        );
        if free
            && matches!(self.motion, Motion::Still)
            && pack < PACKS.len()
            && pack != self.current
        {
            self.motion = Motion::Switch {
                from: self.current,
                since: Instant::now(),
            };
            self.current = pack;
        }
    }

    fn input(&mut self, ctx: &egui::Context) {
        let (step, enter, speed) = ctx.input(|i| {
            let wheel: f32 = i
                .events
                .iter()
                .filter_map(|e| {
                    if let egui::Event::MouseWheel { delta, .. } = e {
                        Some(delta.y + delta.x)
                    } else {
                        None
                    }
                })
                .sum();
            let next =
                i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::ArrowDown) || wheel < 0.0;
            let back = i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::ArrowUp) || wheel > 0.0;
            (
                next as i32 - back as i32,
                i.key_pressed(Key::Enter),
                i.key_pressed(Key::F),
            )
        });
        self.show_speed ^= speed;
        if step != 0 {
            self.go_to(self.current.wrapping_add_signed(step as isize));
        }
        if enter {
            self.main_button(ctx);
        }
    }

    fn main_button(&mut self, ctx: &egui::Context) {
        if self.current != 0 || !matches!(self.motion, Motion::Still) {
            return;
        }
        match &self.last_stage {
            Stage::SignedOut => self.session.sign_in(),
            Stage::Code { url, .. } => {
                if url.starts_with("https://") {
                    open(url);
                }
                self.copy_code(ctx);
            }
            Stage::Ready | Stage::Failed(..) => self.session.play(VERSION, FOLDER),
            Stage::Busy(_) | Stage::Loading { .. } | Stage::Running => {}
        }
    }

    fn copy_code(&mut self, ctx: &egui::Context) {
        if let Stage::Code { code, .. } = &self.last_stage {
            ctx.copy_text(code.clone());
            self.copied = true;
        }
    }

    fn second_button(&self) {
        match self.last_stage {
            Stage::Code { .. } => self.session.cancel(),
            Stage::Failed(_, true) => open(game::pack_dir(FOLDER).join("logs").join("latest.log")),
            _ => {}
        }
    }

    /// Reacts to what the background threads did since the last picture.
    fn follow_session(&mut self, frame: &eframe::Frame) {
        let stage = self.session.stage();
        if stage != self.last_stage {
            if stage == Stage::Running {
                self.motion = Motion::Dive {
                    since: Instant::now(),
                };
            }
            // The first download brings the textures and the font.
            if self.font.is_none()
                && matches!(stage, Stage::Busy(_))
                && let Some(gpu) = frame.wgpu_render_state()
            {
                let (scene, font) = scene::load(&gpu.device, &gpu.queue, gpu.target_format);
                gpu.renderer.write().callback_resources.insert(scene);
                self.font = font;
            }
            self.copied = false;
            self.last_stage = stage;
        }
        let running = self.last_stage == Stage::Running;
        if !running {
            self.tray = None;
        }
        let woken = self.wake.swap(false, Ordering::Relaxed);
        match self.motion {
            Motion::Dive { since } if since.elapsed().as_secs_f32() > DIVE_TIME + 0.1 => {
                self.motion = if running {
                    Motion::Away
                } else {
                    Motion::Return {
                        since: Instant::now(),
                    }
                };
                if running {
                    self.tray = tray_icon::TrayIconBuilder::new()
                        .with_tooltip("Loom")
                        .with_icon(tray_image())
                        .build()
                        .ok();
                    // Without a tray icon the window could not be brought back by hand, so it stays.
                    if self.tray.is_some() {
                        (self.show_window)(false);
                    }
                }
            }
            Motion::Away if woken || !running => {
                self.motion = Motion::Return {
                    since: Instant::now(),
                }
            }
            _ => {}
        }
    }
}

impl eframe::App for App {
    fn clear_color(&self, _: &egui::Visuals) -> [f32; 4] {
        [0.0, 0.0, 0.0, 1.0]
    }

    fn ui(&mut self, ui: &mut egui::Ui, frame: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
        self.follow_session(frame);
        self.input(&ctx);
        let screen = ctx.content_rect();
        let s = screen.height() / 1080.0;

        // Where the animation stands: title and interface opacity, darkness, and the 3D view.
        let (mut title, mut shown, mut interface, mut dark) = (1.0, self.current, 1.0, 0.0);
        let mut view = View {
            current: self.current,
            leaving: None,
            frame: SETTLED,
            dive: 0.0,
            sway: glam::Vec2::ZERO,
        };
        match self.motion {
            Motion::Still => {}
            Motion::Switch { from, since } => {
                let t = since.elapsed().as_secs_f32();
                view.leaving = Some(from);
                view.frame = SWITCH.start + (SWITCH.end - SWITCH.start) * t / SWITCH_TIME;
                (title, shown) = if t < 0.25 {
                    (1.0 - ramp(t, 0.05, 0.25), from)
                } else {
                    (ramp(t, 0.3, 0.55), self.current)
                };
                if t >= SWITCH_TIME {
                    self.motion = Motion::Still;
                }
            }
            Motion::Dive { since } => {
                let t = since.elapsed().as_secs_f32();
                interface = 1.0 - ramp(t, 0.0, 0.35);
                dark = ramp(t, DIVE_TIME - 0.3, DIVE_TIME);
                view.dive = t / DIVE_TIME;
            }
            Motion::Away => (interface, dark) = (0.0, 1.0),
            Motion::Return { since } => {
                let t = since.elapsed().as_secs_f32();
                interface = ramp(t, 0.1, RETURN_TIME);
                dark = 1.0 - ramp(t, 0.0, RETURN_TIME);
                if t >= RETURN_TIME {
                    self.motion = Motion::Still;
                }
            }
        }
        // While downloading, the island is the progress bar.
        if let Stage::Loading { done, total } = self.last_stage
            && total > 0
        {
            view.frame = scene::BUILD.start
                + (scene::BUILD.end - scene::BUILD.start) * (done as f32 / total as f32);
        }
        let moving = !matches!(self.motion, Motion::Still | Motion::Away);

        // The island turns a little with the mouse and rests when the mouse does.
        let goal = ctx.pointer_hover_pos().map_or(Vec2::ZERO, |p| {
            (p - screen.center()) / screen.size() * vec2(-0.12, 0.06)
        });
        self.sway +=
            (goal - self.sway) * (1.0 - (-6.0 * ctx.input(|i| i.stable_dt).min(0.1)).exp());
        view.sway = glam::vec2(self.sway.x, self.sway.y);
        if moving || (goal - self.sway).length() > 2e-4 {
            ctx.request_repaint();
        }

        let painter = ui.painter().clone();
        let size = (screen.size() * ctx.pixels_per_point()).round();
        painter.add(egui_wgpu::Callback::new_paint_callback(
            screen,
            Islands {
                view,
                size: [size.x as u32, size.y as u32],
            },
        ));

        // A soft shade keeps the text readable.
        let mut shade = egui::Mesh::default();
        for (y, a) in [
            (screen.bottom() - 560.0 * s, 0.0),
            (screen.bottom(), 0.82 * interface),
        ] {
            let c = Color32::from_black_alpha((a * 255.0) as u8);
            shade.colored_vertex(pos2(screen.left(), y), c);
            shade.colored_vertex(pos2(screen.right(), y), c);
        }
        shade.add_triangle(0, 1, 2);
        shade.add_triangle(1, 2, 3);
        painter.add(shade);

        // Title bar: drag to move, double click to maximise.
        let bar = ui.interact(
            Rect::from_min_size(screen.min, vec2(screen.width(), 104.0 * s)),
            ui.scope_id().with("bar"),
            Sense::click_and_drag(),
        );
        if bar.drag_started() {
            ctx.send_viewport_cmd(ViewportCommand::StartDrag);
        }
        if bar.double_clicked() {
            let full = ctx.input(|i| i.viewport().maximized.unwrap_or(false));
            ctx.send_viewport_cmd(ViewportCommand::Maximized(!full));
        }
        let button = |id: &str, label: &str, enabled: bool, rect: Rect| {
            let r = ui.interact(
                rect,
                ui.scope_id().with(id),
                if enabled {
                    Sense::click()
                } else {
                    Sense::hover()
                },
            );
            r.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, enabled, label));
            if enabled {
                r.on_hover_cursor(egui::CursorIcon::PointingHand)
            } else {
                r
            }
        };
        let font = self.font.as_ref();
        let small = FontId::proportional(20.0 * s);
        pixel_text(
            &painter,
            font,
            "LOOM",
            screen.min + vec2(48.0, 40.0) * s,
            4.0 * s,
            true,
            white(interface),
        );
        for (i, (id, label)) in [("close", "Close"), ("minimize", "Minimize")]
            .into_iter()
            .enumerate()
        {
            let c = pos2(
                screen.right() - (58.0 + 56.0 * i as f32) * s,
                screen.top() + 56.0 * s,
            );
            let r = button(
                id,
                label,
                true,
                Rect::from_center_size(c, Vec2::splat(52.0 * s)),
            );
            let stroke = Stroke::new(
                1.6 * s,
                white(interface * if r.hovered() { 1.0 } else { 0.75 }),
            );
            let d = 6.5 * s;
            if i == 0 {
                painter.line_segment([c - vec2(d, d), c + vec2(d, d)], stroke);
                painter.line_segment([c + vec2(-d, d), c + vec2(d, -d)], stroke);
            } else {
                painter.line_segment([c - vec2(d, 0.0), c + vec2(d, 0.0)], stroke);
            }
            if r.clicked() {
                ctx.send_viewport_cmd(if i == 0 {
                    ViewportCommand::Close
                } else {
                    ViewportCommand::Minimized(true)
                });
            }
        }
        if let Some(name) = self.session.name() {
            let free = matches!(self.last_stage, Stage::Ready | Stage::Failed(..));
            let rect = Rect::from_min_max(
                pos2(screen.right() - 400.0 * s, screen.top() + 30.0 * s),
                pos2(screen.right() - 160.0 * s, screen.top() + 82.0 * s),
            );
            let r = button("account", "Sign out", free, rect);
            let label = if free && r.hovered() {
                "Sign out"
            } else {
                &name
            };
            painter.text(
                rect.right_center(),
                Align2::RIGHT_CENTER,
                label,
                small.clone(),
                white(interface * if r.hovered() { 1.0 } else { 0.74 }),
            );
            if r.clicked() {
                self.session.sign_out();
            }
        }

        let x = screen.center().x;
        let y = |v: f32| screen.top() + v * s;
        let stage = self.last_stage.clone();
        let heading = if let Stage::Code { code, .. } = &stage {
            code
        } else {
            PACKS[shown]
        };
        pixel_text(
            &painter,
            font,
            heading,
            pos2(x, y(726.0)),
            11.0 * s,
            false,
            white(title * interface),
        );
        let code_rect = Rect::from_center_size(pos2(x, y(770.0)), vec2(640.0, 110.0) * s);
        let code_clicked = matches!(stage, Stage::Code { .. })
            && button("code", "Copy code", true, code_rect).clicked();
        let Controls {
            line,
            main,
            enabled,
            second,
        } = controls(&stage, self.current == 0, self.copied);
        painter.text(
            pos2(x, y(850.0)),
            Align2::CENTER_CENTER,
            line,
            small.clone(),
            white(0.74 * interface),
        );

        let (mut main_clicked, mut second_clicked) = (false, false);
        if let Stage::Loading { done, total } = stage {
            let bar = Rect::from_center_size(pos2(x, y(932.0)), vec2(360.0, 4.0) * s);
            painter.rect_filled(bar, 0.0, white(0.16));
            let part = if total > 0 {
                done as f32 / total as f32
            } else {
                0.0
            };
            painter.rect_filled(
                Rect::from_min_size(bar.min, vec2(bar.width() * part, bar.height())),
                0.0,
                white(1.0),
            );
        } else {
            let gap = if second.is_some() { 76.0 } else { 0.0 };
            let rect = Rect::from_center_size(
                pos2(x - gap * s, y(932.0)),
                vec2(if main.len() > 7 { 288.0 } else { 244.0 }, 64.0) * s,
            );
            let r = button("main", main, enabled, rect);
            let hover = ctx.animate_bool(r.id, enabled && r.hovered());
            let strength = if enabled { 1.0 - 0.14 * hover } else { 0.28 };
            painter.rect_filled(rect, 4.0 * s, white(interface * strength));
            pixel_text(
                &painter,
                font,
                main,
                rect.center() - vec2(0.0, 16.0 * s),
                4.0 * s,
                false,
                Color32::from_black_alpha((interface * 250.0) as u8),
            );
            main_clicked = r.clicked();
            if let Some((label, on)) = second {
                let rect = Rect::from_min_size(
                    pos2(rect.right() + 16.0 * s, rect.top()),
                    vec2(136.0, 64.0) * s,
                );
                let r = button("second", label, on, rect);
                painter.rect_filled(
                    rect,
                    4.0 * s,
                    white(interface * if on && r.hovered() { 0.18 } else { 0.1 }),
                );
                painter.text(
                    rect.center(),
                    Align2::CENTER_CENTER,
                    label,
                    small,
                    white(interface * if on { 1.0 } else { 0.5 }),
                );
                second_clicked = r.clicked();
            }
        }
        let mut target = None;
        for (i, pack) in PACKS.iter().enumerate() {
            let c = pos2(x + (i as f32 - 1.5) * 22.0 * s, y(1028.0));
            if button(
                pack,
                pack,
                true,
                Rect::from_center_size(c, vec2(22.0, 40.0) * s),
            )
            .clicked()
            {
                target = Some(i);
            }
            painter.rect_filled(
                Rect::from_center_size(c, Vec2::splat(8.0 * s)),
                0.0,
                white(interface * if i == self.current { 1.0 } else { 0.32 }),
            );
        }
        painter.rect_filled(screen, 0.0, Color32::from_black_alpha((dark * 255.0) as u8));
        if self.show_speed {
            ctx.request_repaint();
            let ms = ctx.input(|i| i.stable_dt) * 1000.0;
            painter.text(
                screen.min + vec2(48.0, 110.0) * s,
                Align2::LEFT_TOP,
                format!("{:.0} fps  {}", 1000.0 / ms.max(0.1), self.gpu),
                FontId::proportional(18.0 * s),
                white(0.8),
            );
        }
        if code_clicked {
            self.copy_code(&ctx);
        }
        if main_clicked {
            self.main_button(&ctx);
        }
        if second_clicked {
            self.second_button();
        }
        if let Some(i) = target {
            self.go_to(i);
        }
        self.save_shot(&ctx);
    }
}

impl App {
    fn save_shot(&mut self, ctx: &egui::Context) {
        let time = self.started.elapsed().as_secs_f32() - 1.0;
        let Some(shot) = &mut self.shot else { return };
        ctx.request_repaint();
        let (action, due) = (
            if time > 0.0 {
                std::mem::take(&mut shot.action)
            } else {
                String::new()
            },
            time > shot.delay,
        );
        match action.as_str() {
            "switch" => self.go_to(self.current + 1),
            "dive" => {
                self.motion = Motion::Dive {
                    since: Instant::now(),
                }
            }
            "main" => self.main_button(ctx),
            // Signs in until there is a code, then copies it.
            "copy" if matches!(self.last_stage, Stage::Code { .. }) => self.copy_code(ctx),
            "copy" => {
                if self.last_stage == Stage::SignedOut {
                    self.main_button(ctx);
                }
                if let Some(shot) = &mut self.shot {
                    shot.action = action;
                }
            }
            _ => {}
        }
        if let Some(Shot { path, .. }) = self.shot.take_if(|_| due) {
            let close = ctx.clone();
            ctx.request_screenshot(move |image| {
                image::save_buffer(
                    path,
                    image.as_raw(),
                    image.width() as u32,
                    image.height() as u32,
                    image::ColorType::Rgba8,
                )
                .expect("write png");
                close.send_viewport_cmd(ViewportCommand::Close);
            });
        }
    }
}

#[cfg(test)]
mod tests {
    /// Without eframe's clipboard feature, copying the sign-in code silently does nothing.
    #[test]
    fn clipboard_support_is_compiled_in() {
        let manifest = include_str!("../Cargo.toml");
        assert!(
            manifest
                .lines()
                .any(|l| l.starts_with("eframe") && l.contains("\"clipboard\""))
        );
    }
}
