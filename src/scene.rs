//! Draws the islands into an offscreen picture that the UI then shows.
use crate::blocks::{self, TEXTURES};
use bytemuck::{Pod, Zeroable};
use eframe::wgpu::{self, util::DeviceExt as _};
use glam::{IVec3, Mat3, Mat4, Vec2, Vec3, Vec4, ivec3, vec3};
use std::{collections::HashMap, ops::Range};

const FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
const DEPTH: wgpu::TextureFormat = wgpu::TextureFormat::Depth32Float;
const SAMPLES: u32 = 4;
const SHADOW_SIZE: u32 = 2048;
const BACKGROUND: wgpu::Color = wgpu::Color {
    r: 4.0 / 255.0,
    g: 5.0 / 255.0,
    b: 7.0 / 255.0,
    a: 1.0,
};
/// Animation frames (30 per second in the mockup) where a switch starts and is finished.
pub const SWITCH: Range<f32> = 18.0..104.0;
/// Part of the same timeline in which the new island grows from nothing to complete.
pub const BUILD: Range<f32> = 46.0..104.0;
pub const SETTLED: f32 = 1000.0;

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct Instance {
    home: [f32; 4],
    far: [f32; 4],
    rot: [f32; 4],
    tint: [f32; 4],
    bits: [u32; 4],
}
#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
struct Uniforms {
    view_proj: Mat4,
    light_vp: [Mat4; 3],
    eye: Vec4,
    glows: [Vec4; 6],
}

pub struct Island {
    range: Range<u32>,
    glows: Vec<Vec4>,
}

/// What to show. `frame` runs through SWITCH while `leaving` falls apart and `current` is built.
#[derive(Clone, Copy)]
pub struct View {
    pub current: usize,
    pub leaving: Option<usize>,
    pub frame: f32,
    /// 0 = overview, 1 = standing on the island.
    pub dive: f32,
    pub sway: Vec2,
    /// Moves the picture, in half screens to the right and up.
    pub shift: Vec2,
}

impl View {
    /// One finished island, seen from the front.
    pub fn still(current: usize) -> Self {
        Self {
            current,
            leaving: None,
            frame: SETTLED,
            dive: 0.0,
            sway: Vec2::ZERO,
            shift: Vec2::ZERO,
        }
    }
}

/// Top, side and bottom texture, tint, emission, roughness, 1 = tint only the top.
fn material(kind: &str) -> ([&'static str; 3], [f32; 3], f32, f32, u32) {
    const W: [f32; 3] = [1.0; 3];
    let all = |t| [t, t, t];
    match kind {
        "grass" => (
            ["grass_block_top", "grass_block_side", "dirt"],
            [0.33, 0.66, 0.17],
            0.0,
            1.0,
            1,
        ),
        "log" => (
            ["cherry_log_top", "cherry_log", "cherry_log_top"],
            W,
            0.0,
            1.0,
            0,
        ),
        "slog" => (all("spruce_log"), W, 0.0, 1.0, 0),
        "leaf" => (all("cherry_leaves"), W, 0.04, 1.0, 0),
        "sleaf" => (all("spruce_leaves"), [0.24, 0.42, 0.27], 0.0, 1.0, 0),
        "stone" => (all("stone"), [0.8, 0.8, 0.85], 0.0, 1.0, 0),
        "deep" => (all("deepslate"), W, 0.0, 1.0, 0),
        "gold" => (all("gold_ore"), W, 0.0, 1.0, 0),
        "dia" => (all("diamond_ore"), W, 0.25, 1.0, 0),
        "glow" => (all("glowstone"), W, 7.0, 1.0, 0),
        "snow" => (all("snow"), [0.92, 0.95, 1.0], 0.0, 1.0, 0),
        "sand" => (all("sand"), W, 0.0, 1.0, 0),
        "obs" => (all("obsidian"), [1.3, 1.1, 1.5], 0.0, 0.5, 0),
        "water" => (all(""), [0.03, 0.16, 0.26], 0.03, 0.05, 0),
        "ice" => (all(""), [0.25, 0.5, 0.72], 0.0, 0.1, 0),
        "lava" => (all(""), [1.0, 0.25, 0.03], 9.0, 1.0, 0),
        _ => (all("dirt"), W, 0.0, 1.0, 0),
    }
}

/// Outward direction and corners per face. Must match CORNERS in scene.wgsl.
const FACES: [(IVec3, [IVec3; 4]); 6] = [
    (
        ivec3(0, 0, 1),
        [
            ivec3(0, 0, 1),
            ivec3(1, 0, 1),
            ivec3(1, 1, 1),
            ivec3(0, 1, 1),
        ],
    ),
    (
        ivec3(0, 0, -1),
        [
            ivec3(0, 1, 0),
            ivec3(1, 1, 0),
            ivec3(1, 0, 0),
            ivec3(0, 0, 0),
        ],
    ),
    (
        ivec3(1, 0, 0),
        [
            ivec3(1, 0, 0),
            ivec3(1, 1, 0),
            ivec3(1, 1, 1),
            ivec3(1, 0, 1),
        ],
    ),
    (
        ivec3(-1, 0, 0),
        [
            ivec3(0, 1, 0),
            ivec3(0, 0, 0),
            ivec3(0, 0, 1),
            ivec3(0, 1, 1),
        ],
    ),
    (
        ivec3(0, 1, 0),
        [
            ivec3(1, 1, 0),
            ivec3(0, 1, 0),
            ivec3(0, 1, 1),
            ivec3(1, 1, 1),
        ],
    ),
    (
        ivec3(0, -1, 0),
        [
            ivec3(0, 0, 0),
            ivec3(1, 0, 0),
            ivec3(1, 0, 1),
            ivec3(0, 0, 1),
        ],
    ),
];

/// Corner light of one face corner, 0 (dark) to 3 (open), from the three blocks touching it.
fn corner_light(solid: &dyn Fn(IVec3) -> bool, block: IVec3, dir: IVec3, corner: IVec3) -> u32 {
    let side = (corner * 2 - IVec3::ONE) * (IVec3::ONE - dir.abs());
    let (a, b) = if dir.x != 0 {
        (ivec3(0, side.y, 0), ivec3(0, 0, side.z))
    } else if dir.y != 0 {
        (ivec3(side.x, 0, 0), ivec3(0, 0, side.z))
    } else {
        (ivec3(side.x, 0, 0), ivec3(0, side.y, 0))
    };
    let (sa, sb) = (solid(block + dir + a), solid(block + dir + b));
    if sa && sb {
        0
    } else {
        3 - sa as u32 - sb as u32 - solid(block + dir + a + b) as u32
    }
}

fn parse_islands(text: &str) -> Vec<Vec<(IVec3, &str)>> {
    let mut out: Vec<Vec<(IVec3, &str)>> = Vec::new();
    for line in text.lines() {
        if line.starts_with('#') {
            out.push(Vec::new());
            continue;
        }
        let mut p = line.split(' ');
        let mut n = || {
            p.next()
                .and_then(|v| v.parse().ok())
                .expect("islands.txt: bad coordinate")
        };
        let pos = ivec3(n(), n(), n());
        out.last_mut()
            .expect("islands.txt: block before header")
            .push((pos, p.next().expect("islands.txt: no block type")));
    }
    out
}

fn build_islands() -> (Vec<Instance>, Vec<Island>) {
    let (mut instances, mut islands) = (Vec::new(), Vec::new());
    let mut seed = 0x9E37_79B9_u32;
    let mut random = move |lo: f32, hi: f32| {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        lo + (hi - lo) * (seed as f32 / u32::MAX as f32)
    };
    let layer = |t: &str| {
        TEXTURES
            .iter()
            .position(|x| x.0 == t)
            .expect("texture listed in TEXTURES") as u32
    };
    for blocks in parse_islands(include_str!("../assets/islands.txt")) {
        let start = instances.len() as u32;
        let map: HashMap<IVec3, &str> = blocks.iter().copied().collect();
        let solid = |p: IVec3| {
            map.get(&p)
                .is_some_and(|k| !matches!(*k, "water" | "ice" | "lava" | "glow"))
        };
        let (lo, hi) = blocks.iter().fold((i32::MAX, i32::MIN), |(l, h), (p, _)| {
            (l.min(p.z), h.max(p.z))
        });
        let mut glows = Vec::new();
        for (p, kind) in &blocks {
            let (tex, tint, emission, rough, flags) = material(kind);
            let c = p.as_vec3() + 0.5;
            let a = c.y.atan2(c.x) + random(-0.5, 0.5);
            let far = [
                a.cos() * random(9.0, 17.0),
                a.sin() * random(9.0, 17.0),
                c.z * 0.6 + random(-5.0, 7.0),
                random(0.0, 1.0),
            ];
            let mut ao = [0u32; 2];
            for (f, (dir, corners)) in FACES.iter().enumerate() {
                for (i, corner) in corners.iter().enumerate() {
                    ao[f / 3] |= corner_light(&solid, *p, *dir, *corner) << ((f % 3 * 4 + i) * 2);
                }
            }
            if *kind == "glow" {
                glows.push((c + vec3(0.0, 0.0, 1.2)).extend(160.0));
            }
            instances.push(Instance {
                home: c.extend((p.z - lo) as f32 / (hi - lo) as f32).into(),
                far,
                rot: [
                    random(-3.0, 3.0),
                    random(-3.0, 3.0),
                    random(-3.0, 3.0),
                    emission,
                ],
                tint: [tint[0], tint[1], tint[2], rough],
                bits: [
                    layer(tex[0]) | layer(tex[1]) << 8 | layer(tex[2]) << 16 | flags << 24,
                    ao[0],
                    ao[1],
                    0,
                ],
            });
        }
        if map.values().any(|k| *k == "lava") {
            glows.push(Vec4::new(3.0, -2.7, 2.2, 260.0));
        }
        islands.push(Island {
            range: start..instances.len() as u32,
            glows,
        });
    }
    (instances, islands)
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
    let shift = Mat4::from_cols(
        Vec4::X,
        Vec4::Y,
        Vec4::Z,
        Vec4::new(view.shift.x, view.shift.y, 0.0, 1.0),
    );
    (
        shift
            * proj
            * glam::camera::rh::view::look_at_mat4(
                eye,
                target.lerp(end_target, (t * 1.3).min(1.0)),
                Vec3::Z,
            ),
        eye,
    )
}

fn light_matrix(from: Vec3) -> Mat4 {
    let dir = from.normalize();
    glam::camera::rh::proj::directx::orthographic(-19.0, 19.0, -19.0, 19.0, 1.0, 80.0)
        * glam::camera::rh::view::look_at_mat4(dir * 40.0, Vec3::ZERO, Vec3::Z)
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
    /// One small buffer per pass kind: [current, leaving] x [main, shadow 0..3, depth].
    draws: Vec<(wgpu::Buffer, wgpu::BindGroup)>,
    scene_group: wgpu::BindGroup,
    /// The depth and shadow pipelines only see the uniforms, so each has its own group.
    vertex_scene: [wgpu::BindGroup; 2],
    shadow_group: wgpu::BindGroup,
    shadow_layers: Vec<wgpu::TextureView>,
    main: wgpu::RenderPipeline,
    prepass: wgpu::RenderPipeline,
    shadow: wgpu::RenderPipeline,
    blit: wgpu::RenderPipeline,
    target: Option<Target>,
    background: wgpu::Color,
}

impl Scene {
    pub fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        layers: &[u8],
        output: wgpu::TextureFormat,
    ) -> Self {
        let (instances, islands) = build_islands();
        let shader = device.create_shader_module(wgpu::include_wgsl!("scene.wgsl"));
        let buffer = |label, data: &[u8], usage| {
            device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                label: Some(label),
                contents: data,
                usage,
            })
        };
        let instances = buffer(
            "blocks",
            bytemuck::cast_slice(&instances),
            wgpu::BufferUsages::VERTEX,
        );
        let uniforms = buffer(
            "scene",
            bytemuck::bytes_of(&Uniforms::zeroed()),
            wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
        );

        let attributes = wgpu::vertex_attr_array![0 => Float32x4, 1 => Float32x4, 2 => Float32x4, 3 => Float32x4, 4 => Uint32x4];
        let vertex = [Some(wgpu::VertexBufferLayout {
            array_stride: size_of::<Instance>() as u64,
            step_mode: wgpu::VertexStepMode::Instance,
            attributes: &attributes,
        })];
        let pipeline = |label,
                        vs,
                        fs: Option<&str>,
                        format,
                        depth: Option<wgpu::CompareFunction>,
                        samples,
                        buffers: &[Option<wgpu::VertexBufferLayout<'_>>]| {
            let write_mask = if fs == Some("fs_depth") {
                wgpu::ColorWrites::empty()
            } else {
                wgpu::ColorWrites::ALL
            };
            let targets = [Some(wgpu::ColorTargetState {
                format,
                blend: None,
                write_mask,
            })];
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some(label),
                layout: None,
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some(vs),
                    compilation_options: Default::default(),
                    buffers,
                },
                fragment: fs.map(|f| wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some(f),
                    compilation_options: Default::default(),
                    targets: &targets,
                }),
                primitive: wgpu::PrimitiveState {
                    cull_mode: (samples > 1).then_some(wgpu::Face::Back),
                    ..Default::default()
                },
                depth_stencil: depth.map(|compare| wgpu::DepthStencilState {
                    format: DEPTH,
                    depth_write_enabled: Some(compare == wgpu::CompareFunction::Less),
                    depth_compare: Some(compare),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                multisample: wgpu::MultisampleState {
                    count: samples,
                    ..Default::default()
                },
                multiview_mask: None,
                cache: None,
            })
        };
        let main = pipeline(
            "islands",
            "vs",
            Some("fs"),
            FORMAT,
            Some(wgpu::CompareFunction::Equal),
            SAMPLES,
            &vertex,
        );
        let prepass = pipeline(
            "islands depth",
            "vs",
            Some("fs_depth"),
            FORMAT,
            Some(wgpu::CompareFunction::Less),
            SAMPLES,
            &vertex,
        );
        let shadow = pipeline(
            "shadows",
            "vs_shadow",
            None,
            FORMAT,
            Some(wgpu::CompareFunction::Less),
            1,
            &vertex,
        );
        let blit = pipeline("blit", "vs_blit", Some("fs_blit"), output, None, 1, &[]);

        let size = wgpu::Extent3d {
            width: 16,
            height: 16,
            depth_or_array_layers: TEXTURES.len() as u32,
        };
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
        let group = |layout: &wgpu::BindGroupLayout, entries: &[wgpu::BindGroupEntry<'_>]| {
            device.create_bind_group(&wgpu::BindGroupDescriptor {
                label: None,
                layout,
                entries,
            })
        };
        let scene_entries = [
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniforms.as_entire_binding(),
            },
            wgpu::BindGroupEntry {
                binding: 1,
                resource: wgpu::BindingResource::TextureView(&texture.create_view(
                    &wgpu::TextureViewDescriptor {
                        dimension: Some(wgpu::TextureViewDimension::D2Array),
                        ..Default::default()
                    },
                )),
            },
            wgpu::BindGroupEntry {
                binding: 2,
                resource: wgpu::BindingResource::Sampler(
                    &device.create_sampler(&Default::default()),
                ),
            },
        ];
        let scene_group = group(&main.get_bind_group_layout(0), &scene_entries);

        let vertex_scene =
            [&prepass, &shadow].map(|p| group(&p.get_bind_group_layout(0), &scene_entries[..1]));

        let shadow_texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("shadow maps"),
            size: wgpu::Extent3d {
                width: SHADOW_SIZE,
                height: SHADOW_SIZE,
                depth_or_array_layers: 3,
            },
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
        let shadow_group = group(
            &main.get_bind_group_layout(2),
            &[
                wgpu::BindGroupEntry {
                    binding: 0,
                    resource: wgpu::BindingResource::TextureView(
                        &shadow_texture.create_view(&Default::default()),
                    ),
                },
                wgpu::BindGroupEntry {
                    binding: 1,
                    resource: wgpu::BindingResource::Sampler(&compare),
                },
            ],
        );
        let shadow_layers = (0..3)
            .map(|i| {
                shadow_texture.create_view(&wgpu::TextureViewDescriptor {
                    dimension: Some(wgpu::TextureViewDimension::D2),
                    base_array_layer: i,
                    array_layer_count: Some(1),
                    ..Default::default()
                })
            })
            .collect();
        let draws = (0..10)
            .map(|i| {
                let b = buffer(
                    "draw",
                    bytemuck::cast_slice(&[0f32; 4]),
                    wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
                );
                let pipeline = match i {
                    0..2 => &main,
                    2..8 => &shadow,
                    _ => &prepass,
                };
                let g = group(
                    &pipeline.get_bind_group_layout(1),
                    &[wgpu::BindGroupEntry {
                        binding: 0,
                        resource: b.as_entire_binding(),
                    }],
                );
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
                size: wgpu::Extent3d {
                    width: size[0],
                    height: size[1],
                    depth_or_array_layers: 1,
                },
                mip_level_count: 1,
                sample_count: samples,
                dimension: wgpu::TextureDimension::D2,
                format,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT | usage,
                view_formats: &[],
            })
        };
        let picture = texture(
            FORMAT,
            1,
            wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_SRC,
        );
        let picture_view = picture.create_view(&Default::default());
        let blit = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: None,
            layout: &self.blit.get_bind_group_layout(0),
            entries: &[wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::TextureView(&picture_view),
            }],
        });
        let view = |t: wgpu::Texture| t.create_view(&Default::default());
        self.target = Some(Target {
            size,
            color: view(texture(FORMAT, SAMPLES, wgpu::TextureUsages::empty())),
            depth: view(texture(DEPTH, SAMPLES, wgpu::TextureUsages::empty())),
            picture,
            picture_view,
            blit,
        });
    }

    pub fn render(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        encoder: &mut wgpu::CommandEncoder,
        size: [u32; 2],
        view: &View,
    ) {
        let size = size.map(|s| s.max(1));
        self.resize(device, size);
        let (view_proj, eye) = camera(view, size[0] as f32 / size[1] as f32);
        let mut glows = [Vec4::ZERO; 6];
        let fade_in = ((view.frame - SWITCH.end + 18.0) / 18.0).clamp(0.0, 1.0);
        let fade_out = 1.0 - ((view.frame - SWITCH.start) / 18.0).clamp(0.0, 1.0);
        let lit = self.islands[view.current]
            .glows
            .iter()
            .map(|g| (g, fade_in));
        let dying = view
            .leaving
            .iter()
            .flat_map(|l| self.islands[*l].glows.iter().map(|g| (g, fade_out)));
        for (slot, (g, k)) in glows.iter_mut().zip(lit.chain(dying)) {
            *slot = g.truncate().extend(g.w * k);
        }
        let light_vp = [
            vec3(-16.0, 10.0, 15.0),
            vec3(14.0, 12.0, 5.0),
            vec3(3.0, -18.0, 14.0),
        ]
        .map(light_matrix);
        queue.write_buffer(
            &self.uniforms,
            0,
            bytemuck::bytes_of(&Uniforms {
                view_proj,
                light_vp,
                eye: eye.extend(1.0),
                glows,
            }),
        );
        for (i, (buffer, _)) in self.draws.iter().enumerate() {
            queue.write_buffer(
                buffer,
                0,
                bytemuck::cast_slice(&[
                    view.frame,
                    (i % 2) as f32,
                    (i / 2).saturating_sub(1) as f32,
                    0.0,
                ]),
            );
        }
        let visible: Vec<(usize, Range<u32>)> = [Some(view.current), view.leaving]
            .into_iter()
            .enumerate()
            .filter_map(|(slot, i)| Some((slot, self.islands[i?].range.clone())))
            .collect();

        for (l, layer) in self.shadow_layers.iter().enumerate() {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("shadow"),
                depth_stencil_attachment: Some(depth(layer, wgpu::StoreOp::Store)),
                ..Default::default()
            });
            pass.set_pipeline(&self.shadow);
            pass.set_bind_group(0, &self.vertex_scene[1], &[]);
            pass.set_vertex_buffer(0, self.instances.slice(..));
            for (slot, range) in &visible {
                pass.set_bind_group(1, &self.draws[2 + l * 2 + slot].1, &[]);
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
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(self.background),
                    store: wgpu::StoreOp::Discard,
                },
            })],
            depth_stencil_attachment: Some(depth(&target.depth, wgpu::StoreOp::Discard)),
            ..Default::default()
        });
        pass.set_vertex_buffer(0, self.instances.slice(..));
        pass.set_pipeline(&self.prepass);
        pass.set_bind_group(0, &self.vertex_scene[0], &[]);
        for (slot, range) in &visible {
            pass.set_bind_group(1, &self.draws[8 + slot].1, &[]);
            pass.draw(0..36, range.clone());
        }
        pass.set_pipeline(&self.main);
        pass.set_bind_group(0, &self.scene_group, &[]);
        pass.set_bind_group(2, &self.shadow_group, &[]);
        for (slot, range) in visible {
            pass.set_bind_group(1, &self.draws[slot].1, &[]);
            pass.draw(0..36, range);
        }
    }

    /// A small picture of every island on a transparent background.
    pub fn thumbnails(
        &mut self,
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        size: u32,
    ) -> Vec<wgpu::TextureView> {
        let before = self.target.take();
        self.background = wgpu::Color::TRANSPARENT;
        let views = (0..self.islands.len())
            .map(|i| {
                let mut encoder = device.create_command_encoder(&Default::default());
                self.render(device, queue, &mut encoder, [size, size], &View::still(i));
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

fn depth(
    view: &wgpu::TextureView,
    store: wgpu::StoreOp,
) -> wgpu::RenderPassDepthStencilAttachment<'_> {
    wgpu::RenderPassDepthStencilAttachment {
        view,
        depth_ops: Some(wgpu::Operations {
            load: wgpu::LoadOp::Clear(1.0),
            store,
        }),
        stencil_ops: None,
    }
}

pub fn load(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    output: wgpu::TextureFormat,
) -> (Scene, Option<Vec<bool>>) {
    let assets = blocks::load();
    (
        Scene::new(device, queue, &assets.layers, output),
        assets.font,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_islands_parse_and_every_block_has_a_place() {
        let (instances, islands) = build_islands();
        assert_eq!(islands.len(), 4);
        assert_eq!(islands.last().unwrap().range.end as usize, instances.len());
        assert!(
            islands
                .iter()
                .all(|i| !i.range.is_empty() && !i.glows.is_empty() && i.glows.len() <= 3)
        );
        assert!(instances.iter().all(|i| (0.0..=1.0).contains(&i.home[3])));
    }

    #[test]
    fn corner_light_darkens_next_to_walls() {
        let wall = |p: IVec3| p == ivec3(1, 0, 1);
        let up = ivec3(0, 0, 1);
        assert_eq!(corner_light(&wall, IVec3::ZERO, up, ivec3(1, 0, 1)), 2);
        assert_eq!(corner_light(&wall, IVec3::ZERO, up, ivec3(0, 0, 1)), 3);
        assert_eq!(corner_light(&|_| true, IVec3::ZERO, up, ivec3(1, 1, 1)), 0);
    }
}
