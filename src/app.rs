//! Stage 1 window: start view, pack switch and the dive after Play. Packs are still fixed samples.
use crate::scene::{self, SETTLED, SWITCH, Scene, View};
use eframe::{
    egui::{
        self, Align2, Color32, FontId, Key, Pos2, Rect, Sense, Stroke, Vec2, ViewportCommand, pos2,
        vec2,
    },
    egui_wgpu, wgpu,
};
use std::time::Instant;

const PACKS: [&str; 4] = ["Fabric 26.3", "Survival", "Adventure", "PvP"];
const SWITCH_TIME: f32 = 1.1;
const DIVE_TIME: f32 = 1.7;
const DARK_TIME: f32 = 0.6;
const BACK_TIME: f32 = 0.5;

enum Motion {
    Still,
    Switch { from: usize, since: Instant },
    Dive { since: Instant },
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

impl App {
    pub fn new(cc: &eframe::CreationContext<'_>, shot: Option<Shot>) -> Self {
        let gpu = cc.wgpu_render_state.as_ref().expect("wgpu backend");
        let (scene, font) = scene::load(&gpu.device, &gpu.queue, gpu.target_format);
        gpu.renderer.write().callback_resources.insert(scene);
        let windows = std::env::var("WINDIR").unwrap_or_else(|_| "C:/Windows".into());
        if let Ok(bytes) = std::fs::read(format!("{windows}/Fonts/SegUIVar.ttf")) {
            let mut fonts = egui::FontDefinitions::default();
            fonts.font_data.insert(
                "segoe".into(),
                std::sync::Arc::new(egui::FontData::from_owned(bytes)),
            );
            fonts
                .families
                .entry(egui::FontFamily::Proportional)
                .or_default()
                .insert(0, "segoe".into());
            cc.egui_ctx.set_fonts(fonts);
        }
        Self {
            font,
            gpu: gpu.adapter.get_info().name,
            current: 0,
            motion: Motion::Still,
            sway: Vec2::ZERO,
            show_speed: false,
            shot,
            started: Instant::now(),
        }
    }

    fn go_to(&mut self, pack: usize) {
        if matches!(self.motion, Motion::Still) && pack < PACKS.len() && pack != self.current {
            self.motion = Motion::Switch {
                from: self.current,
                since: Instant::now(),
            };
            self.current = pack;
        }
    }

    fn input(&mut self, ctx: &egui::Context) {
        let (step, play, speed) = ctx.input(|i| {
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
        if play {
            self.play();
        }
    }

    fn play(&mut self) {
        if matches!(self.motion, Motion::Still) {
            self.motion = Motion::Dive {
                since: Instant::now(),
            };
        }
    }
}

impl eframe::App for App {
    fn clear_color(&self, _: &egui::Visuals) -> [f32; 4] {
        [0.0, 0.0, 0.0, 1.0]
    }

    fn ui(&mut self, ui: &mut egui::Ui, _: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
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
                let back = DIVE_TIME + DARK_TIME;
                interface = if t < back {
                    1.0 - ramp(t, 0.0, 0.35)
                } else {
                    ramp(t, back + 0.1, back + BACK_TIME)
                };
                dark = if t < back {
                    ramp(t, DIVE_TIME - 0.3, DIVE_TIME)
                } else {
                    1.0 - ramp(t, back, back + BACK_TIME)
                };
                view.dive = if t < back { t / DIVE_TIME } else { 0.0 };
                if t >= back + BACK_TIME {
                    self.motion = Motion::Still;
                }
            }
        }
        let moving = !matches!(self.motion, Motion::Still);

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
        let top = screen.bottom() - 560.0 * s;
        for (y, a) in [(top, 0.0), (screen.bottom(), 0.82 * interface)] {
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
        let button = |id: &str, label: &str, rect: Rect| {
            let r = ui
                .interact(rect, ui.scope_id().with(id), Sense::click())
                .on_hover_cursor(egui::CursorIcon::PointingHand);
            r.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, true, label));
            r
        };
        let font = self.font.as_ref();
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
            let r = button(id, label, Rect::from_center_size(c, Vec2::splat(52.0 * s)));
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

        let x = screen.center().x;
        let y = |v: f32| screen.top() + v * s;
        pixel_text(
            &painter,
            font,
            PACKS[shown],
            pos2(x, y(726.0)),
            11.0 * s,
            false,
            white(title * interface),
        );
        painter.text(
            pos2(x, y(850.0)),
            Align2::CENTER_CENTER,
            "Minecraft 26.3  ·  Sample pack",
            FontId::proportional(20.0 * s),
            white(0.74 * interface),
        );
        let play = Rect::from_min_size(pos2(x - 179.0 * s, y(900.0)), vec2(232.0, 64.0) * s);
        let mods = Rect::from_min_size(pos2(x + 69.0 * s, y(900.0)), vec2(110.0, 64.0) * s);
        let play_button = button("play", "Play", play);
        let hover = ctx.animate_bool(play_button.id, play_button.hovered());
        painter.rect_filled(play, 4.0 * s, white(interface * (1.0 - 0.14 * hover)));
        pixel_text(
            &painter,
            font,
            "Play",
            play.center() - vec2(0.0, 16.0 * s),
            4.0 * s,
            false,
            Color32::from_black_alpha((interface * 250.0) as u8),
        );
        painter.rect_filled(mods, 4.0 * s, white(0.1 * interface));
        painter.text(
            mods.center(),
            Align2::CENTER_CENTER,
            "Mods",
            FontId::proportional(20.0 * s),
            white(0.5 * interface),
        );
        let mut target = None;
        for (i, pack) in PACKS.iter().enumerate() {
            let c = pos2(x + (i as f32 - 1.5) * 22.0 * s, y(1028.0));
            if button(pack, pack, Rect::from_center_size(c, vec2(22.0, 40.0) * s)).clicked() {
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
        if play_button.clicked() {
            self.play();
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
            "play" => self.play(),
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
