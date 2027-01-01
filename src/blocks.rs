//! Block textures and the game font, read from the player's own Minecraft files. They belong to Mojang and are never shipped.
use std::{fs, io::Read, path::PathBuf};

/// Name and a stand-in colour for as long as Minecraft is not downloaded yet.
pub const TEXTURES: [(&str, [u8; 3]); 17] = [
    ("", [255; 3]),
    ("grass_block_top", [150; 3]),
    ("grass_block_side", [134, 96, 67]),
    ("dirt", [134, 96, 67]),
    ("stone", [126; 3]),
    ("deepslate", [80, 80, 84]),
    ("cherry_log_top", [185, 141, 137]),
    ("cherry_log", [55, 33, 44]),
    ("spruce_log", [59, 38, 17]),
    ("cherry_leaves", [229, 173, 194]),
    ("spruce_leaves", [126; 3]),
    ("gold_ore", [145, 134, 107]),
    ("diamond_ore", [121, 141, 141]),
    ("glowstone", [172, 131, 84]),
    ("snow", [249, 254, 254]),
    ("sand", [219, 207, 163]),
    ("obsidian", [15, 11, 25]),
];

pub struct Assets {
    /// 16x16 RGBA per entry of TEXTURES; the stand-in colour where a texture is missing.
    pub layers: Vec<u8>,
    /// 128x128, true where the font bitmap is set.
    pub font: Option<Vec<bool>>,
}

/// Loom's own download first, then what other launchers left behind, so the very first start already has textures.
fn find_jar() -> Option<PathBuf> {
    if let Some(p) = std::env::var_os("LOOM_JAR") {
        return Some(p.into());
    }
    let roaming = PathBuf::from(std::env::var_os("APPDATA")?);
    [
        "Loom/versions",
        ".minecraft/versions",
        "ModrinthApp/meta/versions",
        "norisk/NoRiskClientV3/meta/versions",
    ]
    .iter()
    .filter_map(|d| fs::read_dir(roaming.join(d)).ok())
    .flatten()
    .flatten()
    .filter(|e| e.file_name().to_string_lossy().starts_with("26.3"))
    .filter_map(|e| fs::read_dir(e.path()).ok())
    .flatten()
    .flatten()
    .map(|e| e.path())
    .find(|p| p.extension().is_some_and(|x| x == "jar"))
}

/// Leaves have holes. A dark version of their average colour looks denser, does not flicker and is cheaper to draw.
fn fill_holes(rgba: &[u8]) -> Vec<u8> {
    let (mut sum, mut count) = ([0u32; 3], 0);
    for p in rgba.as_chunks::<4>().0.iter().filter(|p| p[3] > 127) {
        (0..3).for_each(|c| sum[c] += u32::from(p[c]));
        count += 1;
    }
    let hole = sum.map(|s| (s * 2 / 5 / count.max(1)) as u8);
    rgba.as_chunks::<4>()
        .0
        .iter()
        .flat_map(|p| {
            if p[3] > 127 {
                [p[0], p[1], p[2], 255]
            } else {
                [hole[0], hole[1], hole[2], 255]
            }
        })
        .collect()
}

pub fn load() -> Assets {
    let mut jar = find_jar()
        .and_then(|p| fs::File::open(p).ok())
        .and_then(|f| zip::ZipArchive::new(f).ok());
    let mut read = |path: String| -> Option<image::RgbaImage> {
        let mut bytes = Vec::new();
        jar.as_mut()?
            .by_name(&path)
            .ok()?
            .read_to_end(&mut bytes)
            .ok()?;
        Some(image::load_from_memory(&bytes).ok()?.to_rgba8())
    };
    let mut layers = Vec::with_capacity(TEXTURES.len() * 1024);
    for (name, [r, g, b]) in TEXTURES {
        match read(format!("assets/minecraft/textures/block/{name}.png"))
            .filter(|i| i.width() == 16 && i.height() >= 16)
        {
            Some(i) => layers.extend_from_slice(&fill_holes(&i.as_raw()[..1024])),
            None => layers.extend([r, g, b, 255].repeat(256)),
        }
    }
    let font = read("assets/minecraft/textures/font/ascii.png".into())
        .filter(|i| i.dimensions() == (128, 128))
        .map(|i| i.pixels().map(|p| p[3] > 127 && p[0] > 127).collect());
    Assets { layers, font }
}

#[cfg(test)]
mod tests {
    #[test]
    fn holes_become_dark_and_opaque() {
        assert_eq!(
            super::fill_holes(&[100, 50, 200, 255, 9, 9, 9, 0]),
            [100, 50, 200, 255, 40, 20, 80, 255]
        );
    }
}
