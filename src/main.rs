#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod account;
mod app;
mod blocks;
mod bridge;
mod client;
mod client_page;
mod draw;
mod export;
mod game;
mod games;
mod headless;
mod import;
mod islands;
mod jar;
mod library;
mod logs;
mod modrinth;
mod music;
mod net;
mod packs;
mod pages;
mod scene;
mod session;
mod sharing;
mod task;
mod update;
mod worlds;

fn main() -> eframe::Result {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let shot = match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["--bench"] => {
            headless::bench();
            return Ok(());
        }
        // Shows what a pack would become on another version, without changing anything.
        ["--plan", title, version] => {
            let show = || -> net::Result<()> {
                let mut source = packs::sources().into_iter().find(|s| s.title == *title).ok_or("no such pack")?;
                packs::complete(&mut source)?;
                let plan = packs::plan(&source, version, "0.20.1")?;
                println!("{} ({}), {} items", source.title, source.origin, source.items.len());
                plan.items.iter().for_each(|i| println!("{} {} {}{}", if i.on { "on " } else { "off" }, i.title, i.version, if i.library { " (library)" } else { "" }));
                plan.waiting.iter().for_each(|w| println!("waiting {}", w.title));
                Ok(())
            };
            println!("{}", show().err().unwrap_or_default());
            return Ok(());
        }
        ["--install", version] => {
            let result = game::prepare(version, &|done, total| {
                println!("{} / {} MB", done >> 20, total >> 20);
                true
            });
            println!("{}", result.map_or_else(|e| e, |_| "ready".into()));
            return Ok(());
        }
        ["--shot", path, frame, dive] => {
            headless::shot(path, frame.parse().expect("frame"), dive.parse().expect("dive"));
            return Ok(());
        }
        ["--ui-shot", path, action, delay] => Some(app::Shot { path: path.into(), action: action.into(), delay: delay.parse().expect("delay"), pause: 0.0 }),
        _ => None,
    };
    let testing = shot.is_some();
    update::clean();
    let mut viewport = eframe::egui::ViewportBuilder::default().with_title("Loom").with_inner_size([1280.0, 720.0]).with_min_inner_size([960.0, 540.0]).with_decorations(false);
    if let Ok(icon) = eframe::icon_data::from_png_bytes(include_bytes!("../client/src/main/resources/assets/loom/icon.png")) {
        viewport = viewport.with_icon(icon);
    }
    if testing {
        // Tests must not get in the way of whoever is using the PC.
        viewport = viewport.with_position([-20000.0, -20000.0]).with_active(false).with_taskbar(false);
    }
    let options = eframe::NativeOptions { viewport, renderer: eframe::Renderer::Wgpu, centered: !testing, ..Default::default() };
    eframe::run_native("Loom", options, Box::new(|cc| Ok(Box::new(app::App::new(cc, shot)))))
}
