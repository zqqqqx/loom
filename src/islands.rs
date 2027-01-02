//! Islands as lists of blocks: the built-in ones and the player's own builds from schematic files.
use crate::net::Result;
use bytemuck::{Pod, Zeroable};
use glam::{IVec3, Vec3, ivec3};
use std::{
    collections::{HashMap, HashSet},
    io::Read,
    ops::Range,
    path::Path,
    sync::LazyLock,
};

pub const NAMES: [&str; 12] = ["Cherry", "Winter", "Desert", "Portal", "Nether", "End", "Mushroom", "Amethyst", "Badlands", "Reef", "Farm", "Deep Dark"];
const BUILT_IN: &str = include_str!("../assets/islands.txt");
/// Exposed blocks an own build may have.
const MAX_BLOCKS: usize = 20_000;

/// Average colour of every block texture. Also tells which textures exist.
static COLORS: LazyLock<HashMap<&str, [u8; 3]>> = LazyLock::new(|| {
    let line = |l: &'static str| {
        let mut p = l.split(' ');
        let name = p.next()?;
        let mut n = || p.next()?.parse().ok();
        Some((name, [n()?, n()?, n()?]))
    };
    include_str!("../assets/colors.txt").lines().filter_map(line).collect()
});
pub fn color(texture: &str) -> [u8; 3] {
    if texture.is_empty() { [255; 3] } else { COLORS.get(texture).copied().unwrap_or([130; 3]) }
}

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
pub struct Instance {
    pub home: [f32; 4],
    pub far: [f32; 4],
    pub rot: [f32; 4],
    pub tint: [f32; 4],
    pub bits: [u32; 4],
}

pub struct Island {
    /// Everything that hides what is behind it.
    pub range: Range<u32>,
    /// Water, drawn last because one sees through it.
    pub water: Range<u32>,
    /// Position and power of up to three lights, and their colours.
    pub glows: Vec<([f32; 4], [f32; 3])>,
}

/// How a block looks.
struct Look {
    /// Top, side and bottom.
    textures: [String; 3],
    tint: [f32; 3],
    emission: f32,
    rough: f32,
    /// The tint only counts for the top, as with grass.
    top_only: bool,
}

const WARM: [f32; 3] = [1.0, 0.58, 0.22];

/// Water or lava, by both of its names.
fn fluid(kind: &str) -> Option<&str> {
    Some(kind.trim_start_matches("minecraft:")).filter(|k| matches!(*k, "water" | "lava"))
}

/// Light a block gives off: power and colour.
fn glow(kind: &str) -> Option<(f32, [f32; 3])> {
    Some(match kind.trim_start_matches("minecraft:") {
        "glow" | "glowstone" => (160.0, WARM),
        "shroom" | "shroomlight" | "jack" | "jack_o_lantern" | "window" | "lantern" | "campfire" => (72.0, [1.0, 0.55, 0.2]),
        "rod" | "end_rod" => (72.0, [1.0, 0.85, 0.95]),
        "sea" | "sea_lantern" | "beacon" => (72.0, [0.6, 0.95, 1.0]),
        "soul" | "soul_lantern" => (72.0, [0.15, 0.85, 1.0]),
        "ochre_froglight" | "verdant_froglight" | "pearlescent_froglight" => (90.0, [0.9, 0.95, 0.85]),
        _ => return None,
    })
}

fn look(kind: &str) -> Look {
    const W: [f32; 3] = [1.0; 3];
    let l = |textures: [&str; 3], tint, emission, rough, top_only| Look { textures: textures.map(str::to_owned), tint, emission, rough, top_only };
    let all = |t| l([t; 3], W, 0.0, 1.0, false);
    let tinted = |t, tint, emission, rough| l([t; 3], tint, emission, rough, false);
    match kind {
        "grass" => l(["grass_block_top", "grass_block_side", "dirt"], [0.33, 0.66, 0.17], 0.0, 1.0, true),
        "log" => l(["cherry_log_top", "cherry_log", "cherry_log_top"], W, 0.0, 1.0, false),
        "slog" => all("spruce_log"),
        "olog" => all("oak_log"),
        "leaf" => tinted("cherry_leaves", W, 0.04, 1.0),
        "sleaf" => tinted("spruce_leaves", [0.24, 0.42, 0.27], 0.0, 1.0),
        "azalea" => tinted("flowering_azalea_leaves", W, 0.04, 1.0),
        "stone" => tinted("stone", [0.8, 0.8, 0.85], 0.0, 1.0),
        "deep" | "dark" => all("deepslate"),
        "gold" => all("gold_ore"),
        "dia" => tinted("diamond_ore", W, 0.25, 1.0),
        "glow" => tinted("glowstone", W, 7.0, 1.0),
        "snow" => tinted("snow", [0.92, 0.95, 1.0], 0.0, 1.0),
        "sand" => all("sand"),
        "obs" => tinted("obsidian", [1.3, 1.1, 1.5], 0.0, 0.5),
        "water" => tinted("water_still", [0.1, 0.5, 2.0], 0.06, 0.2),
        "ice" => tinted("ice", [0.8, 0.9, 1.0], 0.0, 0.1),
        "lava" => tinted("lava_still", [1.0, 0.8, 0.6], 1.1, 1.0),
        "nyl" => l(["crimson_nylium", "crimson_nylium_side", "netherrack"], W, 0.0, 1.0, false),
        "nrack" => all("netherrack"),
        "black" => all("blackstone"),
        "wart" => tinted("nether_wart_block", [1.3, 1.0, 1.0], 0.12, 1.0),
        "cstem" => all("crimson_stem"),
        "shroom" => tinted("shroomlight", W, 6.0, 1.0),
        "endst" => all("end_stone"),
        "purp" => all("purpur_block"),
        "chor" => all("chorus_plant"),
        "chof" => tinted("chorus_flower", W, 0.3, 1.0),
        "rod" => tinted("", [1.0, 0.92, 0.98], 6.0, 1.0),
        "myc" => l(["mycelium_top", "mycelium_side", "dirt"], W, 0.0, 1.0, false),
        "redm" => all("red_mushroom_block"),
        "brom" => all("brown_mushroom_block"),
        "stem" => all("mushroom_stem"),
        "moss" => all("moss_block"),
        "ame" => tinted("amethyst_block", W, 1.1, 1.0),
        "calc" => all("calcite"),
        "bas" => all("smooth_basalt"),
        "rsand" => all("red_sand"),
        "t0" => all("terracotta"),
        "t1" => all("orange_terracotta"),
        "t2" => all("yellow_terracotta"),
        "t3" => all("white_terracotta"),
        "pris" => all("prismarine_bricks"),
        "dpris" => all("dark_prismarine"),
        "sea" => tinted("sea_lantern", W, 4.0, 1.0),
        "c0" => all("tube_coral_block"),
        "c1" => all("brain_coral_block"),
        "c2" => all("bubble_coral_block"),
        "c3" => all("fire_coral_block"),
        "c4" => all("horn_coral_block"),
        "hay" => l(["hay_block_top", "hay_block_side", "hay_block_top"], W, 0.0, 1.0, false),
        "soil" => l(["farmland_moist", "dirt", "dirt"], W, 0.0, 1.0, false),
        "wheat" => tinted("hay_block_side", [0.85, 0.68, 0.2], 0.0, 1.0),
        "plank" => all("oak_planks"),
        "roof" => all("dark_oak_planks"),
        "pump" => all("pumpkin_side"),
        "jack" => tinted("jack_o_lantern", W, 2.5, 1.0),
        "window" => tinted("", [1.0, 0.72, 0.35], 5.0, 1.0),
        "sculk" => tinted("sculk", W, 0.5, 1.0),
        "soul" => tinted("", [0.15, 0.85, 0.95], 7.0, 1.0),
        _ => look_of_game_block(kind.trim_start_matches("minecraft:")),
    }
}

/// Blocks that are not full cubes and would look wrong as one.
fn is_small(name: &str) -> bool {
    const PARTS: [&str; 24] = [
        "torch",
        "rail",
        "button",
        "lever",
        "sign",
        "carpet",
        "pressure_plate",
        "sapling",
        "candle",
        "tulip",
        "orchid",
        "daisy",
        "poppy",
        "dandelion",
        "fern",
        "short_grass",
        "tall_grass",
        "vine",
        "ladder",
        "chain",
        "iron_bars",
        "glass_pane",
        "banner",
        "redstone_wire",
    ];
    name == "air" || name.ends_with("_air") || PARTS.iter().any(|p| name.contains(p))
}

fn look_of_game_block(name: &str) -> Look {
    let exists = |n: &str| COLORS.contains_key(n);
    // Stairs, slabs and walls take the texture of the full block.
    let base = ["_stairs", "_slab", "_wall", "_fence_gate", "_fence", "_trapdoor", "_door"].iter().find_map(|s| name.strip_suffix(s)).unwrap_or(name);
    let bases = [
        name.to_owned(),
        base.to_owned(),
        format!("{base}s"),
        format!("{base}_planks"),
        format!("{base}_block"),
        base.trim_start_matches("waxed_").to_owned(),
        base.trim_start_matches("smooth_").to_owned(),
    ];
    let find = |ends: &[&str]| bases.iter().flat_map(|b| ends.iter().map(move |e| format!("{b}{e}"))).find(|n| exists(n));
    let side = find(&["_side", "", "_front", "_top"]);
    let top = find(&["_top", "_end", ""]).or(side.clone());
    let bottom = if name == "grass_block" { Some("dirt".into()) } else { find(&["_bottom", "_top", "_end", ""]).or(side.clone()) };
    let (tint, top_only) = match name {
        "grass_block" => ([0.33, 0.66, 0.17], true),
        "birch_leaves" => ([0.5, 0.65, 0.33], false),
        "spruce_leaves" => ([0.24, 0.42, 0.27], false),
        "oak_leaves" | "jungle_leaves" | "acacia_leaves" | "dark_oak_leaves" | "mangrove_leaves" => ([0.33, 0.66, 0.17], false),
        "water" => return look("water"),
        "lava" => return look("lava"),
        "ice" | "packed_ice" | "blue_ice" => ([0.9, 0.95, 1.0], false),
        _ if side.is_none() => ([0.45; 3], false),
        _ => ([1.0; 3], false),
    };
    let emission = glow(name).map_or(if name == "magma_block" { 0.6 } else { 0.0 }, |_| 5.0);
    Look { textures: [top, side, bottom].map(Option::unwrap_or_default), tint, emission, rough: 1.0, top_only }
}

/// Textures in use, in the order of their layers on the graphics card.
pub struct Textures(pub Vec<String>);
impl Textures {
    fn layer(&mut self, name: &str) -> u32 {
        let at = self.0.iter().position(|n| n == name).unwrap_or_else(|| {
            self.0.push(name.to_owned());
            self.0.len() - 1
        });
        // Only 255 fit. The first one is plain white.
        if at < 255 { at as u32 } else { 0 }
    }
}

/// Outward direction and corners per face. Must match CORNERS in scene.wgsl.
const FACES: [(IVec3, [IVec3; 4]); 6] = [
    (ivec3(0, 0, 1), [ivec3(0, 0, 1), ivec3(1, 0, 1), ivec3(1, 1, 1), ivec3(0, 1, 1)]),
    (ivec3(0, 0, -1), [ivec3(0, 1, 0), ivec3(1, 1, 0), ivec3(1, 0, 0), ivec3(0, 0, 0)]),
    (ivec3(1, 0, 0), [ivec3(1, 0, 0), ivec3(1, 1, 0), ivec3(1, 1, 1), ivec3(1, 0, 1)]),
    (ivec3(-1, 0, 0), [ivec3(0, 1, 0), ivec3(0, 0, 0), ivec3(0, 0, 1), ivec3(0, 1, 1)]),
    (ivec3(0, 1, 0), [ivec3(1, 1, 0), ivec3(0, 1, 0), ivec3(0, 1, 1), ivec3(1, 1, 1)]),
    (ivec3(0, -1, 0), [ivec3(0, 0, 0), ivec3(1, 0, 0), ivec3(1, 0, 1), ivec3(0, 0, 1)]),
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
    if sa && sb { 0 } else { 3 - sa as u32 - sb as u32 - solid(block + dir + a + b) as u32 }
}

type Blocks = Vec<(IVec3, String)>;

/// Reads `x y z kind` lines, with `#` before every island. Broken lines are skipped.
fn parse(text: &str) -> Vec<Blocks> {
    let mut out: Vec<Blocks> = Vec::new();
    for line in text.lines() {
        if line.starts_with('#') {
            out.push(Vec::new());
            continue;
        }
        let mut p = line.split(' ');
        let mut n = || p.next().and_then(|v| v.parse().ok());
        if let (Some(x), Some(y), Some(z)) = (n(), n(), n())
            && let (Some(kind), Some(list)) = (p.next(), out.last_mut())
        {
            list.push((ivec3(x, y, z), kind.to_owned()));
        }
    }
    out
}

/// All built-in islands, then the given own ones in the format of `read_schematic`.
pub fn build(own: &[String]) -> (Vec<Instance>, Vec<Island>, Textures) {
    let (mut instances, mut islands, mut textures) = (Vec::new(), Vec::new(), Textures(vec![String::new()]));
    let mut seed = 0x9E37_79B9_u32;
    let mut random = move |lo: f32, hi: f32| {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        lo + (hi - lo) * (seed as f32 / u32::MAX as f32)
    };
    let own = own.iter().map(|t| parse(t).pop().filter(|b| !b.is_empty()).unwrap_or_else(|| vec![(IVec3::ZERO, "stone".into())]));
    let built_in = parse(BUILT_IN);
    let count = built_in.len();
    for (index, mut blocks) in built_in.into_iter().chain(own).enumerate() {
        let start = instances.len() as u32;
        blocks.sort_by_key(|(_, k)| fluid(k) == Some("water"));
        let water = start + blocks.iter().filter(|(_, k)| fluid(k) != Some("water")).count() as u32;
        let map: HashMap<IVec3, &str> = blocks.iter().map(|(p, k)| (*p, k.as_str())).collect();
        let solid = |p: IVec3| map.get(&p).is_some_and(|k| !(*k == "ice" || fluid(k).is_some()) && glow(k).is_none());
        let (lo, hi) = blocks.iter().fold((IVec3::MAX, IVec3::MIN), |(l, h), (p, _)| (l.min(*p), h.max(*p)));
        let size = (hi - lo + IVec3::ONE).as_vec3();
        // Own builds are centred and made to fit, the built-in ones already do.
        let (scale, middle) = if index < count { (1.0, Vec3::ZERO) } else { ((19.0 / size.truncate().length()).min(15.0 / size.z).min(1.6), lo.as_vec3() + size / 2.0) };
        let lift = if index < count { Vec3::ZERO } else { Vec3::new(0.0, 0.0, 1.5) };
        let mut lights = Vec::new();
        for (p, kind) in &blocks {
            let look = look(kind);
            let c = (p.as_vec3() + 0.5 - middle) * scale + lift;
            let a = c.y.atan2(c.x) + random(-0.5, 0.5);
            let far = [a.cos() * random(9.0, 17.0), a.sin() * random(9.0, 17.0), c.z * 0.6 + random(-5.0, 7.0), random(0.0, 1.0)];
            let mut ao = [0u32; 2];
            for (f, (dir, corners)) in FACES.iter().enumerate() {
                for (i, corner) in corners.iter().enumerate() {
                    ao[f / 3] |= corner_light(&solid, *p, *dir, *corner) << ((f % 3 * 4 + i) * 2);
                }
            }
            // Fluids have no walls between each other, and end a little below the block unless more is above.
            let mut flow = 0;
            if let Some(own) = fluid(kind) {
                let same = |d: IVec3| map.get(&(*p + d)).is_some_and(|k| fluid(k) == Some(own));
                flow = FACES.iter().enumerate().filter(|(_, (d, _))| same(*d)).fold(0, |bits, (f, _)| bits | 4 << f) | if same(IVec3::Z) { 0 } else { 2 };
            }
            if let Some((power, color)) = glow(kind) {
                lights.push((c.extend(0.0) + glam::Vec4::new(0.0, 0.0, 1.2 * scale, power), color));
            }
            let [top, side, bottom] = look.textures.map(|t| textures.layer(&t));
            instances.push(Instance {
                home: c.extend((p.z - lo.z) as f32 / (hi.z - lo.z).max(1) as f32).into(),
                far,
                rot: [random(-3.0, 3.0), random(-3.0, 3.0), random(-3.0, 3.0), look.emission],
                tint: [look.tint[0], look.tint[1], look.tint[2], look.rough],
                bits: [top | side << 8 | bottom << 16 | (u32::from(look.top_only) | flow) << 24, ao[0], ao[1], scale.to_bits()],
            });
        }
        if map.values().any(|k| *k == "lava") {
            lights.insert(0, (glam::Vec4::new(3.0, -2.7, 2.2, 260.0), [1.0, 0.45, 0.15]));
        }
        // Three lights, spread over all there are.
        let step = lights.len().div_ceil(3).max(1);
        let glows = lights.iter().step_by(step).map(|(p, c)| ((*p).into(), *c)).collect();
        islands.push(Island { range: start..water, water: water..instances.len() as u32, glows });
    }
    (instances, islands, textures)
}

/// The parts of Minecraft's NBT format that schematics use.
pub enum Nbt {
    Number(i64),
    Bytes(Vec<u8>),
    Longs(Vec<u64>),
    Text(String),
    List(Vec<Nbt>),
    Map(HashMap<String, Nbt>),
    Other,
}

struct Reader<'a>(&'a [u8]);
impl Reader<'_> {
    fn take(&mut self, n: usize) -> Option<&[u8]> {
        let (a, b) = self.0.split_at_checked(n)?;
        self.0 = b;
        Some(a)
    }
    fn int(&mut self, bytes: usize) -> Option<i64> {
        let raw = self.take(bytes)?.iter().fold(0u64, |v, b| v << 8 | u64::from(*b));
        let shift = 64 - 8 * bytes as u32;
        Some((raw << shift) as i64 >> shift)
    }
    fn length(&mut self) -> Option<usize> {
        // Every element takes at least a byte, so a larger number is a broken file.
        usize::try_from(self.int(4)?).ok().filter(|n| *n <= self.0.len().max(1))
    }
    fn text(&mut self) -> Option<String> {
        let n = self.int(2)? as u16;
        Some(String::from_utf8_lossy(self.take(n.into())?).into_owned())
    }
    fn value(&mut self, kind: u8, depth: u32) -> Option<Nbt> {
        if depth > 64 {
            return None;
        }
        Some(match kind {
            1..=4 => Nbt::Number(self.int([1, 2, 4, 8][kind as usize - 1])?),
            5 | 6 => {
                self.take(if kind == 5 { 4 } else { 8 })?;
                Nbt::Other
            }
            7 => {
                let n = self.length()?;
                Nbt::Bytes(self.take(n)?.to_vec())
            }
            8 => Nbt::Text(self.text()?),
            9 => {
                let (kind, n) = (self.take(1)?[0], self.length()?);
                Nbt::List((0..if kind == 0 { 0 } else { n }).map(|_| self.value(kind, depth + 1)).collect::<Option<_>>()?)
            }
            10 => {
                let mut map = HashMap::new();
                loop {
                    let kind = self.take(1)?[0];
                    if kind == 0 {
                        break Nbt::Map(map);
                    }
                    let name = self.text()?;
                    map.insert(name, self.value(kind, depth + 1)?);
                }
            }
            11 => {
                let n = self.length()?;
                self.take(n.checked_mul(4)?)?;
                Nbt::Other
            }
            12 => Nbt::Longs((0..self.length()?).map(|_| Some(self.int(8)? as u64)).collect::<Option<_>>()?),
            _ => return None,
        })
    }
}

/// Reads a file of the game that is already unpacked. The outermost part has a name nobody needs.
pub fn nbt(bytes: &[u8]) -> Option<Nbt> {
    let mut reader = Reader(bytes);
    let kind = reader.take(1)?[0];
    reader.text()?;
    reader.value(kind, 0)
}

impl Nbt {
    pub fn get(&self, key: &str) -> Option<&Self> {
        if let Self::Map(m) = self { m.get(key) } else { None }
    }
    pub fn number(&self) -> Option<i64> {
        if let Self::Number(n) = self { Some(*n) } else { None }
    }
    pub fn text(&self) -> Option<&str> {
        if let Self::Text(t) = self { Some(t) } else { None }
    }
    pub fn list(&self) -> Option<&[Self]> {
        if let Self::List(l) = self { Some(l) } else { None }
    }
}

/// Every block with its position in the game: x, height, z.
type Raw = Vec<([i32; 3], String)>;

fn sponge(root: &Nbt) -> Option<Raw> {
    let size = |k: &str| Some(root.get(k)?.number()? as u16 as usize);
    let (w, l) = (size("Width")?, size("Length")?);
    let blocks = root.get("Blocks").unwrap_or(root);
    let Nbt::Map(palette) = blocks.get("Palette")? else { return None };
    let names: HashMap<i64, &str> = palette.iter().filter_map(|(k, v)| Some((v.number()?, k.split('[').next()?))).collect();
    let Nbt::Bytes(data) = blocks.get("Data").or_else(|| blocks.get("BlockData"))? else { return None };
    let (mut out, mut at, mut value, mut shift) = (Vec::new(), 0usize, 0i64, 0);
    for b in data {
        value |= i64::from(b & 127) << shift;
        shift += 7;
        if b & 128 != 0 {
            if shift > 28 {
                return None;
            }
            continue;
        }
        out.push(([at % w.max(1), at / (w * l).max(1), at / w.max(1) % l.max(1)].map(|v| v as i32), (*names.get(&value)?).to_owned()));
        (at, value, shift) = (at + 1, 0, 0);
    }
    Some(out)
}

fn litematica(root: &Nbt) -> Option<Raw> {
    let Nbt::Map(regions) = root.get("Regions")? else { return None };
    let mut out = Vec::new();
    for r in regions.values() {
        let axis = |v: &Nbt, k: &str| Some(v.get(k)?.number()? as i32);
        let triple = |k: &str| {
            let v = r.get(k)?;
            Some([axis(v, "x")?, axis(v, "y")?, axis(v, "z")?])
        };
        let (size, position) = (triple("Size")?, triple("Position")?);
        // A negative size means the region grows the other way from its position.
        let origin = [0, 1, 2].map(|i| if size[i] < 0 { position[i] + size[i] + 1 } else { position[i] });
        let [w, h, l] = size.map(|s| s.unsigned_abs() as usize);
        let names: Vec<&str> = r.get("BlockStatePalette")?.list()?.iter().filter_map(|p| p.get("Name")?.text()).collect();
        let Nbt::Longs(data) = r.get("BlockStates")? else { return None };
        let bits = (usize::BITS - names.len().saturating_sub(1).leading_zeros()).max(2) as usize;
        for i in 0..w.checked_mul(h)?.checked_mul(l)? {
            let (word, offset) = (i * bits / 64, i * bits % 64);
            let mut value = data.get(word)? >> offset;
            if offset + bits > 64 {
                value |= data.get(word + 1)? << (64 - offset);
            }
            let name = names.get((value & ((1 << bits) - 1)) as usize)?;
            out.push(([origin[0] + (i % w) as i32, origin[1] + (i / (w * l)) as i32, origin[2] + (i / w % l) as i32], (*name).to_owned()));
        }
    }
    Some(out)
}

fn structure(root: &Nbt) -> Option<Raw> {
    let names: Vec<&str> = root.get("palette")?.list()?.iter().map(|p| p.get("Name").and_then(Nbt::text).unwrap_or("air")).collect();
    let block = |b: &Nbt| {
        let p: Vec<i32> = b.get("pos")?.list()?.iter().filter_map(|n| Some(n.number()? as i32)).collect();
        Some((<[i32; 3]>::try_from(p).ok()?, (*names.get(b.get("state")?.number()? as usize)?).to_owned()))
    };
    root.get("blocks")?.list()?.iter().map(block).collect()
}

/// Turns a schematic into island text. Blocks nobody can see are left out.
pub fn read_schematic(path: &Path) -> Result<String> {
    let file = std::fs::File::open(path).map_err(|e| e.to_string())?;
    let mut bytes = Vec::new();
    // A limit, because a small file could unpack to an enormous one.
    flate2::read::GzDecoder::new(file).take(256 << 20).read_to_end(&mut bytes).map_err(|_| "This is not a schematic file")?;
    let mut reader = Reader(&bytes);
    let root = (reader.take(1) == Some(&[10])).then(|| reader.text()).flatten().and_then(|_| reader.value(10, 0)).ok_or("This schematic file is damaged")?;
    let root = root.get("Schematic").unwrap_or(&root);
    if matches!(root.get("Blocks"), Some(Nbt::Bytes(_))) {
        return Err("This is the old format from before Minecraft 1.13. Please save it again as .schem.".into());
    }
    let raw = sponge(root).or_else(|| litematica(root)).or_else(|| structure(root)).ok_or("Loom cannot read this kind of schematic")?;
    // Height is z here, and the game's z points the other way, so that nothing is mirrored.
    let blocks: HashMap<IVec3, String> = raw.into_iter().filter(|(_, n)| !is_small(n.trim_start_matches("minecraft:"))).map(|([x, y, z], n)| (ivec3(x, -z, y), n)).collect();
    let covers = |p: IVec3| blocks.get(&p).is_some_and(|n| !n.contains("glass") && !n.contains("leaves") && fluid(n).is_none());
    let mut seen: Vec<(&IVec3, &String)> = blocks.iter().filter(|(p, _)| FACES.iter().any(|(d, _)| !covers(**p + *d))).collect();
    if seen.is_empty() {
        return Err("This schematic has no blocks".into());
    }
    if seen.len() > MAX_BLOCKS {
        return Err(format!("This build is too big: {} visible blocks, {MAX_BLOCKS} are possible", seen.len()));
    }
    seen.sort_by_key(|(p, _)| (p.z, p.y, p.x));
    Ok(std::iter::once("#".to_owned()).chain(seen.into_iter().map(|(p, n)| format!("{} {} {} {}", p.x, p.y, p.z, n.replace(' ', "_")))).collect::<Vec<_>>().join("\n"))
}

/// Turns an own island by a quarter.
pub fn turn(text: &str) -> String {
    let blocks = parse(text).pop().unwrap_or_default();
    std::iter::once("#".to_owned()).chain(blocks.into_iter().map(|(p, k)| format!("{} {} {} {k}", -p.y, p.x, p.z))).collect::<Vec<_>>().join("\n")
}

/// Number of blocks in an own island.
pub fn count(text: &str) -> usize {
    text.lines().filter(|l| !l.starts_with('#')).collect::<HashSet<_>>().len()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn all_islands_have_blocks_lights_and_known_textures() {
        let (instances, islands, textures) = build(&[]);
        assert_eq!(islands.len(), NAMES.len());
        assert_eq!(islands.last().unwrap().water.end as usize, instances.len());
        assert!(islands.iter().all(|i| !i.range.is_empty() && !i.glows.is_empty() && i.glows.len() <= 3));
        assert!(instances.iter().all(|i| (0.0..=1.0).contains(&i.home[3])));
        for t in &textures.0[1..] {
            assert!(COLORS.contains_key(t.as_str()), "{t}");
        }
    }

    /// A pond that is open at the side would hang over the edge as a blue cube.
    #[test]
    fn ponds_have_a_bank_all_around() {
        for (name, blocks) in NAMES.iter().zip(parse(BUILT_IN)) {
            let map: HashMap<IVec3, String> = blocks.into_iter().collect();
            for (p, _) in map.iter().filter(|(_, k)| fluid(k).is_some()) {
                assert!([IVec3::X, IVec3::NEG_X, IVec3::Y, IVec3::NEG_Y].iter().all(|d| map.contains_key(&(*p + *d))), "{name} {p}");
            }
        }
    }

    #[test]
    fn water_is_drawn_last_and_has_no_walls_inside() {
        let (instances, islands, _) = build(&["#\n0 0 0 water\n1 0 0 minecraft:water\n0 0 1 stone".into()]);
        let own = islands.last().unwrap();
        assert_eq!((own.range.len(), own.water.len()), (1, 2));
        let bits = |i: u32| instances[i as usize].bits[0] >> 24;
        // Lower than a block, and the side towards the other water is gone: +x for the first, -x for the second.
        assert_eq!((bits(own.range.start), bits(own.water.start), bits(own.water.start + 1)), (0, 2 | 4 << 2, 2 | 4 << 3));
    }

    #[test]
    fn corner_light_darkens_next_to_walls() {
        let wall = |p: IVec3| p == ivec3(1, 0, 1);
        let up = ivec3(0, 0, 1);
        assert_eq!(corner_light(&wall, IVec3::ZERO, up, ivec3(1, 0, 1)), 2);
        assert_eq!(corner_light(&wall, IVec3::ZERO, up, ivec3(0, 0, 1)), 3);
        assert_eq!(corner_light(&|_| true, IVec3::ZERO, up, ivec3(1, 1, 1)), 0);
    }

    #[test]
    fn game_blocks_find_their_textures() {
        let side = |n: &str| look(n).textures[1].clone();
        assert_eq!(side("minecraft:stone_brick_stairs"), "stone_bricks");
        assert_eq!(side("minecraft:oak_slab"), "oak_planks");
        assert_eq!(look("minecraft:grass_block").textures, ["grass_block_top", "grass_block_side", "dirt"]);
        assert_eq!(look("minecraft:oak_log").textures[0], "oak_log_top");
        assert_eq!(side("othermod:thing"), "");
    }

    /// Writes NBT the way the game does.
    fn tag(kind: u8, name: &str, body: &[u8]) -> Vec<u8> {
        [&[kind][..], &(name.len() as u16).to_be_bytes(), name.as_bytes(), body].concat()
    }
    fn file(name: &str, content: &[u8]) -> std::path::PathBuf {
        let path = std::env::temp_dir().join(format!("loom-{}-{name}", std::process::id()));
        let mut gz = flate2::write::GzEncoder::new(std::fs::File::create(&path).unwrap(), flate2::Compression::fast());
        gz.write_all(&tag(10, "", &[content, &[0]].concat())).unwrap();
        gz.finish().unwrap();
        path
    }
    fn short(n: i16) -> [u8; 2] {
        n.to_be_bytes()
    }
    fn array(data: &[u8]) -> Vec<u8> {
        [&(data.len() as i32).to_be_bytes()[..], data].concat()
    }

    #[test]
    fn a_sponge_schematic_becomes_an_island() {
        let palette = [tag(3, "minecraft:air", &0i32.to_be_bytes()), tag(3, "minecraft:oak_stairs[facing=east]", &1i32.to_be_bytes()), vec![0]].concat();
        let content = [tag(2, "Width", &short(2)), tag(2, "Height", &short(1)), tag(2, "Length", &short(2)), tag(10, "Palette", &palette), tag(7, "BlockData", &array(&[1, 0, 0, 1]))].concat();
        let text = read_schematic(&file("a.schem", &content)).unwrap();
        assert_eq!(text, "#\n1 -1 0 minecraft:oak_stairs\n0 0 0 minecraft:oak_stairs");
        assert_eq!(build(&[text]).1.len(), NAMES.len() + 1);
    }

    #[test]
    fn a_litematic_with_values_across_two_longs_is_read() {
        // Five names need three bits, so block 21 lies across the first and second number.
        let name = |n: &str| [tag(8, "Name", &[&(n.len() as u16).to_be_bytes()[..], n.as_bytes()].concat()), vec![0]].concat();
        let names = ["air", "stone", "dirt", "sand", "gold_block"].map(name).concat();
        let palette = [&[10][..], &5i32.to_be_bytes(), &names].concat();
        let words = [4u64 << 63, 4 >> 1];
        let longs = [&2i32.to_be_bytes()[..], &words.map(u64::to_be_bytes).concat()].concat();
        let xyz = |x: i32, y: i32, z: i32| [tag(3, "x", &x.to_be_bytes()), tag(3, "y", &y.to_be_bytes()), tag(3, "z", &z.to_be_bytes()), vec![0]].concat();
        let region = [tag(10, "Size", &xyz(-22, 1, 1)), tag(10, "Position", &xyz(21, 0, 0)), tag(9, "BlockStatePalette", &palette), tag(12, "BlockStates", &longs), vec![0]].concat();
        let content = tag(10, "Regions", &[tag(10, "Main", &region), vec![0]].concat());
        assert_eq!(read_schematic(&file("b.litematic", &content)).unwrap(), "#\n21 0 0 gold_block");
    }

    #[test]
    fn broken_files_give_a_message_instead_of_a_crash() {
        let huge = tag(7, "BlockData", &i32::MAX.to_be_bytes());
        assert!(read_schematic(&file("c.schem", &huge)).unwrap_err().contains("damaged"));
        assert!(read_schematic(&file("d.schem", &tag(7, "Blocks", &array(&[1])))).unwrap_err().contains("old format"));
        let plain = std::env::temp_dir().join(format!("loom-{}-e.schem", std::process::id()));
        std::fs::write(&plain, "hello").unwrap();
        assert!(read_schematic(&plain).unwrap_err().contains("not a schematic"));
    }
}
