#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod app;
mod blocks;
mod headless;
mod scene;

fn main() -> eframe::Result {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let shot = match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["--bench"] => {
            headless::bench();
            return Ok(());
        }
        ["--shot", path, frame, dive] => {
            headless::shot(
                path,
                frame.parse().expect("frame"),
                dive.parse().expect("dive"),
            );
            return Ok(());
        }
        ["--ui-shot", path, action, delay] => Some(app::Shot {
            path: path.into(),
            action: action.into(),
            delay: delay.parse().expect("delay"),
        }),
        _ => None,
    };
    let options = eframe::NativeOptions {
        viewport: eframe::egui::ViewportBuilder::default()
            .with_title("Loom")
            .with_inner_size([1280.0, 720.0])
            .with_min_inner_size([960.0, 540.0])
            .with_decorations(false),
        renderer: eframe::Renderer::Wgpu,
        centered: true,
        ..Default::default()
    };
    eframe::run_native(
        "Loom",
        options,
        Box::new(|cc| Ok(Box::new(app::App::new(cc, shot)))),
    )
}
