//! Loom's own mod in the launcher: which modules and features are on.
use crate::{
    app::App,
    client::{self, Feature, Settings},
    draw::Draw,
    packs::PackFile,
};
use eframe::egui::Align2;

impl App {
    /// The first thing a new player sees.
    pub fn modules_page(&mut self, d: &Draw) {
        let (x, w) = (d.w / 2.0 - 80.0, d.w / 2.0 - 16.0);
        let Some(mut settings) = self.choice.take() else { return self.asked(d.painter.ctx()) };
        d.short_pixel("Your modules", x, 136.0, 8.0, w, false);
        d.text(x, 240.0, Align2::LEFT_CENTER, 20.0, "What should Loom add to Minecraft?", 1.0);
        d.text(x, 270.0, Align2::LEFT_CENTER, 17.0, "What is off does not run. Change it any time, here under Client or in the game's Loom menu", 0.66);
        let modules = client::modules();
        for (i, m) in modules.iter().enumerate() {
            let on = settings.on(&m.feature);
            let y = 316.0 + 92.0 * i as f32;
            d.fill(d.rect(x - 16.0, y, w + 32.0, 80.0), if on { 0.09 } else { 0.04 });
            if d.setting(m.feature.name, m.text, x, y + 6.0, w, on) {
                settings.switch(&m.feature, !on);
            }
        }
        d.short_text(x, 980.0, 17.0, &self.inside.message.clone(), w - 420.0, 0.74);
        let vanilla = d.secondary("vanilla", "Vanilla, all off", d.rect(x + w - 408.0, 952.0, 192.0, 56.0), true).clicked();
        if vanilla {
            modules.iter().for_each(|m| settings.switch(&m.feature, false));
        }
        if d.primary("Start", d.rect(x + w - 200.0, 952.0, 200.0, 56.0), true) || vanilla {
            match settings.save(&client::shared()) {
                Ok(()) => return self.asked(d.painter.ctx()),
                Err(e) => self.inside.message = e,
            }
        }
        self.choice = Some(settings);
    }

    pub fn client_tab(&mut self, d: &Draw, pack: &PackFile, x: f32, w: f32) {
        let ctx = d.painter.ctx();
        let folder = self.folder().to_owned();
        if !client::supports(&pack.version) {
            d.text(x, 326.0, Align2::LEFT_CENTER, 20.0, &format!("Loom's client is not ready for Minecraft {}", pack.version), 0.66);
            return;
        }
        if d.setting("Loom client", "Menu, search and everything below. Right Shift opens it in the game", x, 296.0, w, !pack.plain) {
            self.change_pack(|p| p.plain = !p.plain);
        }
        if pack.plain {
            return;
        }
        let own = client::has_own(&folder);
        // A running game keeps the file it started with.
        let running = self.session.games().iter().any(|g| g.pack.folder == folder);
        let text = match (running, own) {
            (true, _) => "Close the game to change this",
            (_, true) => "Changes here stay in this pack",
            _ => "All packs share these settings",
        };
        if d.setting("Only for this pack", text, x, 368.0, w, own)
            && !running
            && let Err(e) = client::set_own(&folder, !own)
        {
            self.inside.message = e;
        }
        d.line(x, 442.0, w);

        let file = client::file(&folder);
        let mut settings = match self.inside.client(&file) {
            Ok(s) => s,
            Err(e) => {
                d.text(x, 490.0, Align2::LEFT_CENTER, 20.0, &e, 0.66);
                // The old file stays next to it, for a look.
                if d.chip("Start over", x + 130.0, 520.0).0 {
                    let _ = std::fs::rename(&file, file.with_extension("broken"));
                }
                return;
            }
        };
        let before = settings.clone();
        d.text(x, 478.0, Align2::LEFT_CENTER, 20.0, "Start from", 0.66);
        let mut right = x + w;
        for setup in client::list(&client::SETUPS).rev() {
            let (clicked, left) = d.chip(setup["name"].as_str().unwrap_or_default(), right, 458.0);
            if clicked {
                settings.start_from(setup);
                self.inside.before = Some((file.clone(), before.clone(), settings.clone()));
            }
            right = left - 10.0;
        }
        // Only as long as nothing else changed, or that would be lost.
        if let Some((of, old, new)) = &self.inside.before
            && *of == file
            && *new == settings
            && d.chip("Undo", right, 458.0).0
        {
            settings = old.clone();
        }
        let area = d.rect(x - 16.0, 512.0, w + 32.0, 424.0);
        let l = d.clipped(area);
        let half = (w - 48.0) / 2.0;
        let mut y = 520.0 - self.inside.scroll;
        for m in client::modules() {
            let on = settings.on(&m.feature);
            l.strong(x, y + 24.0, m.feature.name);
            l.text(x, y + 50.0, Align2::LEFT_CENTER, 17.0, m.text, 0.66);
            if l.toggle((m.feature.id, "module"), m.feature.name, x + w - 44.0, y + 24.0, on) {
                settings.switch(&m.feature, !on);
            }
            y += 72.0;
            let inner = l.faded(if on { 1.0 } else { 0.4 });
            for (i, f) in m.features.iter().enumerate() {
                let (fx, fy) = (x + (i % 2) as f32 * (half + 48.0), y + 52.0 * (i / 2) as f32);
                feature(&inner, f, fx, fy, half, &mut settings);
            }
            y += 52.0 * m.features.len().div_ceil(2) as f32 + 24.0;
        }
        let height = y + self.inside.scroll - 520.0;
        if d.ui.rect_contains_pointer(area) {
            let wheel = ctx.input(|i| i.smooth_scroll_delta().y) / d.s;
            self.inside.scroll = (self.inside.scroll - wheel).clamp(0.0, (height - 410.0).max(0.0));
        }
        if settings != before {
            match settings.save(&file) {
                Ok(()) => self.session.settings_written(&file),
                Err(e) => self.inside.message = e,
            }
        }
        let same = if running || self.inside.working.is_some() { Vec::new() } else { client::replaced(&pack.items) };
        if !self.inside.message.is_empty() {
            d.short_text(x, 980.0, 20.0, &self.inside.message, w - 220.0, 0.66);
        } else if same.is_empty() {
            d.short_text(x, 980.0, 20.0, "Every detail is in the game: open the menu and type", w - 220.0, 0.66);
        } else {
            let names = same.iter().map(|(_, name)| *name).collect::<Vec<_>>().join(", ");
            let (clicked, left) = d.chip("Turn off", x + w - 230.0, 960.0);
            d.short_text(x, 980.0, 20.0, &format!("Loom replaces {names}"), left - x - 20.0, 0.66);
            if clicked {
                let list: Vec<usize> = same.iter().map(|(at, _)| *at).collect();
                self.work("switched off", ctx, move |f, p, _| {
                    let mut all = crate::packs::Change::default();
                    for at in list {
                        all.done.extend(crate::packs::switch(f, p, at, false)?.done);
                    }
                    Ok(all)
                });
            }
        }
        if d.primary("Play", d.rect(x + w - 200.0, 952.0, 200.0, 56.0), self.inside.working.is_none()) {
            self.show_page(crate::app::Page::Home);
            self.play();
        }
    }
}

fn feature(d: &Draw, f: &Feature, x: f32, y: f32, w: f32, settings: &mut Settings) {
    let on = settings.on(f);
    d.text(x, y + 26.0, Align2::LEFT_CENTER, 20.0, f.name, if on { 1.0 } else { 0.66 });
    if d.toggle(f.id, f.name, x + w - 44.0, y + 14.0, on) {
        settings.switch(f, !on);
    }
}
