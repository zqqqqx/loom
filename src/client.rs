//! Loom's own mod: which game gets it, and its settings, shared by all packs or kept by one.
use crate::{game, net::Result, packs::Source};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha1::{Digest, Sha1};
use std::{
    collections::BTreeMap,
    fs,
    path::{Path, PathBuf},
    sync::LazyLock,
};

const JARS: [(&str, &[u8]); 2] = [("26.3", include_bytes!(concat!(env!("OUT_DIR"), "/26.3.jar"))), ("26.4", include_bytes!(concat!(env!("OUT_DIR"), "/26.4.1.jar")))];

/// The same description the mod reads, so both always know the same settings.
static OPTIONS: LazyLock<Value> = LazyLock::new(|| serde_json::from_str(include_str!("../client/src/main/resources/options.json")).expect("checked by a test"));

fn jar(minecraft: &str) -> Option<&'static [u8]> {
    JARS.into_iter().find(|(game, _)| minecraft == *game || minecraft.strip_prefix(game).is_some_and(|rest| rest.starts_with('.'))).map(|(_, jar)| jar).filter(|jar| !jar.is_empty())
}
pub fn supports(minecraft: &str) -> bool {
    jar(minecraft).is_some()
}
/// Writes the mod next to the packs, not into them, and returns its path.
pub fn install(minecraft: &str) -> Result<Option<PathBuf>> {
    let Some(jar) = jar(minecraft) else { return Ok(None) };
    let sum: String = Sha1::digest(jar).iter().take(6).map(|b| format!("{b:02x}")).collect();
    let path = game::root().join("client").join(format!("loom-{sum}.jar"));
    if !path.exists() {
        fs::create_dir_all(game::root().join("client"))
            .and_then(|()| fs::write(path.with_extension("part"), jar))
            .and_then(|()| fs::rename(path.with_extension("part"), &path))
            .map_err(|e| format!("Could not prepare the Loom mod: {e}"))?;
    }
    Ok(Some(path))
}

pub struct Feature {
    pub id: &'static str,
    pub name: &'static str,
    usual: bool,
}
pub struct Module {
    pub feature: Feature,
    pub text: &'static str,
    pub features: Vec<Feature>,
}
fn feature(v: &'static Value, usual: bool) -> Feature {
    Feature { id: v["id"].as_str().unwrap_or_default(), name: v["name"].as_str().unwrap_or_default(), usual }
}
/// Modules with the features one can switch. Details are set in the game.
pub fn modules() -> Vec<Module> {
    let list = |v: &'static Value| v.as_array().into_iter().flatten();
    let features = |m: &'static Value| list(&m["groups"]).flat_map(move |g| list(&g["options"])).map(|o| feature(o, o["on"] == true)).collect();
    list(&OPTIONS).filter(|m| m["id"] != "menu").map(|m| Module { feature: feature(m, true), text: m["text"].as_str().unwrap_or_default(), features: features(m) }).collect()
}

/// The settings file of the mod. Only what differs from the standard is in it.
#[derive(Clone, Default, Serialize, Deserialize, Debug, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub values: BTreeMap<String, f64>,
    /// Anchor x and y, then the distance from there.
    pub places: BTreeMap<String, [f32; 4]>,
    /// What only the mod uses, kept as it is.
    #[serde(flatten)]
    rest: BTreeMap<String, Value>,
}
fn shared() -> PathBuf {
    game::root().join("client.json")
}
fn own(folder: &str) -> PathBuf {
    game::pack_dir(folder).join("client.json")
}
/// The file a pack uses.
pub fn file(folder: &str) -> PathBuf {
    if own(folder).exists() { own(folder) } else { shared() }
}
pub fn has_own(folder: &str) -> bool {
    own(folder).exists()
}
/// Gives a pack its own settings, starting with the shared ones, or goes back to the shared ones.
pub fn set_own(folder: &str, yes: bool) -> Result<()> {
    if yes { Settings::load(&shared())?.save(&own(folder)) } else { fs::remove_file(own(folder)).map_err(|e| e.to_string()) }
}
impl Settings {
    /// A file that is there but cannot be read is an error, or the next change would wipe it.
    pub fn load(path: &Path) -> Result<Self> {
        match fs::read(path) {
            Ok(bytes) => serde_json::from_slice(&bytes).map_err(|e| format!("The client settings are damaged: {e}")),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Self::default()),
            Err(e) => Err(format!("Could not read the client settings: {e}")),
        }
    }
    pub fn save(&self, path: &Path) -> Result<()> {
        let part = path.with_extension("part");
        fs::write(&part, serde_json::to_vec_pretty(self).map_err(|e| e.to_string())?).and_then(|()| fs::rename(&part, path)).map_err(|e| format!("Could not save the settings: {e}"))
    }
    pub fn on(&self, f: &Feature) -> bool {
        self.values.get(f.id).map_or(f.usual, |v| *v != 0.0)
    }
    pub fn switch(&mut self, f: &Feature, on: bool) {
        if on == f.usual {
            self.values.remove(f.id)
        } else {
            self.values.insert(f.id.into(), f64::from(u8::from(on)))
        };
    }
}

/// Settings of another client that fit into Loom's modules, and the name of that client.
pub fn find(source: &Source) -> Option<(&'static str, Settings)> {
    let json = |p: PathBuf| fs::read(p).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok());
    let nrc = source.dir.join("NoRiskClient");
    if let Some(now) = json(nrc.join("profiles.json")).and_then(|v| v["current"].as_str().map(str::to_owned))
        && let Some(profile) = json(game::inside(&nrc.join("profiles"), &format!("{now}.json")).ok()?)
    {
        return Some(("NoRisk", norisk(&profile)));
    }
    let configs = source.shared.as_ref()?.join("labymod-neo/configs");
    let addon = |name: &str| json(configs.join(name).join("settings.json")).unwrap_or_default();
    configs.is_dir().then(|| ("LabyMod", labymod(&addon)))
}
/// Keeps a pack's imported settings: for everyone if there are none yet, else only for this pack.
pub fn keep(folder: &str, settings: &Settings) -> Result<()> {
    settings.save(&if shared().exists() { own(folder) } else { shared() })
}

fn norisk(profile: &Value) -> Settings {
    let mut s = Settings::default();
    let module = |name: &str| -> BTreeMap<String, Value> {
        let values = profile["modules"].as_array().into_iter().flatten().find(|m| m["name"] == name).and_then(|m| m["values"].as_array());
        values.into_iter().flatten().filter_map(|v| Some((v["name"].as_str()?.to_owned(), v["value"].clone()))).collect()
    };
    // Like the mod, mouse buttons count from 1000.
    let key = |v: &Value| Some(v["code"].as_f64()? + if v["type"] == "MOUSE" { 1000.0 } else { 0.0 });
    let flag = |v: &Value| v.as_bool().map(|b| f64::from(u8::from(b)));
    let mut take = |from: &BTreeMap<String, Value>, list: &[(&str, &str)]| {
        for (theirs, ours) in list {
            if let Some(v) = from.get(*theirs).and_then(|v| flag(v).or(v.as_f64()).or_else(|| key(v))) {
                s.values.insert((*ours).into(), v);
            }
        }
    };
    take(&module("Zoom"), &[("isEnabled", "zoom"), ("zoomKey", "zoom.key"), ("enableScrolling", "zoom.wheel"), ("zoomInDuration", "zoom.time")]);
    take(&module("FullBright"), &[("isEnabled", "bright")]);
    take(&module("NoFog"), &[("isEnabled", "fog"), ("disableTerrainFog", "fog.land"), ("disableWaterFog", "fog.water"), ("disableLavaFog", "fog.lava"), ("disablePowderSnow", "fog.snow")]);
    let fire = module("Low Fire");
    take(&fire, &[("isEnabled", "fire")]);
    take(&module("Keystrokes"), &[("isEnabled", "keys")]);
    take(&module("ArmorStatus"), &[("isEnabled", "armor")]);
    take(&module("Potion Status"), &[("isEnabled", "potions"), ("hideVanillaPotionStatus", "potions.vanilla")]);
    // Theirs moves the flames by that many blocks, one is already out of sight.
    if let Some(h) = fire.get("lowFireHeight").and_then(Value::as_f64) {
        s.values.insert("fire.height".into(), ((1.0 + h) * 100.0).clamp(0.0, 100.0));
    }
    for (theirs, ours) in [("Keystrokes", "keys"), ("ArmorStatus", "armor"), ("Potion Status", "potions")] {
        let m = module(theirs);
        if let Some(size) = m.get("hudScale").and_then(Value::as_f64) {
            s.values.insert(format!("{ours}.size"), (size * 100.0).clamp(50.0, 200.0));
        }
        if let Some(place) = m.get("anchorPosition").and_then(place) {
            s.places.insert(ours.into(), place);
        }
    }
    s
}
fn place(v: &Value) -> Option<[f32; 4]> {
    let (anchor, x, y) = (v["anchor"].as_str()?, v["relativX"].as_f64()? as f32, v["relativY"].as_f64()? as f32);
    let edge = |low: &str, high: &str| {
        if anchor.contains(low) {
            0.0
        } else if anchor.contains(high) {
            1.0
        } else {
            0.5
        }
    };
    let (ax, ay) = (edge("LEFT", "RIGHT"), edge("TOP", "BOTTOM"));
    Some([ax, ay, (x - ax) * 1920.0, (y - ay) * 1080.0])
}

fn labymod(addon: &dyn Fn(&str) -> Value) -> Settings {
    let mut s = Settings::default();
    for (theirs, ours) in [("fullbright", "bright"), ("lowfire", "fire"), ("keystrokes", "keys")] {
        if let Some(on) = addon(theirs)["enabled"].as_bool() {
            s.values.insert(ours.into(), f64::from(u8::from(on)));
        }
    }
    if let Some(size) = addon("lowfire")["fireSize"].as_f64() {
        s.values.insert("fire.height".into(), (size * 100.0).clamp(0.0, 100.0));
    }
    let zoom = &addon("labymod")["ingame"]["zoom"];
    if let Some(far) = zoom["zoomDistance"].as_f64() {
        s.values.insert("zoom.level".into(), far.clamp(1.5, 10.0));
    }
    if let Some(wheel) = zoom["scrollToZoom"].as_bool() {
        s.values.insert("zoom.wheel".into(), f64::from(u8::from(wheel)));
    }
    if let Some(time) = zoom["zoomTransition"]["zoomInDuration"].as_f64() {
        s.values.insert("zoom.time".into(), (time / 1000.0).clamp(0.0, 0.5));
    }
    // Letters only. Minecraft counts them from 4 for A.
    if let Some([c @ b'A'..=b'Z']) = zoom["zoomKey"].as_str().map(str::as_bytes) {
        s.values.insert("zoom.key".into(), f64::from(c - b'A' + 4));
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    /// Every setting the import writes has to exist in the mod.
    fn known(s: &Settings) {
        let text = OPTIONS.to_string();
        for id in s.values.keys().chain(s.places.keys()) {
            assert!(text.contains(&format!("\"id\":\"{id}\"")), "{id}");
        }
    }

    #[test]
    fn norisk_settings_become_modules() {
        let profile = json!({ "modules": [
            { "name": "Zoom", "values": [{ "name": "isEnabled", "value": true }, { "name": "zoomKey", "value": { "code": 6, "type": "KEYBOARD" } }, { "name": "enableScrolling", "value": false }] },
            { "name": "Low Fire", "values": [{ "name": "isEnabled", "value": true }, { "name": "lowFireHeight", "value": -3.0 }] },
            { "name": "Potion Status", "values": [{ "name": "isEnabled", "value": true }, { "name": "hudScale", "value": 1.5 }, { "name": "anchorPosition", "value": { "anchor": "TOP_RIGHT", "relativX": 0.99, "relativY": 0.025 } }] },
            { "name": "Made up", "values": [{ "name": "isEnabled", "value": true }] }] });
        let s = norisk(&profile);
        known(&s);
        assert_eq!((s.values["zoom.key"], s.values["zoom.wheel"], s.values["fire.height"], s.values["potions.size"]), (6.0, 0.0, 0.0, 150.0));
        let p = s.places["potions"];
        assert!(p[0] == 1.0 && p[1] == 0.0 && (p[2] + 19.2).abs() < 0.1 && (p[3] - 27.0).abs() < 0.1);
        assert!(!s.values.contains_key("keys"));
    }

    #[test]
    fn mouse_buttons_do_not_become_letters() {
        let profile = json!({ "modules": [{ "name": "Zoom", "values": [{ "name": "zoomKey", "value": { "code": 4, "type": "MOUSE" } }] }] });
        assert_eq!(norisk(&profile).values["zoom.key"], 1004.0);
    }

    #[test]
    fn labymod_settings_become_modules() {
        let s = labymod(&|name| match name {
            "lowfire" => json!({ "enabled": true, "fireSize": 0.05 }),
            "labymod" => json!({ "ingame": { "zoom": { "zoomKey": "C", "zoomDistance": 4.0, "scrollToZoom": false, "zoomTransition": { "zoomInDuration": 100 } } } }),
            _ => Value::Null,
        });
        known(&s);
        assert_eq!((s.values["fire"], s.values["fire.height"], s.values["zoom.key"], s.values["zoom.time"]), (1.0, 5.0, 6.0, 0.1));
    }

    #[test]
    fn a_pack_can_have_its_own_settings() {
        let folder = "own-settings";
        fs::create_dir_all(game::pack_dir(folder)).unwrap();
        let modules = modules();
        let fog = modules.iter().flat_map(|m| &m.features).find(|f| f.id == "fog").unwrap();
        set_own(folder, true).unwrap();
        let mut s = Settings::load(&file(folder)).unwrap();
        assert!(!s.on(fog));
        s.switch(fog, true);
        s.save(&file(folder)).unwrap();
        assert!(Settings::load(&own(folder)).unwrap().on(fog) && !Settings::load(&shared()).unwrap().on(fog));
        fs::write(own(folder), "{broken").unwrap();
        assert!(Settings::load(&own(folder)).is_err());
        set_own(folder, false).unwrap();
        assert_eq!(file(folder), shared());
    }

    #[test]
    fn patch_versions_get_the_mod_of_their_game() {
        let same = |a: &str, b: &str| jar(a).map(<[u8]>::as_ptr) == jar(b).map(<[u8]>::as_ptr);
        assert!(same("26.4", "26.4.1") && !supports("26.2") && !supports("26.40"));
    }
}
