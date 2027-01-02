//! Draws the islands into an offscreen picture that the UI then shows.
use crate::{
    blocks,
    islands::{self, Instance, Island},
};
use bytemuck::{Pod, Zeroable};
use eframe::wgpu::{self, util::DeviceExt as _};
use glam::{Mat3, Mat4, Vec2, Vec3, Vec4, vec3};
use std::ops::Range;

const FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
const DEPTH: wgpu::TextureFormat = wgpu::TextureFormat::Depth32Float;
const SAMPLES: u32 = 4;
const MAX_PLACED: usize = 6;
const MAX_GLOWS: usize = 12;
/// Buffers per placed island, see `draws`.
const PASSES: usize = 6;
const SHADOW_SIZE: u32 = 2048;
const BACKGROUND: wgpu::Color = wgpu::Color { r: 4.0 / 255.0, g: 5.0 / 255.0, b: 7.0 / 255.0, a: 1.0 };
/// Animation frames (30 per second in the mockup) where a switch starts and is finished.
pub const SWITCH: Range<f32> = 18.0..104.0;
/// Part of the same timeline in which the new island grows from nothing to complete.
pub const BUILD: Range<f32> = 46.0..104.0;
pub const SETTLED: f32 = 1000.0;

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct Uniforms {
    view_proj: Mat4,
    light_vp: [Mat4; 3],
    eye: Vec4,
    glows: [Vec4; MAX_GLOWS],
    glow_colors: [Vec4; MAX_GLOWS],
}
#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct Draw {
    frame: f32,
    leaving: f32,
    shadow: f32,
    light: f32,
    offset: Vec4,
}

/// One island in the picture.
#[derive(Clone, Copy)]
pub struct Placed {
    pub island: usize,
    /// Runs through SWITCH while an island falls apart or is built.
    pub frame: f32,
    pub leaving: bool,
    pub offset: Vec3,
    /// 1 = fully lit, 0 = dark.
    pub light: f32,
}

/// What to show, the most important island first.
#[derive(Clone)]
pub struct View {
    pub placed: Vec<Placed>,
    /// 0 = overview, 1 = standing on the island.
    pub dive: f32,
    pub sway: Vec2,
    /// Moves the picture, in half screens to the right and up.
    pub shift: Vec2,
}

impl View {
    /// One finished island, seen from the front.
    pub fn still(island: usize) -> Self {
        Self::building(island, SETTLED)
    }
    pub fn building(island: usize, frame: f32) -> Self {
        let placed = vec![Placed { island, frame, leaving: false, offset: Vec3::ZERO, light: 1.0 }];
        Self { placed, dive: 0.0, sway: Vec2::ZERO, shift: Vec2::ZERO }
    }
    pub fn switching(from: usize, to: usize, frame: f32) -> Self {
        let mut view = Self::building(to, frame);
        view.placed.push(Placed { island: from, leaving: true, ..view.placed[0] });
        view
    }
    /// Islands side by side. `position` is the one in front and may lie between two.
    pub fn shelf(islands: &[usize], position: f32) -> Self {
        let (right, back) = (vec3(35.0, 27.0, 0.0).normalize(), vec3(-27.0, 35.0, 0.0).normalize());
        let mut near: Vec<(f32, usize)> = islands.iter().enumerate().map(|(i, island)| (i as f32 - position, *island)).collect();
        near.sort_by(|a, b| a.0.abs().total_cmp(&b.0.abs()));
        let place = |(k, island): (f32, usize)| {
            let away = k.abs().min(1.0);
            let away = away * away * (3.0 - 2.0 * away);
            Placed { island, frame: SETTLED, leaving: false, offset: right * k * 24.0 + back * (16.0 + 5.0 * k.abs()) * away, light: 1.0 - 0.68 * away }
        };
        Self { placed: near.into_iter().take(MAX_PLACED - 1).map(place).collect(), dive: 0.0, sway: Vec2::ZERO, shift: Vec2::ZERO }
    }
}

/// Camera of the mockup: overview, then a dive until you stand on the island.
fn camera(view: &View, aspect: f32) -> (Mat4, Vec3) {
    let (start, target) = (vec3(27.0, -35.0, 19.0), vec3(0.0, 0.0, -2.3));
    let (end, end_target) = (vec3(-0.2, -8.6, 3.4), vec3(-2.6, 2.0, 2.6));
    let t = view.dive.clamp(0.0, 1.0);
    let t = t * t * t * (t * (6.0 * t - 15.0) + 10.0);
    let orbit = Mat3::from_rotation_z(view.sway.x) * start + vec3(0.0, 0.0, view.sway.y * 40.0);
    let eye = orbit.lerp(end, t);
    let lens = 29.5 + (24.0 - 29.5) * t;
    let fov = 2.0 * (18.0 / lens * 9.0 / 16.0_f32).atan();
    let proj = glam::camera::rh::proj::directx::perspective(fov, aspect, 0.3, 120.0);
    let shift = Mat4::from_cols(Vec4::X, Vec4::Y, Vec4::Z, Vec4::new(view.shift.x, view.shift.y, 0.0, 1.0));
    (shift * proj * glam::camera::rh::view::look_at_mat4(eye, target.lerp(end_target, (t * 1.3).min(1.0)), Vec3::Z), eye)
}

fn light_matrix(from: Vec3) -> Mat4 {
    let dir = from.normalize();
    glam::camera::rh::proj::directx::orthographic(-19.0, 19.0, -19.0, 19.0, 1.0, 80.0) * glam::camera::rh::view::look_at_mat4(dir * 40.0, Vec3::ZERO, Vec3::Z)
}

struct Target {
    size: [u32; 2],
    color: wgpu::TextureView,
    depth: wgpu::TextureView,
    picture: wgpu::Texture,
    picture_view: wgpu::TextureView,
    blit: wgpu::BindGroup,
}

pub struct Scene {
    islands: Vec<Island>,
    instances: wgpu::Buffer,
    uniforms: wgpu::Buffer,
    /// One small buffer per placed island and pass: main, depth, shadow 0..3, water.
    draws: Vec<(wgpu::Buffer, wgpu::BindGroup)>,
    scene_group: wgpu::BindGroup,
    /// The depth and shadow pipelines only see the uniforms, so each has its own group.
    vertex_scene: [wgpu::BindGroup; 2],
    shadow_group: wgpu::BindGroup,
    shadow_layers: Vec<wgpu::TextureView>,
    main: wgpu::RenderPipeline,
    /// With its own group for the scene and the shadows.
    water: (wgpu::RenderPipeline, wgpu::BindGroup, wgpu::BindGroup),
    prepass: wgpu::RenderPipeline,
    shadow: wgpu::RenderPipeline,
    blit: wgpu::RenderPipeline,
    target: Option<Target>,
    background: wgpu::Color,
}

impl Scene {
    pub fn new(device: &wgpu::Device, queue: &wgpu::Queue, layers: &[u8], instances: &[Instance], islands: Vec<Island>, output: wgpu::TextureFormat) -> Self {
        let shader = device.create_shader_module(wgpu::include_wgsl!("scene.wgsl"));
        let buffer = |label, data: &[u8], usage| device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some(label), contents: data, usage });
        let instances = buffer("blocks", bytemuck::cast_slice(instances), wgpu::BufferUsages::VERTEX);
        let uniforms = buffer("scene", bytemuck::bytes_of(&Uniforms::zeroed()), wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST);

        let attributes = wgpu::vertex_attr_array![0 => Float32x4, 1 => Float32x4, 2 => Float32x4, 3 => Float32x4, 4 => Uint32x4];
        let vertex = [Some(wgpu::VertexBufferLayout { array_stride: size_of::<Instance>() as u64, step_mode: wgpu::VertexStepMode::Instance, attributes: &attributes })];
        let pipeline = |label, vs, fs: Option<&str>, format, depth: Option<wgpu::CompareFunction>, samples, buffers: &[Option<wgpu::VertexBufferLayout<'_>>]| {
            let write_mask = if fs == Some("fs_depth") { wgpu::ColorWrites::empty() } else { wgpu::ColorWrites::ALL };
            let targets = [Some(wgpu::ColorTargetState { format, blend: (fs == Some("fs_water")).then_some(wgpu::BlendState::ALPHA_BLENDING), write_mask })];
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some(label),
                layout: None,
                vertex: wgpu::VertexState { module: &shader, entry_point: Some(vs), compilation_options: Default::default(), buffers },
                fragment: fs.map(|f| wgpu::FragmentState { module: &shader, entry_point: Some(f), compilation_options: Default::default(), targets: &targets }),
                primitive: wgpu::PrimitiveState { cull_mode: (samples > 1).then_some(wgpu::Face::Back), ..Default::default() },
                depth_stencil: depth.map(|compare| wgpu::DepthStencilState {
                    format: DEPTH,
                    depth_write_enabled: Some(compare == wgpu::CompareFunction::Less && fs != Some("fs_water")),
                    depth_compare: Some(compare),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                multisample: wgpu::MultisampleState { count: samples, ..Default::default() },
                multiview_mask: None,
                cache: None,
            })
        };
        let main = pipeline("islands", "vs", Some("fs"), FORMAT, Some(wgpu::CompareFunction::Equal), SAMPLES, &vertex);
        let water = pipeline("water", "vs", Some("fs_water"), FORMAT, Some(wgpu::CompareFunction::Less), SAMPLES, &vertex);
        let prepass = pipeline("islands depth", "vs", Some("fs_depth"), FORMAT, Some(wgpu::CompareFunction::Less), SAMPLES, &vertex);
        let shadow = pipeline("shadows", "vs_shadow", None, FORMAT, Some(wgpu::CompareFunction::Less), 1, &vertex);
        let blit = pipeline("blit", "vs_blit", Some("fs_blit"), output, None, 1, &[]);

        let size = wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: (layers.len() / 1024) as u32 };
        let texture = device.create_texture_with_data(
            queue,
            &wgpu::TextureDescriptor {
                label: Some("block textures"),
                size,
                mip_level_count: 1,
                sample_count: 1,
                dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8UnormSrgb,
                usage: wgpu::TextureUsages::TEXTURE_BINDING,
                view_formats: &[],
            },
            wgpu::util::TextureDataOrder::LayerMajor,
            layers,
        );
        let group = |layout: &wgpu::BindGroupLayout, entries: &[wgpu::BindGroupEntry<'_>]| device.create_bind_group(&wgpu::BindGroupDescriptor { label: None, layout, entries });
        let scene_entries = [
            wgpu::BindGroupEntry { binding: 0, resource: uniforms.as_entire_binding() },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(&texture.create_view(&wgpu::TextureViewDescriptor { dimension: Some(wgpu::TextureViewDimension::D2Array), ..Default::default() })),
            },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(&device.create_sampler(&Default::default())) },
        ];
        let [scene_group, water_scene] = [&main, &water].map(|p| group(&p.get_bind_group_layout(0), &scene_entries));

        let vertex_scene = [&prepass, &shadow].map(|p| group(&p.get_bind_group_layout(0), &scene_entries[..1]));

        let shadow_texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("shadow maps"),
            size: wgpu::Extent3d { width: SHADOW_SIZE, height: SHADOW_SIZE, depth_or_array_layers: 3 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let compare = device.create_sampler(&wgpu::SamplerDescriptor {
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            compare: Some(wgpu::CompareFunction::LessEqual),
            ..Default::default()
        });
        let [shadow_group, water_shadow] = [&main, &water].map(|p| {
            group(
                &p.get_bind_group_layout(2),
                &[
                    wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(&shadow_texture.create_view(&Default::default())) },
                    wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(&compare) },
                ],
            )
        });
        let shadow_layers = (0..3)
            .map(|i| {
                shadow_texture.create_view(&wgpu::TextureViewDescriptor { dimension: Some(wgpu::TextureViewDimension::D2), base_array_layer: i, array_layer_count: Some(1), ..Default::default() })
            })
            .collect();
        let draws = (0..MAX_PLACED * PASSES)
            .map(|i| {
                let b = buffer("draw", bytemuck::bytes_of(&Draw::zeroed()), wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST);
                let pipeline = [&main, &prepass, &shadow, &shadow, &shadow, &water][i % PASSES];
                let g = group(&pipeline.get_bind_group_layout(1), &[wgpu::BindGroupEntry { binding: 0, resource: b.as_entire_binding() }]);
                (b, g)
            })
            .collect();
        Self {
            islands,
            instances,
            uniforms,
            draws,
            scene_group,
            vertex_scene,
            shadow_group,
            shadow_layers,
            main,
            water: (water, water_scene, water_shadow),
            prepass,
            shadow,
            blit,
            target: None,
            background: BACKGROUND,
        }
    }

    fn resize(&mut self, device: &wgpu::Device, size: [u32; 2]) {
        if self.target.as_ref().is_some_and(|t| t.size == size) {
            return;
        }
        let texture = |format, samples, usage| {
            device.create_texture(&wgpu::TextureDescriptor {
                label: Some("scene target"),
                size: wgpu::Extent3d { width: size[0], height: size[1], depth_or_array_layers: 1 },
                mip_level_count: 1,
                sample_count: samples,
                dimension: wgpu::TextureDimension::D2,
                format,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT | usage,
                view_formats: &[],
            })
        };
        let picture = texture(FORMAT, 1, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_SRC);
        let picture_view = picture.create_view(&Default::default());
        let blit = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: None,
            layout: &self.blit.get_bind_group_layout(0),
            entries: &[wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(&picture_view) }],
        });
        let view = |t: wgpu::Texture| t.create_view(&Default::default());
        self.target =
            Some(Target { size, color: view(texture(FORMAT, SAMPLES, wgpu::TextureUsages::empty())), depth: view(texture(DEPTH, SAMPLES, wgpu::TextureUsages::empty())), picture, picture_view, blit });
    }

    pub fn render(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, encoder: &mut wgpu::CommandEncoder, size: [u32; 2], view: &View) {
        let size = size.map(|s| s.max(1));
        self.resize(device, size);
        let (view_proj, eye) = camera(view, size[0] as f32 / size[1] as f32);
        let (mut glows, mut glow_colors) = ([Vec4::ZERO; MAX_GLOWS], [Vec4::ZERO; MAX_GLOWS]);
        let all = view.placed.iter().flat_map(|p| {
            let fade = if p.leaving { 1.0 - (p.frame - SWITCH.start) / 18.0 } else { (p.frame - SWITCH.end + 18.0) / 18.0 };
            self.islands[p.island].glows.iter().map(move |g| (p, g, fade.clamp(0.0, 1.0) * p.light))
        });
        for (i, (p, (glow, color), k)) in all.take(MAX_GLOWS).enumerate() {
            let [x, y, z, power] = *glow;
            glows[i] = (vec3(x, y, z) + p.offset).extend(power * k);
            glow_colors[i] = Vec3::from(*color).extend(0.0);
        }
        let light_vp = [vec3(-16.0, 10.0, 15.0), vec3(14.0, 12.0, 5.0), vec3(3.0, -18.0, 14.0)].map(light_matrix);
        queue.write_buffer(&self.uniforms, 0, bytemuck::bytes_of(&Uniforms { view_proj, light_vp, eye: eye.extend(1.0), glows, glow_colors }));
        let placed = &view.placed[..view.placed.len().min(MAX_PLACED)];
        for (i, (buffer, _)) in self.draws.iter().enumerate() {
            let Some(p) = placed.get(i / PASSES) else { break };
            let draw = Draw {
                frame: p.frame,
                leaving: p.leaving as u8 as f32,
                shadow: (i % PASSES).saturating_sub(2) as f32,
                light: p.light,
                offset: p.offset.extend(f32::from(u8::from(i / PASSES == 0 || p.leaving))),
            };
            queue.write_buffer(buffer, 0, bytemuck::bytes_of(&draw));
        }
        let visible: Vec<(usize, Range<u32>)> = placed.iter().enumerate().map(|(slot, p)| (slot * PASSES, self.islands[p.island].range.clone())).collect();

        for (l, layer) in self.shadow_layers.iter().enumerate() {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor { label: Some("shadow"), depth_stencil_attachment: Some(depth(layer, wgpu::StoreOp::Store)), ..Default::default() });
            pass.set_pipeline(&self.shadow);
            pass.set_bind_group(0, &self.vertex_scene[1], &[]);
            pass.set_vertex_buffer(0, self.instances.slice(..));
            // Only the island in front throws shadows, on a shelf the others stand in the dark.
            for (slot, range) in visible.iter().filter(|(slot, _)| *slot == 0 || placed[slot / PASSES].leaving) {
                pass.set_bind_group(1, &self.draws[slot + 2 + l].1, &[]);
                pass.draw(0..36, range.clone());
            }
        }
        let target = self.target.as_ref().expect("created by resize");
        let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some("islands"),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &target.color,
                depth_slice: None,
                resolve_target: Some(&target.picture_view),
                ops: wgpu::Operations { load: wgpu::LoadOp::Clear(self.background), store: wgpu::StoreOp::Discard },
            })],
            depth_stencil_attachment: Some(depth(&target.depth, wgpu::StoreOp::Discard)),
            ..Default::default()
        });
        pass.set_vertex_buffer(0, self.instances.slice(..));
        pass.set_pipeline(&self.prepass);
        pass.set_bind_group(0, &self.vertex_scene[0], &[]);
        for (slot, range) in &visible {
            pass.set_bind_group(1, &self.draws[slot + 1].1, &[]);
            pass.draw(0..36, range.clone());
        }
        pass.set_pipeline(&self.main);
        pass.set_bind_group(0, &self.scene_group, &[]);
        pass.set_bind_group(2, &self.shadow_group, &[]);
        for (slot, range) in visible {
            pass.set_bind_group(1, &self.draws[slot].1, &[]);
            pass.draw(0..36, range);
        }
        let (pipeline, scene, shadows) = &self.water;
        pass.set_pipeline(pipeline);
        pass.set_bind_group(0, scene, &[]);
        pass.set_bind_group(2, shadows, &[]);
        for (slot, p) in placed.iter().enumerate() {
            pass.set_bind_group(1, &self.draws[slot * PASSES + 5].1, &[]);
            pass.draw(0..36, self.islands[p.island].water.clone());
        }
    }

    /// A small picture of every island on a transparent background.
    pub fn thumbnails(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, size: u32) -> Vec<wgpu::TextureView> {
        let before = self.target.take();
        self.background = wgpu::Color::TRANSPARENT;
        let views = (0..self.islands.len())
            .map(|i| {
                let mut encoder = device.create_command_encoder(&Default::default());
                self.render(device, queue, &mut encoder, [size, size], &View { shift: Vec2::new(0.0, -0.2), ..View::still(i) });
                queue.submit([encoder.finish()]);
                self.target.take().expect("created by render").picture_view
            })
            .collect();
        self.background = BACKGROUND;
        self.target = before;
        views
    }

    pub fn paint(&self, pass: &mut wgpu::RenderPass<'static>) {
        if let Some(t) = &self.target {
            pass.set_pipeline(&self.blit);
            pass.set_bind_group(0, &t.blit, &[]);
            pass.draw(0..3, 0..1);
        }
    }

    pub fn picture(&self) -> Option<&wgpu::Texture> {
        self.target.as_ref().map(|t| &t.picture)
    }
}

fn depth(view: &wgpu::TextureView, store: wgpu::StoreOp) -> wgpu::RenderPassDepthStencilAttachment<'_> {
    wgpu::RenderPassDepthStencilAttachment { view, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(1.0), store }), stencil_ops: None }
}

/// The scene with all islands and the player's own ones, and the game font if there is one.
pub fn load(device: &wgpu::Device, queue: &wgpu::Queue, own: &[String], output: wgpu::TextureFormat) -> (Scene, Option<Vec<bool>>) {
    let (instances, islands, textures) = islands::build(own);
    let assets = blocks::load(&textures.0);
    (Scene::new(device, queue, &assets.layers, &instances, islands, output), assets.font)
}
