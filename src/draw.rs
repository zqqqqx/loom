//! Drawing helpers. All positions are in the units of the 1080 pixel high design and scale with the window.
use eframe::egui::{self, Align2, Color32, CursorIcon, FontFamily, FontId, Pos2, Rect, Response, Sense, Stroke, TextureId, Vec2, pos2, vec2};

pub const WARNING: Color32 = Color32::from_rgb(255, 212, 121);
pub const ERROR: Color32 = Color32::from_rgb(255, 157, 157);

pub fn white(alpha: f32) -> Color32 {
    Color32::from_white_alpha((alpha.clamp(0.0, 1.0) * 255.0) as u8)
}
pub fn black(alpha: f32) -> Color32 {
    Color32::from_black_alpha((alpha.clamp(0.0, 1.0) * 255.0) as u8)
}
pub fn bold() -> FontFamily {
    FontFamily::Name("bold".into())
}

pub struct Draw<'a> {
    pub ui: &'a egui::Ui,
    pub painter: egui::Painter,
    pub origin: Pos2,
    /// Window pixels per design unit.
    pub s: f32,
    /// Width of the window in design units.
    pub w: f32,
    pub font: Option<&'a Vec<bool>>,
    /// Opacity of everything drawn.
    pub alpha: f32,
}

/// The dots of a letter in the game's font.
fn glyph(font: &[bool], c: u8) -> Vec<(usize, usize)> {
    let (x, y) = (usize::from(c % 16) * 8, usize::from(c / 16) * 8);
    (0..64).map(|i| (i % 8, i / 8)).filter(|(i, j)| font[(y + j) * 128 + x + i]).collect()
}
/// How far the next letter is away. A space has no dots.
fn advance(glyph: &[(usize, usize)]) -> usize {
    glyph.iter().map(|g| g.0).max().map_or(4, |w| w + 2)
}

impl Draw<'_> {
    pub fn at(&self, x: f32, y: f32) -> Pos2 {
        self.origin + vec2(x, y) * self.s
    }
    pub fn rect(&self, x: f32, y: f32, w: f32, h: f32) -> Rect {
        Rect::from_min_size(self.at(x, y), vec2(w, h) * self.s)
    }
    pub fn white(&self, alpha: f32) -> Color32 {
        white(alpha * self.alpha)
    }
    fn tint(&self, color: Color32) -> Color32 {
        color.gamma_multiply(self.alpha)
    }
    pub fn fill(&self, rect: Rect, alpha: f32) {
        self.painter.rect_filled(rect, 4.0 * self.s, self.white(alpha));
    }
    pub fn line(&self, x: f32, y: f32, w: f32) {
        self.painter.rect_filled(self.rect(x, y, w, 1.0), 0.0, self.white(0.1));
    }
    pub fn text(&self, x: f32, y: f32, align: Align2, size: f32, text: &str, alpha: f32) -> Rect {
        self.painter.text(self.at(x, y), align, text, FontId::proportional(size * self.s), self.white(alpha))
    }
    pub fn strong(&self, x: f32, y: f32, text: &str) -> Rect {
        self.painter.text(self.at(x, y), Align2::LEFT_CENTER, text, FontId::new(20.0 * self.s, bold()), self.white(1.0))
    }
    pub fn text_width(&self, size: f32, text: &str) -> f32 {
        self.painter.layout_no_wrap(text.into(), FontId::proportional(size * self.s), Color32::WHITE).size().x / self.s
    }

    /// Text in the game's bitmap font. `x` is the left edge, or the middle if `centred`.
    pub fn pixel(&self, text: &str, x: f32, y: f32, px: f32, centred: bool, color: Color32) {
        let (pos, color) = (self.at(x, y), self.tint(color));
        let Some(font) = self.font else {
            let align = if centred { Align2::CENTER_TOP } else { Align2::LEFT_TOP };
            self.painter.text(pos, align, text, FontId::monospace(px * 8.0 * self.s), color);
            return;
        };
        let scale = self.painter.ctx().pixels_per_point();
        let px = (px * self.s * scale).round().max(1.0) / scale;
        let (mut width, mut dots) = (0, Vec::new());
        for c in text.bytes().filter(u8::is_ascii) {
            let glyph = glyph(font, c);
            dots.extend(glyph.iter().map(|(i, j)| (width + i, *j)));
            width += advance(&glyph);
        }
        let left = if centred { pos.x - width.saturating_sub(1) as f32 * px / 2.0 } else { pos.x };
        let origin = pos2((left * scale).round() / scale, (pos.y * scale).round() / scale);
        let mut mesh = egui::Mesh::default();
        for (i, j) in dots {
            mesh.add_colored_rect(Rect::from_min_size(origin + vec2(i as f32, j as f32) * px, Vec2::splat(px)), color);
        }
        self.painter.add(mesh);
    }

    /// Loom's name as in its logo, 32 dots wide. The second O is a loom, `woven` says how much of its night is done.
    pub fn mark(&self, x: f32, y: f32, px: f32, woven: f32) {
        const LETTERS: [(u8, u8, u8, u8); 14] =
            [(0, 0, 1, 7), (1, 6, 5, 7), (7, 0, 14, 1), (7, 6, 14, 7), (7, 1, 8, 6), (13, 1, 14, 6), (16, 0, 23, 1), (16, 6, 23, 7), (16, 1, 17, 6), (22, 1, 23, 6), (25, 0, 32, 1), (25, 1, 26, 7), (28, 1, 29, 7), (31, 1, 32, 7)];
        // Snow, water, northern light and two kinds of dark sky, from below.
        const SKY: [Color32; 5] = [Color32::from_rgb(0x86, 0xAE, 0xD6), Color32::from_rgb(0x2C, 0x64, 0x96), Color32::from_rgb(0x4F, 0xDD, 0xAE), Color32::from_rgb(0x2A, 0x3A, 0x80), Color32::from_rgb(0x22, 0x2B, 0x66)];
        let scale = self.painter.ctx().pixels_per_point();
        let px = (px * self.s * scale).round().max(1.0) / scale;
        let pos = self.at(x, y);
        let origin = pos2((pos.x * scale).round() / scale, (pos.y * scale).round() / scale);
        let mut mesh = egui::Mesh::default();
        let mut rect = |x0: f32, y0: f32, x1: f32, y1: f32, c: Color32| mesh.add_colored_rect(Rect::from_min_max(origin + vec2(x0, y0) * px, origin + vec2(x1, y1) * px), self.tint(c));
        for (x0, y0, x1, y1) in LETTERS {
            rect(x0.into(), y0.into(), x1.into(), y1.into(), Color32::from_rgb(0xF1, 0xEE, 0xF6));
        }
        for (column, top) in [2, 3, 3, 4, 4].into_iter().enumerate() {
            // Row by row, there and back like a shuttle.
            let done = (0..top).take_while(|row| ((row * 5 + if row % 2 == 0 { column } else { 4 - column }) as f32) < woven * 25.0).count();
            let left = 17.0 + column as f32;
            for (row, color) in SKY.iter().enumerate().take(done) {
                rect(left, 5.0 - row as f32, left + 1.0, 6.0 - row as f32, *color);
            }
            rect(left + 0.33, 1.0, left + 0.67, 6.0 - done as f32, Color32::from_rgb(0x8F, 0xC9, 0xE8));
        }
        self.painter.add(mesh);
    }

    /// The same, but smaller and then cut off if it is wider than `width`.
    pub fn short_pixel(&self, text: &str, x: f32, y: f32, px: f32, width: f32, centred: bool) {
        let dots = |t: &str| t.bytes().filter(u8::is_ascii).map(|c| self.font.map_or(5, |f| advance(&glyph(f, c)))).sum::<usize>() as f32;
        // Dots are whole pixels, otherwise they would be rounded up again and not fit.
        let dot = self.s * self.painter.ctx().pixels_per_point();
        let whole = |px: f32| (px * dot).floor().max(1.0) / dot;
        let small = (whole((width / dots(text).max(1.0)).max(px / 2.0))).min(px);
        let mut short = text.to_owned();
        let mut letters = text.chars().count();
        while dots(&short) * small > width && letters > 0 {
            letters -= 1;
            short = format!("{}...", text.chars().take(letters).collect::<String>().trim_end());
        }
        self.pixel(&short, x, y + (px - small) * 4.0, small, centred, Color32::WHITE);
    }

    pub fn button(&self, id: impl std::hash::Hash + std::fmt::Debug, label: &str, rect: Rect, enabled: bool) -> Response {
        let sense = if enabled { Sense::click() } else { Sense::hover() };
        // Parts that are scrolled out of sight cannot be clicked.
        let visible = rect.intersect(self.painter.clip_rect());
        let r = self.ui.interact(if visible.is_positive() { visible } else { Rect::NOTHING }, self.ui.scope_id().with(id), sense);
        r.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, enabled, label));
        if enabled { r.on_hover_cursor(CursorIcon::PointingHand) } else { r }
    }
    /// The white main button with a pixel font label.
    pub fn primary(&self, label: &str, rect: Rect, enabled: bool) -> bool {
        let r = self.button(("main", label), label, rect, enabled);
        let hover = self.painter.ctx().animate_bool(r.id, enabled && r.hovered());
        self.fill(rect, if enabled { 1.0 - 0.14 * hover } else { 0.28 });
        let (x, y) = ((rect.center().x - self.origin.x) / self.s, (rect.center().y - self.origin.y) / self.s);
        self.pixel(label, x, y - 16.0, 4.0, true, Color32::from_rgb(8, 8, 10));
        r.clicked()
    }
    /// A quiet button. The label is centred unless `rect` already shows something.
    pub fn secondary(&self, id: impl std::hash::Hash + std::fmt::Debug, label: &str, rect: Rect, enabled: bool) -> Response {
        let r = self.button(id, label, rect, enabled);
        self.fill(rect, if enabled && r.hovered() { 0.18 } else { 0.1 });
        let color = self.white(if enabled { 1.0 } else { 0.5 });
        self.painter.text(rect.center(), Align2::CENTER_CENTER, label, FontId::proportional(20.0 * self.s), color);
        r
    }
    /// Text that only gets a box while the mouse is over it, or as long as it is `open`.
    pub fn quiet(&self, id: impl std::hash::Hash + std::fmt::Debug, label: &str, rect: Rect, enabled: bool, open: bool) -> bool {
        let r = self.button(id, label, rect, enabled);
        let t = self.painter.ctx().animate_bool_with_time(r.id, enabled && (r.hovered() || open), 0.15);
        self.fill(rect, 0.1 * t);
        let pos = rect.left_center() + vec2(16.0 * self.s, 0.0);
        self.painter.text(pos, Align2::LEFT_CENTER, label, FontId::proportional(20.0 * self.s), self.white(if enabled { 0.74 + 0.26 * t } else { 0.35 }));
        r.clicked()
    }
    /// A small button that is as wide as its text, with its right edge at `right`. Returns its left edge too.
    pub fn chip(&self, label: &str, right: f32, y: f32) -> (bool, f32) {
        let w = self.text_width(20.0, label) + 28.0;
        (self.secondary(("chip", label, right as i32, y as i32), label, self.rect(right - w, y, w, 40.0), true).clicked(), right - w)
    }

    pub fn image(&self, texture: TextureId, rect: Rect) {
        let uv = Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0));
        self.painter.image(texture, rect, uv, self.white(1.0));
    }
    /// A player's face, or the first letter as long as there is none.
    pub fn face(&self, texture: Option<TextureId>, name: &str, x: f32, y: f32, size: f32) {
        let rect = self.rect(x, y, size, size);
        if let Some(t) = texture {
            self.image(t, rect);
            return;
        }
        self.painter.rect_filled(rect, 2.0 * self.s, self.white(0.16));
        let first: String = name.chars().take(1).collect();
        self.painter.text(rect.center(), Align2::CENTER_CENTER, first, FontId::proportional(size * 0.55 * self.s), self.white(1.0));
    }

    /// The same, but nothing is drawn or clicked outside `area`.
    pub fn clipped(&self, area: Rect) -> Self {
        Draw { painter: self.painter.with_clip_rect(area), ..*self }
    }
    pub fn faded(&self, by: f32) -> Self {
        Draw { painter: self.painter.clone(), alpha: self.alpha * by, ..*self }
    }
    /// One line of text that ends with dots if it does not fit.
    pub fn short_text(&self, x: f32, y: f32, size: f32, text: &str, width: f32, alpha: f32) {
        self.short(x, y, FontId::proportional(size * self.s), text, width, alpha);
    }
    pub fn short_strong(&self, x: f32, y: f32, text: &str, width: f32) {
        self.short(x, y, FontId::new(20.0 * self.s, bold()), text, width, 1.0);
    }
    fn short(&self, x: f32, y: f32, font: FontId, text: &str, width: f32, alpha: f32) {
        let mut job = egui::text::LayoutJob::simple_singleline(text.replace('\n', " "), font, self.white(alpha));
        job.wrap = egui::text::TextWrapping::truncate_at_width(width * self.s);
        let galley = self.painter.layout_job(job);
        let pos = self.at(x, y) - vec2(0.0, galley.size().y / 2.0);
        self.painter.galley(pos, galley, Color32::WHITE);
    }
    /// A box that opens a list of choices.
    pub fn field(&self, id: &str, text: &str, rect: Rect) -> bool {
        let r = self.button(("field", id), text, rect, true);
        self.fill(rect, if r.hovered() { 0.12 } else { 0.07 });
        let (x, y) = ((rect.left() - self.origin.x) / self.s, (rect.center().y - self.origin.y) / self.s);
        let w = rect.width() / self.s;
        self.short_text(x + 18.0, y, 20.0, text, w - 70.0, 1.0);
        self.strokes(&[(x + w - 32.0, y - 3.0), (x + w - 26.0, y + 3.0), (x + w - 20.0, y - 3.0)], 1.0);
        r.clicked()
    }
    /// A text field. Returns whether the text changed.
    pub fn input(&self, id: &str, rect: Rect, text: &mut String, hint: &str) -> bool {
        self.edit(id, rect, text, hint).changed()
    }
    pub fn edit(&self, id: &str, rect: Rect, text: &mut String, hint: &str) -> Response {
        self.fill(rect, 0.07);
        let inner = rect.shrink2(vec2(18.0 * self.s, (rect.height() - 28.0 * self.s) / 2.0));
        let mut child = egui::Ui::new(self.painter.ctx().clone(), self.ui.scope_id().with(id), egui::UiBuilder::new().layer_id(self.ui.layer_id()).max_rect(inner));
        let edit = egui::TextEdit::singleline(text)
            .hint_text(hint)
            .frame(egui::Frame::NONE)
            .margin(egui::Margin::ZERO)
            .font(FontId::proportional(20.0 * self.s))
            .text_color(self.white(1.0))
            .desired_width(f32::INFINITY);
        let r = child.add(edit);
        if r.has_focus() {
            self.painter.rect_stroke(rect, 4.0 * self.s, Stroke::new(2.0 * self.s, self.white(0.9)), egui::StrokeKind::Inside);
        }
        r
    }
    pub fn toggle(&self, id: impl std::hash::Hash + std::fmt::Debug, label: &str, x: f32, y: f32, on: bool) -> bool {
        let rect = self.rect(x, y, 44.0, 24.0);
        let r = self.button(id, label, rect.expand(8.0 * self.s), true);
        let t = self.painter.ctx().animate_bool(r.id, on);
        self.painter.rect_filled(rect, 4.0 * self.s, self.white(0.2 + 0.8 * t));
        let knob = self.rect(x + 4.0 + 20.0 * t, y + 4.0, 16.0, 16.0);
        self.painter.rect_filled(knob, 2.0 * self.s, if on { self.tint(Color32::from_rgb(8, 8, 10)) } else { self.white(1.0) });
        r.clicked()
    }
    /// A named switch with a line of explanation.
    pub fn setting(&self, title: &str, text: &str, x: f32, y: f32, w: f32, on: bool) -> bool {
        self.strong(x, y + 22.0, title);
        self.text(x, y + 48.0, Align2::LEFT_CENTER, 17.0, text, 0.66);
        self.toggle(("setting", title), title, x + w - 44.0, y + 22.0, on)
    }

    pub fn strokes(&self, points: &[(f32, f32)], alpha: f32) {
        let stroke = Stroke::new(1.8 * self.s, self.white(alpha));
        let points: Vec<Pos2> = points.iter().map(|(x, y)| self.at(*x, *y)).collect();
        self.painter.add(egui::Shape::line(points, stroke));
    }
    /// A block with a number, for running games.
    pub fn block(&self, x: f32, y: f32, count: usize) {
        let face = |points: [(f32, f32); 4], alpha| {
            let points = points.iter().map(|(a, b)| self.at(x + a, y + b)).collect();
            self.painter.add(egui::Shape::convex_polygon(points, self.white(alpha), Stroke::NONE));
        };
        face([(22.0, 3.0), (39.0, 12.5), (22.0, 22.0), (5.0, 12.5)], 1.0);
        face([(5.0, 12.5), (22.0, 22.0), (22.0, 41.0), (5.0, 31.5)], 0.55);
        face([(39.0, 12.5), (39.0, 31.5), (22.0, 41.0), (22.0, 22.0)], 0.28);
        self.painter.rect_filled(self.rect(x + 27.0, y + 18.0, 33.0, 33.0), 5.0 * self.s, self.tint(Color32::from_rgb(8, 9, 11)));
        self.painter.rect_filled(self.rect(x + 31.0, y + 22.0, 25.0, 25.0), 4.0 * self.s, self.white(1.0));
        self.pixel(&count.min(99).to_string(), x + 43.5, y + 27.0, 2.0, true, Color32::from_rgb(8, 8, 10));
    }
}
