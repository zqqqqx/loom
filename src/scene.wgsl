// Islands made of instanced cubes. All block motion happens here, so an idle or moving island costs the CPU nothing.
struct Scene {
    view_proj: mat4x4<f32>,
    light_vp: array<mat4x4<f32>, 3>,
    eye: vec4<f32>,
    glows: array<vec4<f32>, 12>, // xyz, power
    glow_colors: array<vec4<f32>, 12>,
};
struct Draw { frame: f32, leaving: f32, shadow: f32, light: f32, offset: vec4<f32> }; // offset.w: 1 if it has shadows
@group(0) @binding(0) var<uniform> scene: Scene;
@group(0) @binding(1) var blocks: texture_2d_array<f32>;
@group(0) @binding(2) var nearest: sampler;
@group(1) @binding(0) var<uniform> draw: Draw;
@group(2) @binding(0) var shadow_map: texture_depth_2d_array;
@group(2) @binding(1) var shadow_cmp: sampler_comparison;

struct Inst {
    @location(0) home: vec4<f32>,  // xyz, height 0..1
    @location(1) far: vec4<f32>,   // xyz, random 0..1
    @location(2) rot: vec4<f32>,   // euler, emission
    @location(3) tint: vec4<f32>,  // rgb, roughness
    @location(4) bits: vec4<u32>,  // layers and top-only tint, ambient occlusion x2, size
};
struct VsOut {
    @builtin(position) @invariant clip: vec4<f32>,
    @location(0) pos: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) uv: vec2<f32>,
    @location(3) ao: f32,
    @location(4) @interpolate(flat) layer: u32,
    @location(5) @interpolate(flat) tint: vec4<f32>,
    @location(6) @interpolate(flat) emission: f32,
};

// Corner order per face: +z -z +x -x +y -y, counter-clockwise from outside. Must match FACES in scene.rs.
const CORNERS = array<vec3<f32>, 24>(
    vec3(0., 0., 1.), vec3(1., 0., 1.), vec3(1., 1., 1.), vec3(0., 1., 1.),
    vec3(0., 1., 0.), vec3(1., 1., 0.), vec3(1., 0., 0.), vec3(0., 0., 0.),
    vec3(1., 0., 0.), vec3(1., 1., 0.), vec3(1., 1., 1.), vec3(1., 0., 1.),
    vec3(0., 1., 0.), vec3(0., 0., 0.), vec3(0., 0., 1.), vec3(0., 1., 1.),
    vec3(1., 1., 0.), vec3(0., 1., 0.), vec3(0., 1., 1.), vec3(1., 1., 1.),
    vec3(0., 0., 0.), vec3(1., 0., 0.), vec3(1., 0., 1.), vec3(0., 0., 1.));
const NORMALS = array<vec3<f32>, 6>(vec3(0., 0., 1.), vec3(0., 0., -1.), vec3(1., 0., 0.), vec3(-1., 0., 0.), vec3(0., 1., 0.), vec3(0., -1., 0.));
const UVS = array<vec2<f32>, 4>(vec2(0., 1.), vec2(1., 1.), vec2(1., 0.), vec2(0., 0.));
const TRI = array<u32, 6>(0u, 1u, 2u, 0u, 2u, 3u);

fn rot_z(a: f32) -> mat3x3<f32> { let c = cos(a); let s = sin(a); return mat3x3(vec3(c, s, 0.), vec3(-s, c, 0.), vec3(0., 0., 1.)); }
fn euler(e: vec3<f32>) -> mat3x3<f32> {
    let cx = cos(e.x); let sx = sin(e.x); let cy = cos(e.y); let sy = sin(e.y);
    return rot_z(e.z) * mat3x3(vec3(cy, 0., -sy), vec3(0., 1., 0.), vec3(sy, 0., cy)) * mat3x3(vec3(1., 0., 0.), vec3(0., cx, sx), vec3(0., -sx, cx));
}
// 0 = scattered, 1 = in place. Islands fall apart from the top and grow from the bottom.
fn settled(h: f32, r: f32) -> f32 {
    if draw.leaving > .5 { return 1. - smoothstep(0., 1., ((draw.frame - 18.) / 44. - (.45 * (1. - h) + .15 * r)) / .4); }
    let t = clamp(((draw.frame - 46.) / 58. - (.5 * h + .12 * r)) / .38, 0., 1.);
    return 1. - pow(1. - t, 3.);
}
struct Placed { pos: vec3<f32>, turn: mat3x3<f32>, k: f32 };
fn place(i: Inst, corner: vec3<f32>) -> Placed {
    let k = settled(i.home.w, i.far.w); let q = 1. - k;
    let turn = euler(i.rot.xyz * q);
    let centre = rot_z(q * 1.1) * mix(i.home.xyz, i.far.xyz, q);
    return Placed(centre + turn * ((corner - .5) * min(1., k * 1.6) * bitcast<f32>(i.bits.w)), turn, k);
}

@vertex fn vs(@builtin(vertex_index) v: u32, i: Inst) -> VsOut {
    let face = v / 6u; let c = TRI[v % 6u]; let n = face * 4u + c;
    // Bits 24 and up: tint only on top, lower like a fluid, and six faces towards more of the same fluid.
    let flags = i.bits.x >> 24u; var corner = CORNERS[n];
    if (flags & 2u) != 0u { corner.z *= 8. / 9.; }
    let p = place(i, corner);
    var o: VsOut;
    o.pos = p.pos; o.clip = scene.view_proj * vec4(p.pos + draw.offset.xyz, 1.); o.normal = p.turn * NORMALS[face]; o.uv = UVS[c];
    o.layer = (i.bits.x >> select(8u, face * 16u, face < 2u)) & 255u;
    let word = select(i.bits.z, i.bits.y, face < 3u);
    o.ao = mix(1., f32((word >> ((n % 12u) * 2u)) & 3u) / 3., smoothstep(.9, 1., p.k));
    o.tint = vec4(select(i.tint.rgb, vec3(1.), (flags & 1u) != 0u && face != 0u), i.tint.w);
    o.emission = i.rot.w;
    // While the blocks still fly each one is whole.
    if p.k > .999 && ((flags >> (face + 2u)) & 1u) != 0u { o.clip = vec4(0., 0., 0., 1.); }
    return o;
}
@vertex fn vs_shadow(@builtin(vertex_index) v: u32, i: Inst) -> @builtin(position) vec4<f32> {
    return scene.light_vp[u32(draw.shadow)] * vec4(place(i, CORNERS[(v / 6u) * 4u + TRI[v % 6u]]).pos, 1.);
}

// Same four soft boxes as the Blender mockup: position and power.
const LIGHTS = array<vec4<f32>, 4>(vec4(-16., 10., 15.3, 3400.), vec4(14., 12., 5.3, 2600.), vec4(3., -18., 14.3, 1500.), vec4(-10., -16., -11.7, 1100.));
const LIGHT_COLORS = array<vec3<f32>, 4>(vec3(.82, .88, 1.), vec3(1., .55, .62), vec3(1., .92, .85), vec3(.5, .62, 1.));
const TAPS = array<vec2<f32>, 7>(vec2(0., 0.), vec2(-.84, -.1), vec2(-.35, .75), vec2(.5, .7), vec2(.95, -.1), vec2(.35, -.85), vec2(-.5, -.8));
fn lit(which: u32, pos: vec3<f32>, n: vec3<f32>) -> f32 {
    let q = scene.light_vp[which] * vec4(pos + n * .06, 1.);
    let uv = q.xy * vec2(.5, -.5) + .5; var sum = 0.;
    for (var t = 0u; t < 7u; t++) { sum += textureSampleCompareLevel(shadow_map, shadow_cmp, uv + TAPS[t] * .009, which, q.z - .0015); }
    return sum / 7.;
}
fn agx(color: vec3<f32>) -> vec3<f32> {
    let m = mat3x3(vec3(.842479, .0423282, .0423757), vec3(.0784336, .878469, .0784336), vec3(.0792237, .0791661, .879143));
    let x = (clamp(log2(max(m * color, vec3(1e-10))), vec3(-12.47393), vec3(4.026069)) + 12.47393) / 16.5;
    let x2 = x * x; let x4 = x2 * x2;
    let y = 15.5 * x4 * x2 - 40.14 * x4 * x + 31.96 * x4 - 6.868 * x2 * x + .4298 * x2 + .1191 * x - .00232;
    let inv = mat3x3(vec3(1.196879, -.0528969, -.0529716), vec3(-.0980209, 1.151903, -.0980435), vec3(-.0990297, -.0989612, 1.151074));
    return clamp(inv * y, vec3(0.), vec3(1.));
}
fn shade(i: VsOut) -> vec3<f32> {
    let t = textureSample(blocks, nearest, i.uv, i.layer);
    let albedo = t.rgb * i.tint.rgb; let n = normalize(i.normal); let here = i.pos + draw.offset.xyz; let view = normalize(scene.eye.xyz - here);
    let ao = mix(.12, 1., i.ao); let gloss = 1. - i.tint.w;
    var light = vec3(.05, .055, .065); var shine = vec3(0.);
    for (var l = 0u; l < 4u; l++) {
        let d = LIGHTS[l].xyz - i.pos; let dir = normalize(d);
        let facing = dot(n, dir);
        if facing <= 0. { continue; }
        var e = LIGHTS[l].w / (3.14159 * dot(d, d));
        if l < 3u && draw.offset.w > .5 { e *= lit(l, i.pos, n); }
        light += LIGHT_COLORS[l] * e * facing;
        if gloss > 0. { shine += LIGHT_COLORS[l] * e * pow(max(dot(n, normalize(dir + view)), 0.), 90.); }
    }
    light *= draw.light; shine *= draw.light;
    for (var g = 0u; g < 12u; g++) {
        if scene.glows[g].w <= 0. { continue; }
        let d = scene.glows[g].xyz - here;
        light += scene.glow_colors[g].rgb * scene.glows[g].w / (12.566 * max(dot(d, d), .3)) * max(dot(n, normalize(d)), 0.);
    }
    let fresnel = pow(1. - max(dot(n, view), 0.), 4.);
    if i.emission > 0. { light = min(light, vec3(1.)); } // or bright light would wash out the colour of lava
    var c = albedo * light * ao / 3.14159 + gloss * gloss * (shine * .12 + fresnel * vec3(.012, .018, .028)) + albedo * i.emission;
    c *= min(1., draw.light * 3.2); // islands in the back keep their glow, but one that fades out takes it along
    return agx(c);
}
@fragment fn fs(i: VsOut) -> @location(0) vec4<f32> { return vec4(shade(i), 1.); }
// The ground shows through, less the flatter one looks at it.
@fragment fn fs_water(i: VsOut) -> @location(0) vec4<f32> {
    let view = normalize(scene.eye.xyz - i.pos - draw.offset.xyz);
    return vec4(shade(i), mix(.72, .92, pow(1. - abs(dot(normalize(i.normal), view)), 2.)));
}

// First pass: only depth, so that every pixel is lit just once.
@fragment fn fs_depth() {}

// Copies the finished picture into egui's pass.
@group(0) @binding(0) var picture: texture_2d<f32>;
@vertex fn vs_blit(@builtin(vertex_index) v: u32) -> @builtin(position) vec4<f32> { return vec4(f32(v & 1u) * 4. - 1., f32(v >> 1u) * 4. - 1., 0., 1.); }
@fragment fn fs_blit(@builtin(position) p: vec4<f32>) -> @location(0) vec4<f32> {
    return textureLoad(picture, min(vec2<u32>(p.xy), textureDimensions(picture) - 1u), 0);
}
