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

/// Mods that do the same as one of Loom's features. The mod reads the same list and steps back while they are there.
static REPLACED: LazyLock<Value> = LazyLock::new(|| serde_json::from_str(include_str!("../client/src/main/resources/replaced.json")).expect("checked by a test"));

/// Which of a pack's mods Loom can replace, by their place in the list.
pub fn replaced(items: &[crate::packs::Item]) -> Vec<(usize, &'static str)> {
    let known = |file: &str| REPLACED.as_array().into_iter().flatten().find(|r| file.to_lowercase().starts_with(r["file"].as_str().unwrap_or("?"))).and_then(|r| r["name"].as_str());
    items.iter().enumerate().filter(|(_, i)| i.on && i.kind == crate::modrinth::Kind::Mod).filter_map(|(at, i)| Some((at, known(&i.file)?))).collect()
}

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
    let features = |m: &'static Value| list(&m["options"]).map(|o| feature(o, o["on"] == true)).collect();
    list(&OPTIONS).filter(|m| m["id"] != "menu").map(|m| Module { feature: feature(m, true), text: m["text"].as_str().unwrap_or_default(), features: features(m) }).collect()
}

/// The settings file of the mod. Only what differs from the standard is in it.
#[derive(Clone, Default, Serialize, Deserialize, Debug, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub values: BTreeMap<String, f64>,
    /// Anchor x and y, then the distance from there.
    pub places: BTreeMap<String, [f32; 4]>,
    /// What the player typed, like words to look for.
    pub texts: BTreeMap<String, String>,
    /// What only the mod uses, kept as it is.
    #[serde(flatten)]
    rest: BTreeMap<String, Value>,
}
pub fn shared() -> PathBuf {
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
        let text = serde_json::to_vec_pretty(self).map_err(|e| e.to_string())?;
        // At the very first start Loom has no folder yet.
        fs::create_dir_all(path.parent().unwrap_or(path)).and_then(|()| fs::write(&part, text)).and_then(|()| fs::rename(&part, path)).map_err(|e| format!("Could not save the settings: {e}"))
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
    /// Sets looks, switches and places like the setup says. Keys, chat and comfort stay, the same as in the mod.
    pub fn start_from(&mut self, setup: &Value) {
        for m in list(&OPTIONS) {
            let module = m["id"].as_str().unwrap_or_default();
            if module != "menu" {
                self.values.remove(module);
            }
            for o in list(&m["options"]) {
                self.reset(o, module);
            }
        }
        for (id, v) in setup["values"].as_object().into_iter().flatten() {
            self.values.insert(id.clone(), v.as_f64().unwrap_or_default());
        }
        self.places = serde_json::from_value(setup["places"].clone()).unwrap_or_default();
    }
    fn reset(&mut self, option: &Value, module: &str) {
        let id = option["id"].as_str().unwrap_or_default();
        let kept = matches!(option["type"].as_str(), Some("key" | "text" | "items" | "macro" | "button" | "many"));
        if !kept && (!matches!(module, "chat" | "tools") || id == "points") && !id.starts_with("menu") {
            self.values.remove(id);
        }
        for o in list(&option["options"]) {
            self.reset(o, module);
        }
    }
}

/// Ready-made looks, the same as in the game. Each says what differs from the standard.
pub static SETUPS: LazyLock<Value> = LazyLock::new(|| serde_json::from_str(include_str!("../client/src/main/resources/setups.json")).expect("checked by a test"));
pub fn list(v: &Value) -> impl DoubleEndedIterator<Item = &Value> {
    v.as_array().into_iter().flatten()
}
/// Where setups the player saved are kept, for all packs.
pub fn setups_file() -> PathBuf {
    game::root().join("setups.json")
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
    take(&module("Pack Tweaks"), &[("hidePumpkinOverlay", "fog.pumpkin")]);
    take(&module("NameTags"), &[("f5", "tag")]);
    take(&module("Drop Stack"), &[("isEnabled", "drop"), ("dropKey", "drop.key")]);
    take(&module("Inventory"), &[("lockSlots", "lock"), ("lockSlotKey", "lock.key")]);
    take(&module("Waypoints"), &[("isEnabled", "points"), ("createWaypointKey", "points.key"), ("deathpoints", "points.death")]);
    take(&module("Shulker Preview"), &[("isEnabled", "shulker")]);
    take(&module("Saturation"), &[("isEnabled", "food"), ("showSaturation", "food.line"), ("showHungerRestored", "food.held"), ("showTooltipInfo", "food.values")]);
    take(&module("Auto Reconnect"), &[("isEnabled", "again")]);
    take(&module("Screenshot"), &[("isEnabled", "shots"), ("copyToClipboard", "shots.copy")]);
    take(&module("Scoreboard"), &[("isEnabled", "board"), ("hideScoreboard", "board.off")]);
    take(&module("AutoText"), &[("isEnabled", "texts")]);
    take(&module("FreeLook"), &[("isEnabled", "freelook"), ("key", "freelook.key"), ("toggleFreelook", "freelook.mode")]);
    take(&module("Custom Crosshair"), &[("isEnabled", "crosshair"), ("outline", "crosshair.outline")]);
    take(&module("Hitbox"), &[("isEnabled", "hitbox")]);
    take(&module("HitColor"), &[("isEnabled", "hit")]);
    take(&module("Reach Display"), &[("isEnabled", "reach")]);
    take(&module("Combo Counter"), &[("isEnabled", "combo")]);
    take(&module("Wavey Capes"), &[("isEnabled", "cape")]);
    take(&module("Tiers"), &[("isEnabled", "tiers")]);
    take(&module("Block Outlines"), &[("isEnabled", "outline"), ("width", "outline.width")]);
    take(&module("Time Changer"), &[("isEnabled", "time")]);
    let chat = module("Chat");
    if chat.get("isEnabled").is_some_and(|v| v == true) {
        take(&chat, &[("chatHeads", "heads"), ("chatSearch", "chatsearch")]);
    }
    let fire = module("Low Fire");
    take(&fire, &[("isEnabled", "fire")]);
    take(&module("Keystrokes"), &[("isEnabled", "keys")]);
    take(&module("ArmorStatus"), &[("isEnabled", "armor")]);
    take(&module("Potion Status"), &[("isEnabled", "potions"), ("hideVanillaPotionStatus", "potions.vanilla")]);
    if let Some(shown) = module("Scoreboard").get("showNumbers").and_then(Value::as_bool) {
        s.values.insert("board.numbers".into(), f64::from(u8::from(!shown)));
    }
    if let Some(ticks) = module("Time Changer").get("time").and_then(Value::as_f64) {
        s.values.insert("time.hour".into(), ((ticks / 1000.0 + 6.0) % 24.0 * 2.0).round() / 2.0);
    }
    if module("Shulker Preview").get("alwaysPreview").is_some_and(|v| v == false) {
        s.values.insert("shulker.show".into(), 1.0);
    }
    // One key each, and only texts that work everywhere.
    let keybinds = module("AutoText").get("keybinds").and_then(Value::as_array).cloned().unwrap_or_default();
    for (i, k) in keybinds.iter().filter(|k| k["keys"].as_array().is_some_and(|keys| keys.len() == 1) && k["isEnabled"] != false).take(6).enumerate() {
        if let (Some(code), Some(text)) = (key(&k["keys"][0]), k["text"].as_str()) {
            s.values.insert(format!("texts.{}", i + 1), code);
            s.texts.insert(format!("texts.{}", i + 1), text.into());
        }
    }
    // Theirs moves the flames by that many blocks, one is already out of sight.
    if let Some(h) = fire.get("lowFireHeight").and_then(Value::as_f64) {
        s.values.insert("fire.height".into(), ((1.0 + h) * 100.0).clamp(0.0, 100.0));
    }
    for (theirs, ours) in [("Keystrokes", "keys"), ("ArmorStatus", "armor"), ("Potion Status", "potions"), ("Scoreboard", "board"), ("Reach Display", "reach"), ("Combo Counter", "combo")] {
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
        for id in s.values.keys().chain(s.places.keys()).chain(s.texts.keys()) {
            assert!(text.contains(&format!("\"id\":\"{id}\"")), "{id}");
        }
    }

    #[test]
    fn norisk_settings_become_modules() {
        let profile = json!({ "modules": [
            { "name": "Zoom", "values": [{ "name": "isEnabled", "value": true }, { "name": "zoomKey", "value": { "code": 6, "type": "KEYBOARD" } }, { "name": "enableScrolling", "value": false }] },
            { "name": "Low Fire", "values": [{ "name": "isEnabled", "value": true }, { "name": "lowFireHeight", "value": -3.0 }] },
            { "name": "Potion Status", "values": [{ "name": "isEnabled", "value": true }, { "name": "hudScale", "value": 1.5 }, { "name": "anchorPosition", "value": { "anchor": "TOP_RIGHT", "relativX": 0.99, "relativY": 0.025 } }] },
            { "name": "AutoText", "values": [{ "name": "isEnabled", "value": true }, { "name": "keybinds", "value": [
                { "text": "/home", "keys": [{ "code": 10, "type": "KEYBOARD" }], "isEnabled": true }, { "text": "two keys", "keys": [{ "code": 1 }, { "code": 2 }] }] }] },
            { "name": "Scoreboard", "values": [{ "name": "isEnabled", "value": true }, { "name": "showNumbers", "value": false }] },
            { "name": "Shulker Preview", "values": [{ "name": "isEnabled", "value": true }, { "name": "alwaysPreview", "value": false }] },
            { "name": "Time Changer", "values": [{ "name": "isEnabled", "value": true }, { "name": "time", "value": 20000.0 }] },
            { "name": "Drop Stack", "values": [{ "name": "isEnabled", "value": true }, { "name": "dropKey", "value": { "code": 0, "type": "KEYBOARD" } }] },
            { "name": "Made up", "values": [{ "name": "isEnabled", "value": true }] }] });
        let s = norisk(&profile);
        known(&s);
        assert_eq!((s.values["zoom.key"], s.values["zoom.wheel"], s.values["fire.height"], s.values["potions.size"]), (6.0, 0.0, 0.0, 150.0));
        assert_eq!((s.values["texts.1"], s.texts["texts.1"].as_str(), s.texts.len()), (10.0, "/home", 1));
        assert_eq!((s.values["board.numbers"], s.values["shulker.show"], s.values["drop.key"], s.values["time.hour"]), (1.0, 1.0, 0.0, 2.0));
        let p = s.places["potions"];
        assert!(p[0] == 1.0 && p[1] == 0.0 && (p[2] + 19.2).abs() < 0.1 && (p[3] - 27.0).abs() < 0.1);
        assert!(!s.values.contains_key("keys"));
    }

    #[test]
    fn replaced_mods_belong_to_a_feature() {
        for r in REPLACED.as_array().unwrap() {
            assert!(modules().iter().flat_map(|m| &m.features).any(|f| r["option"] == f.id), "{r}");
        }
        let item = |file: &str, on: bool| crate::packs::Item { kind: crate::modrinth::Kind::Mod, file: file.into(), on, ..Default::default() };
        let pack = [item("sodium.jar", true), item("AppleSkin-fabric-3.jar", true), item("zoomify-2.jar", false)];
        assert_eq!(replaced(&pack), [(1, "AppleSkin")]);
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
    fn the_first_settings_make_their_folder() {
        let root = std::env::temp_dir().join(format!("loom-first-{}", std::process::id()));
        let path = root.join("Loom/client.json");
        Settings::default().save(&path).unwrap();
        assert!(path.exists());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn a_setup_leaves_keys_and_chat_alone() {
        let mut s: Settings = serde_json::from_value(json!({ "values": { "zoom": 0.0, "zoom.level": 6.0, "points": 1.0 }, "texts": { "words.list": "mace" }, "later": 1 })).unwrap();
        s.values.extend([("words".into(), 1.0), ("zoom.key".into(), 7.0)]);
        s.start_from(list(&SETUPS).find(|s| s["name"] == "PvP").unwrap());
        assert_eq!((s.values.get("zoom"), s.values.get("zoom.level"), s.values.get("points"), s.values["keys"]), (None, None, None, 1.0));
        assert!(s.values["words"] == 1.0 && s.values["zoom.key"] == 7.0 && s.places.contains_key("keys"));
        assert!(s.texts["words.list"] == "mace" && serde_json::to_value(&s).unwrap()["later"] == 1);
        for s in list(&SETUPS) {
            known(&serde_json::from_value(json!({ "values": s["values"], "places": s["places"] })).unwrap());
        }
    }

    #[test]
    fn patch_versions_get_the_mod_of_their_game() {
        let same = |a: &str, b: &str| jar(a).map(<[u8]>::as_ptr) == jar(b).map(<[u8]>::as_ptr);
        assert!(same("26.4", "26.4.1") && !supports("26.2") && !supports("26.40"));
    }
}
