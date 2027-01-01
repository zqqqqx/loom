//! Developer tools without a window: `--shot file.png frame dive` and `--bench`.
use crate::scene::{self, SWITCH, View};
use eframe::wgpu;
use glam::Vec2;
use std::time::Instant;

fn wait(device: &wgpu::Device) {
    device
        .poll(wgpu::PollType::Wait {
            submission_index: None,
            timeout: None,
        })
        .expect("gpu wait");
}

fn open(adapter: &wgpu::Adapter) -> (wgpu::Device, wgpu::Queue) {
    pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor::default()))
        .expect("gpu device")
}

fn adapters() -> Vec<wgpu::Adapter> {
    let instance = wgpu::Instance::new(wgpu::InstanceDescriptor::new_without_display_handle());
    pollster::block_on(instance.enumerate_adapters(wgpu::Backends::VULKAN | wgpu::Backends::DX12))
}

pub fn shot(path: &str, frame: f32, dive: f32) {
    let all = adapters();
    let adapter = all
        .iter()
        .find(|a| a.get_info().device_type == wgpu::DeviceType::DiscreteGpu)
        .or(all.first())
        .expect("no gpu");
    let (device, queue) = open(adapter);
    let (mut scene, _) = scene::load(&device, &queue, wgpu::TextureFormat::Rgba8Unorm);
    let size = [1280u32, 720];
    let view = View {
        current: 1,
        leaving: Some(0),
        frame,
        dive,
        sway: Vec2::ZERO,
    };
    let mut encoder = device.create_command_encoder(&Default::default());
    scene.render(&device, &queue, &mut encoder, size, &view);
    let buffer = device.create_buffer(&wgpu::BufferDescriptor {
        label: None,
        size: u64::from(size[0] * size[1] * 4),
        usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
        mapped_at_creation: false,
    });
    let picture = scene.picture().expect("rendered");
    encoder.copy_texture_to_buffer(
        picture.as_image_copy(),
        wgpu::TexelCopyBufferInfo {
            buffer: &buffer,
            layout: wgpu::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(size[0] * 4),
                rows_per_image: None,
            },
        },
        picture.size(),
    );
    queue.submit([encoder.finish()]);
    buffer
        .slice(..)
        .map_async(wgpu::MapMode::Read, |r| r.expect("map"));
    wait(&device);
    let data = buffer
        .slice(..)
        .get_mapped_range()
        .expect("mapped")
        .to_vec();
    image::save_buffer(path, &data, size[0], size[1], image::ColorType::Rgba8).expect("write png");
}

/// Milliseconds per picture at 1440p on every GPU, during a switch and a dive.
pub fn bench() {
    for adapter in adapters() {
        let info = adapter.get_info();
        if info.device_type == wgpu::DeviceType::Cpu {
            continue;
        }
        let (device, queue) = open(&adapter);
        let (mut scene, _) = scene::load(&device, &queue, wgpu::TextureFormat::Rgba8Unorm);
        let mut run = |label: &str, view: &dyn Fn(f32) -> View| {
            let mut times = Vec::new();
            for i in 0..220 {
                let start = Instant::now();
                let mut encoder = device.create_command_encoder(&Default::default());
                scene.render(
                    &device,
                    &queue,
                    &mut encoder,
                    [2560, 1440],
                    &view(i as f32 / 219.0),
                );
                queue.submit([encoder.finish()]);
                wait(&device);
                if i >= 20 {
                    times.push(start.elapsed().as_secs_f32() * 1000.0);
                }
            }
            times.sort_by(f32::total_cmp);
            println!(
                "{:<34} {:<7} {label:<7} median {:5.2} ms, slowest 1% {:5.2} ms",
                info.name,
                format!("{:?}", info.backend),
                times[100],
                times[198]
            );
        };
        run("switch", &|t| View {
            current: 1,
            leaving: Some(0),
            frame: SWITCH.start + t * (SWITCH.end - SWITCH.start),
            dive: 0.0,
            sway: Vec2::ZERO,
        });
        run("dive", &|t| View {
            current: 1,
            leaving: None,
            frame: scene::SETTLED,
            dive: t,
            sway: Vec2::ZERO,
        });
    }
}
