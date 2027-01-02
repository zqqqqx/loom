//! Choosing a pack from the start view, and the page where all packs are managed.
use crate::{
    app::{App, Page, Popup},
    draw::Draw,
    game,
    games::Game,
    logs,
    modrinth::Kind,
    net::Result,
    packs::{self, PackFile},
    pages::Tab,
    task::Task,
};
use eframe::egui::{self, Align2, Color32, Sense, Vec2};

const ROW: f32 = 72.0;
/// The list on the page: its left edge and width.
const SIDE: (f32, f32) = (40.0, 440.0);
/// More packs than this do not fit, then there is a search field.
const FITS: usize = 10;

/// State of the list of packs, in the popup and on the page.
#[derive(Default)]
pub struct Library {
    find: String,
    scroll: f32,
    /// The marked pack has to be scrolled into view.
    reveal: bool,
    /// The row in the popup that Enter would choose.
    marked: usize,
    /// The new name while it is typed.
    pub rename: Option<String>,
    /// When a pack was played last, so the log folder is not read for every picture.
    played: (String, Option<String>),
    copying: Option<Task<Result<String>>>,
}
impl Library {
    pub fn open(&mut self) {
        self.find.clear();
        self.reveal = true;
    }
}

/// Middle of the space next to the list, in a window of this width.
pub fn middle(w: f32) -> f32 {
    (SIDE.0 + SIDE.1 + w) / 2.0
}

fn summary(p: &PackFile) -> String {
    match p.items.iter().filter(|i| i.on && i.kind == Kind::Mod).count() {
        0 => format!("Minecraft {}  ·  Fabric", p.version),
        1 => format!("Minecraft {}  ·  1 mod", p.version),
        n => format!("Minecraft {}  ·  {n} mods", p.version),
    }
}

/// "PvP copy", then "PvP copy 2", also for a copy of a copy.
fn copy_title(title: &str, taken: &[&str]) -> String {
    let number = |end: &str| end.is_empty() || end.trim_start().parse::<u32>().is_ok();
    let base = title.rsplit_once(" copy").filter(|(_, end)| number(end)).map_or(title, |(base, _)| base);
    let name = |n: u32| if n == 1 { format!("{base} copy") } else { format!("{base} copy {n}") };
    (1..).map(name).find(|t| !taken.contains(&t.as_str())).expect("endless range")
}

impl App {
    /// 0 = closed, 1 = the list of packs is completely there.
    pub fn picker_open(&self, ctx: &egui::Context) -> f32 {
        ctx.animate_bool_with_time(egui::Id::unique("picker"), self.popup == Popup::Packs, self.secs(0.15))
    }
    pub fn open_picker(&mut self) {
        self.popup = Popup::Packs;
        self.library.marked = self.current;
        self.library.reveal = true;
    }
    /// The line under the title. It opens the list of packs.
    pub fn picker_button(&mut self, d: &Draw) {
        let Some((_, p)) = self.packs.get(self.current) else { return };
        let label = summary(p);
        let w = d.text_width(20.0, &label) + 62.0;
        let x = (d.w - w) / 2.0;
        if d.quiet("packs", &label, d.rect(x, 828.0, w, 44.0), true, self.popup == Popup::Packs) {
            self.open_picker();
        }
        let right = x + w - 16.0;
        d.strokes(&[(right - 12.0, 848.0), (right - 6.0, 854.0), (right, 848.0)], 0.6);
    }

    /// The open list of packs. Returns true if it was handled.
    pub fn picker(&mut self, d: &Draw, games: &[Game]) -> bool {
        if self.popup != Popup::Packs {
            return false;
        }
        let open = self.picker_open(d.painter.ctx());
        let d = &d.faded(open);
        // Half a row shows that the list goes on.
        let (w, list) = (520.0, ROW * if self.packs.len() > 7 { 6.5 } else { self.packs.len() as f32 });
        let (x, h) = ((d.w - w) / 2.0, list + 101.0);
        let top = 816.0 - h + 8.0 * (1.0 - open);
        let panel = d.rect(x, top, w, h);
        d.ui.interact(panel, d.ui.scope_id().with("panel"), Sense::click());
        d.painter.rect_filled(panel, 6.0 * d.s, Color32::from_rgb(15, 16, 18).gamma_multiply(open));
        if d.quiet("manage-packs", "Manage packs", d.rect(x + 12.0, top + 12.0, w - 24.0, 60.0), true, false) {
            self.show_page(Page::Library);
            return true;
        }
        let (ax, ay) = (x + w - 34.0, top + 42.0);
        d.strokes(&[(ax - 3.0, ay - 6.0), (ax + 3.0, ay), (ax - 3.0, ay + 6.0)], 0.74);
        d.line(x + 28.0, top + 80.0, w - 56.0);
        let all: Vec<usize> = (0..self.packs.len()).collect();
        if let Some(i) = self.pack_list(d, games, &all, self.library.marked, (x + 12.0, top + 89.0, w - 24.0, list)) {
            self.popup = Popup::None;
            self.switch_to(i);
        }
        true
    }

    /// Packs as rows that scroll within `x, y, width, height`. Returns the one that was clicked.
    fn pack_list(&mut self, d: &Draw, games: &[Game], rows: &[usize], marked: usize, (x, y, w, h): (f32, f32, f32, f32)) -> Option<usize> {
        let area = d.rect(x, y, w, h);
        let (l, hidden) = (d.clipped(area), (ROW * rows.len() as f32 - h).max(0.0));
        let (moved, wheel) = d.painter.ctx().input(|i| (i.pointer.delta() != Vec2::ZERO, i.smooth_scroll_delta().y / d.s));
        if std::mem::take(&mut self.library.reveal)
            && let Some(n) = rows.iter().position(|i| *i == marked)
        {
            let top = ROW * n as f32;
            self.library.scroll = self.library.scroll.clamp(top + ROW - h, top);
        }
        if d.ui.rect_contains_pointer(area) {
            self.library.scroll -= wheel;
        }
        self.library.scroll = self.library.scroll.clamp(0.0, hidden);
        let mut chosen = None;
        for (n, i) in rows.iter().copied().enumerate() {
            let y = y + ROW * n as f32 - self.library.scroll;
            let rect = l.rect(x, y, w, ROW);
            if !rect.intersects(area) {
                continue;
            }
            let (folder, p) = &self.packs[i];
            let r = l.button(("row", i), &p.title, rect, true);
            if r.hovered() && (moved || wheel != 0.0) {
                self.library.marked = i;
            }
            // In the popup keys and mouse move the same mark, on the page the keys choose at once.
            let lit = if self.popup == Popup::Packs { i == marked } else { r.hovered() };
            l.fill(
                rect,
                if lit {
                    0.14
                } else if i == self.current {
                    0.08
                } else {
                    0.0
                },
            );
            if let Some(t) = self.thumbs.get(self.island(i)) {
                l.image(*t, l.rect(x + 8.0, y + 2.0, 68.0, 68.0));
            }
            let running = games.iter().any(|g| g.pack.folder == *folder);
            if running {
                l.text(x + w - 20.0, y + 36.0, Align2::RIGHT_CENTER, 17.0, "Running", 0.66);
            }
            let room = w - 108.0 - if running { 84.0 } else { 0.0 };
            l.short_strong(x + 88.0, y + 24.0, &p.title, room);
            l.short_text(x + 88.0, y + 49.0, 17.0, &summary(p), room, 0.66);
            if r.clicked() {
                chosen = Some(i);
            }
        }
        if hidden > 0.0 {
            let part = h / (h + hidden);
            d.painter.rect_filled(d.rect(x + w - 3.0, y + h * (1.0 - part) * self.library.scroll / hidden, 3.0, h * part), 0.0, d.white(0.3));
        }
        chosen
    }

    /// The packs whose name contains what was typed.
    fn found(&self) -> Vec<usize> {
        let find = self.library.find.trim().to_lowercase();
        (0..self.packs.len()).filter(|i| self.title(*i).to_lowercase().contains(&find)).collect()
    }

    pub fn library_keys(&mut self, step: isize, enter: bool) {
        if self.popup == Popup::Packs {
            if enter {
                self.popup = Popup::None;
                self.switch_to(self.library.marked);
            } else if step != 0 {
                self.library.marked = self.library.marked.saturating_add_signed(step).min(self.packs.len() - 1);
                self.library.reveal = true;
            }
        } else if self.page == Page::Library && self.popup == Popup::None && step != 0 && self.library.rename.is_none() {
            let found = self.found();
            let next = found.iter().position(|i| *i == self.current).map_or(Some(0), |n| n.checked_add_signed(step));
            if let Some(i) = next.and_then(|n| found.get(n)) {
                self.switch_to(*i);
                self.library.reveal = true;
            }
        }
    }

    pub fn finish_rename(&mut self) {
        if let Some(title) = self.library.rename.take().map(|t| t.trim().to_owned()).filter(|t| !t.is_empty()) {
            self.change_pack(|p| p.title = title);
        }
    }

    /// Asks once, then the open pack goes to the recycle bin.
    pub fn delete_pack(&mut self, ctx: &egui::Context) {
        if !self.inside.sure {
            self.inside.sure = true;
            self.inside.message = "The pack and its worlds go to the recycle bin".into();
        } else if let Err(e) = packs::delete(self.folder()) {
            self.inside.message = e;
        } else {
            self.inside.sure = false;
            self.inside.message.clear();
            self.reload_packs(None);
            if self.packs.is_empty() {
                self.start_draft(ctx, None);
            } else if self.page != Page::Library {
                self.back();
            }
        }
    }

    fn duplicate(&mut self, ctx: &egui::Context) {
        let titles: Vec<&str> = self.packs.iter().map(|(_, p)| p.title.as_str()).collect();
        let title = copy_title(&self.title(self.current), &titles);
        let Some((folder, pack)) = self.packs.get_mut(self.current) else { return };
        // The list has to match the files before they are copied.
        if let Err(e) = packs::sync(folder, pack) {
            self.inside.message = e;
            return;
        }
        let (folder, pack) = (folder.clone(), pack.clone());
        self.library.copying = Some(Task::run(ctx, move || packs::duplicate(&title, &folder, &pack)));
    }
    pub fn collect_library(&mut self) {
        match Task::poll(&mut self.library.copying) {
            Some(Ok(folder)) => {
                let here = self.folder().to_owned();
                self.finish_rename();
                self.reload_packs(Some(&here));
                if self.page == Page::Library
                    && let Some(new) = self.packs.iter().position(|(f, _)| *f == folder)
                {
                    self.library.open();
                    self.switch_to(new);
                }
            }
            Some(Err(e)) => self.inside.message = e,
            None => {}
        }
    }

    pub fn library_page(&mut self, d: &Draw, games: &[Game]) {
        let ctx = d.painter.ctx().clone();
        self.pack_details(d, &ctx, games);
        if self.page != Page::Library {
            return;
        }
        let (x, w) = SIDE;
        d.pixel("Packs", x + 16.0, 136.0, 5.0, false, Color32::WHITE);
        let mut y = 200.0;
        if self.packs.len() > FITS {
            if d.input("find-pack", d.rect(x, y, w, 52.0), &mut self.library.find, "Search") {
                self.library.scroll = 0.0;
            }
            y += 68.0;
        }
        let found = self.found();
        if found.is_empty() {
            d.text(x + 16.0, y + 30.0, Align2::LEFT_CENTER, 20.0, "No pack with this name", 0.66);
        }
        if let Some(i) = self.pack_list(d, games, &found, self.current, (x, y, w, 984.0 - y)) {
            self.switch_to(i);
        }
        self.new_pack_button(d);
        self.view_setting(d);
    }

    /// The chosen pack and everything one can do with it, laid out like the start view.
    fn pack_details(&mut self, d: &Draw, ctx: &egui::Context, games: &[Game]) {
        let Some((folder, pack)) = self.packs.get(self.current).cloned() else { return };
        let x = middle(d.w);
        if let Some(name) = &mut self.library.rename {
            let r = d.edit("new-name", d.rect(x - 260.0, 694.0, 520.0, 56.0), name, "Name");
            if r.lost_focus() {
                self.finish_rename();
            } else if !ctx.memory(|m| m.has_focus(r.id)) {
                r.request_focus();
            }
        } else {
            d.short_pixel(&pack.title, x, 690.0, 8.0, d.w - SIDE.0 - SIDE.1 - 120.0, true);
        }
        let running = games.iter().any(|g| g.pack.folder == folder);
        let text = if self.library.copying.is_some() {
            "Copying the pack and its worlds".into()
        } else if !self.inside.message.is_empty() {
            self.inside.message.clone()
        } else {
            if self.library.played.0 != folder || running {
                let when = logs::earlier(&[]).into_iter().find(|p| p.pack == folder).map(|p| p.when);
                self.library.played = (folder.clone(), when);
            }
            let played = self.library.played.1.clone();
            let last = match played {
                _ if running => "Running".into(),
                Some(when) => when.strip_prefix("Today, ").map_or_else(|| format!("Played {}", &when[..10]), |t| format!("Played today at {t}")),
                None => format!("Created {}", pack.created.split('_').next().unwrap_or_default()),
            };
            format!("{}  ·  {last}", summary(&pack))
        };
        d.text(x, 792.0, Align2::CENTER_CENTER, 20.0, &text, 0.74);

        let free = self.inside.working.is_none() && self.library.copying.is_none();
        let wide = ["Mods", "Settings", "Share"].map(|l| (l, d.text_width(20.0, l) + 56.0));
        let mut left = x - (232.0 + wide.iter().map(|(_, w)| w + 16.0).sum::<f32>()) / 2.0;
        if d.primary("Play", d.rect(left, 840.0, 232.0, 64.0), free && self.starting(games).is_none()) {
            self.show_page(Page::Home);
            return self.play();
        }
        left += 248.0;
        for (label, w) in wide {
            if d.secondary(("do", label), label, d.rect(left, 840.0, w, 64.0), true).clicked() {
                match label {
                    "Share" => self.open_share(),
                    _ => self.open_pack(ctx),
                }
                if label == "Settings" {
                    self.tab = Tab::Settings;
                }
                return;
            }
            left += w + 16.0;
        }

        let more = [("Rename", true), ("Change island", true), ("Duplicate", free && !running), ("Open folder", true), ("Delete", free && !running)];
        let width = |l: &str| d.text_width(20.0, l) + 32.0;
        left = x - more.iter().map(|(l, _)| width(l)).sum::<f32>() / 2.0;
        for (label, enabled) in more {
            let shown = if label == "Delete" && self.inside.sure { "Really delete" } else { label };
            if d.quiet(("more", label), shown, d.rect(left, 928.0, width(shown), 48.0), enabled, label == "Delete" && self.inside.sure) {
                match label {
                    "Rename" => self.library.rename = Some(pack.title.clone()),
                    "Change island" => return self.show_page(Page::Islands),
                    "Duplicate" => self.duplicate(ctx),
                    "Open folder" => crate::app::open(game::pack_dir(&folder)),
                    _ => return self.delete_pack(ctx),
                }
            }
            left += width(label);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::copy_title;

    #[test]
    fn every_copy_gets_its_own_name() {
        assert_eq!(copy_title("PvP", &["PvP"]), "PvP copy");
        assert_eq!(copy_title("PvP", &["PvP", "PvP copy"]), "PvP copy 2");
        assert_eq!(copy_title("PvP copy 2", &["PvP", "PvP copy", "PvP copy 2"]), "PvP copy 3");
        assert_eq!(copy_title("My copy shop", &[]), "My copy shop copy");
    }
}
