//! Background work whose result the window picks up, and pictures from the web.
use crate::net::AGENT;
use eframe::egui::{self, ColorImage, TextureHandle, TextureId};
use std::{
    collections::HashMap,
    sync::{Arc, Mutex},
};

pub struct Task<T>(Arc<Mutex<Option<T>>>);

impl<T: Send + 'static> Task<T> {
    pub fn run(ctx: &egui::Context, work: impl FnOnce() -> T + Send + 'static) -> Self {
        let (slot, ctx) = (Arc::new(Mutex::new(None)), ctx.clone());
        let out = slot.clone();
        std::thread::spawn(move || {
            let result = work();
            *out.lock().unwrap() = Some(result);
            ctx.request_repaint();
        });
        Self(slot)
    }
    /// Gives the result once and clears the task.
    pub fn poll(task: &mut Option<Self>) -> Option<T> {
        let done = task.as_ref()?.0.lock().unwrap().take();
        if done.is_some() {
            *task = None;
        }
        done
    }
}

/// Small pictures of mods, loaded when they are first seen.
#[derive(Default)]
pub struct Icons {
    loaded: HashMap<String, Option<TextureHandle>>,
    arrived: Arc<Mutex<Vec<(String, ColorImage)>>>,
    /// Limits how many load at once.
    queue: Arc<Mutex<Vec<String>>>,
    workers: Arc<()>,
}

fn load(url: &str) -> Option<ColorImage> {
    if let Some((size, path)) = url.strip_prefix("file:").and_then(|f| f.split_once(':')) {
        let size = size.parse().ok()?;
        let image = image::open(path).ok()?.thumbnail(size, size).to_rgba8();
        return Some(ColorImage::from_rgba_unmultiplied([image.width() as usize, image.height() as usize], image.as_raw()));
    }
    let bytes = AGENT.get(url).call().ok()?.body_mut().with_config().limit(4 << 20).read_to_vec().ok()?;
    let image = image::load_from_memory(&bytes).ok()?.thumbnail(96, 96).to_rgba8();
    Some(ColorImage::from_rgba_unmultiplied([image.width() as usize, image.height() as usize], image.as_raw()))
}

impl Icons {
    /// A picture on this PC, made smaller. Separate from `get`, whose addresses can come from a shared pack.
    pub fn file(&mut self, ctx: &egui::Context, path: &str, size: u32) -> Option<TextureId> {
        self.find(ctx, &format!("file:{size}:{path}"))
    }
    pub fn get(&mut self, ctx: &egui::Context, url: &str) -> Option<TextureId> {
        if url.starts_with("https://") { self.find(ctx, url) } else { None }
    }
    fn find(&mut self, ctx: &egui::Context, url: &str) -> Option<TextureId> {
        for (url, image) in self.arrived.lock().unwrap().drain(..) {
            let texture = ctx.load_texture(&url, image, egui::TextureOptions::LINEAR);
            self.loaded.insert(url, Some(texture));
        }
        if let Some(there) = self.loaded.get(url) {
            return there.as_ref().map(TextureHandle::id);
        }
        self.loaded.insert(url.into(), None);
        self.queue.lock().unwrap().push(url.into());
        if Arc::strong_count(&self.workers) <= 6 {
            let (queue, arrived, ctx, alive) = (self.queue.clone(), self.arrived.clone(), ctx.clone(), self.workers.clone());
            std::thread::spawn(move || {
                let _alive = alive;
                loop {
                    let Some(url) = queue.lock().unwrap().pop() else { break };
                    if let Some(image) = load(&url) {
                        arrived.lock().unwrap().push((url, image));
                        ctx.request_repaint();
                    }
                }
            });
        }
        None
    }
}
