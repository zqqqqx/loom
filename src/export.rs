//! Writes a pack as `.mrpack`, the format every other launcher can open.
use crate::{
    game,
    import::ALLOWED,
    modrinth::Kind,
    net::Result,
    packs::{PackFile, Take, find_file},
};
use serde_json::{Value, json};
use sha2::{Digest, Sha512};
use std::{
    fs,
    io::{Seek, Write},
    path::Path,
};
use zip::{ZipWriter, write::SimpleFileOptions};

/// What ended up in the file.
#[derive(Default, Debug, PartialEq)]
pub struct Shared {
    /// Files that the other launcher downloads from Modrinth.
    pub linked: usize,
    /// Files packed inside because Modrinth does not have them.
    pub packed: usize,
    /// Settings that may contain a login, other players or paths of this PC.
    pub private: Vec<String>,
    pub size: u64,
}

/// Eight, four, four, four and twelve hex digits: the id of a player.
fn has_player_id(text: &str) -> bool {
    let b = text.as_bytes();
    b.windows(36).any(|w| w.iter().enumerate().all(|(i, c)| if matches!(i, 8 | 13 | 18 | 23) { *c == b'-' } else { c.is_ascii_hexdigit() }))
}
/// Mods keep logins, other players and paths in their settings, some even programs. Better leave out one file too many.
fn is_private(name: &str, bytes: &[u8], home: &str) -> bool {
    const SETTINGS: [&str; 10] = [".json", ".json5", ".toml", ".properties", ".cfg", ".conf", ".txt", ".yml", ".yaml", ".ini"];
    const WORDS: [&str; 9] = ["token", "password", "passwd", "secret", "apikey", "api_key", "api-key", "cookie", "credential"];
    let text = String::from_utf8_lossy(bytes).to_lowercase();
    let (name, home) = (name.to_lowercase(), home.to_lowercase().replace('\\', "/"));
    !SETTINGS.iter().any(|e| name.ends_with(e))
        || name.contains("cache")
        || WORDS.iter().any(|w| text.contains(w) || name.contains(w))
        || has_player_id(&text)
        || (!home.is_empty() && text.replace("\\\\", "/").replace('\\', "/").contains(&home))
}
/// The address of the last server is nobody's business.
fn public_options(text: &str) -> String {
    text.lines().filter(|l| !l.starts_with("lastServer:")).flat_map(|l| [l, "\n"]).collect()
}

struct Writer<W: Write + Seek>(ZipWriter<W>);
impl<W: Write + Seek> Writer<W> {
    fn add(&mut self, name: &str, bytes: &[u8]) -> Result<()> {
        // Archives and pictures do not get any smaller.
        let packed = [".jar", ".zip", ".png", ".disabled"].iter().any(|e| name.ends_with(e));
        let method = if packed { zip::CompressionMethod::Stored } else { zip::CompressionMethod::Deflated };
        self.0.start_file(name, SimpleFileOptions::default().compression_method(method)).map_err(|e| e.to_string())?;
        self.0.write_all(bytes).map_err(|e| e.to_string())
    }
    /// Adds a folder. `check` decides for every file.
    fn add_folder(&mut self, dir: &Path, name: &str, check: &mut dyn FnMut(&str, &[u8]) -> bool) -> Result<()> {
        let mut entries: Vec<_> = fs::read_dir(dir).into_iter().flatten().flatten().collect();
        entries.sort_by_key(fs::DirEntry::file_name);
        for e in entries {
            let (path, inner) = (e.path(), format!("{name}/{}", e.file_name().to_string_lossy()));
            let kind = e.file_type().map_err(|e| e.to_string())?;
            if kind.is_dir() {
                self.add_folder(&path, &inner, check)?;
            } else if kind.is_file() {
                let bytes = fs::read(&path).map_err(|e| format!("Could not read {inner}: {e}"))?;
                if check(&inner, &bytes) {
                    self.add(&inner, &bytes)?;
                }
            }
        }
        Ok(())
    }
}

pub fn mrpack(folder: &str, pack: &PackFile, take: Take, loader: &str, to: &Path) -> Result<Shared> {
    let part = to.with_extension("part");
    let result = write(&game::pack_dir(folder), pack, take, loader, &part).and_then(|mut shared| {
        fs::rename(&part, to).map_err(|e| format!("Could not save the file: {e}"))?;
        shared.size = fs::metadata(to).map_or(0, |m| m.len());
        Ok(shared)
    });
    if result.is_err() {
        let _ = fs::remove_file(&part);
    }
    result
}

fn write(dir: &Path, pack: &PackFile, take: Take, loader: &str, to: &Path) -> Result<Shared> {
    let file = fs::File::create(to).map_err(|e| format!("Could not save the file: {e}"))?;
    let (mut zip, mut shared, mut files) = (Writer(ZipWriter::new(file)), Shared::default(), Vec::new());
    for i in pack.items.iter().filter(|i| i.kind == Kind::Mod || take.packs) {
        let path = find_file(dir, i).ok_or(format!("The file of {} is missing", i.title))?;
        let bytes = fs::read(&path).map_err(|e| format!("Could not read {}: {e}", i.file))?;
        // Other launchers understand the ending too.
        let name = format!("{}/{}{}", i.kind.folder(), i.file, if i.on { "" } else { ".disabled" });
        if ALLOWED.iter().any(|a| i.url.starts_with(a)) {
            let sha512: String = Sha512::digest(&bytes).iter().map(|b| format!("{b:02x}")).collect();
            files.push(json!({ "path": name, "hashes": { "sha1": i.sha1, "sha512": sha512 }, "downloads": [i.url], "fileSize": bytes.len() }));
            shared.linked += 1;
        } else {
            zip.add(&format!("overrides/{name}"), &bytes)?;
            shared.packed += 1;
        }
    }
    if take.packs {
        // Unpacked resource packs and settings of shaders are not in the list.
        for kind in [Kind::ResourcePack, Kind::Shader] {
            let known = |name: &str| pack.items.iter().any(|i| i.kind == kind && name.rsplit('/').next().is_some_and(|n| n.trim_end_matches(".disabled") == i.file));
            zip.add_folder(&dir.join(kind.folder()), &format!("overrides/{}", kind.folder()), &mut |name, _| !known(name))?;
        }
    }
    if take.settings
        && let Ok(text) = fs::read_to_string(dir.join("options.txt"))
    {
        zip.add("overrides/options.txt", public_options(&text).as_bytes())?;
    }
    if take.mod_settings {
        let home = std::env::var("USERPROFILE").unwrap_or_default();
        zip.add_folder(&dir.join("config"), "overrides/config", &mut |name, bytes| {
            let private = is_private(name, bytes, &home);
            if private {
                shared.private.push(name.trim_start_matches("overrides/config/").to_owned());
            }
            !private
        })?;
    }
    if take.servers
        && let Ok(bytes) = fs::read(dir.join("servers.dat"))
    {
        zip.add("overrides/servers.dat", &bytes)?;
    }
    let index: Value = json!({
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": "1.0.0",
        "name": pack.title,
        "files": files,
        "dependencies": { "minecraft": pack.version, "fabric-loader": loader },
    });
    zip.add("modrinth.index.json", &serde_json::to_vec_pretty(&index).map_err(|e| e.to_string())?)?;
    zip.0.finish().map_err(|e| format!("Could not save the file: {e}"))?;
    Ok(shared)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::packs::Item;
    use sha1::Sha1;

    /// All of these were once found in a real pack.
    #[test]
    fn settings_with_private_data_are_recognised() {
        let home = r"C:\Users\Someone";
        let private = |name: &str, text: &str| is_private(name, text.as_bytes(), home);
        assert!(private("flashback.json", r#"{"path":"C:\\Users\\Someone\\Videos"}"#));
        assert!(private("a.toml", "path = 'c:/users/someone/x'"));
        assert!(private("voicechat/player-volumes.properties", "07b14d04-6a73-44bc-adbb-3c0123456789=0.5"));
        assert!(private("voicechat/username-cache.json", "{}"));
        assert!(private("one-click-join", "play.example.net") && private("native/Helper.exe", "MZ"));
        assert!(!private("sodium-options.json", r#"{"quality":"high"}"#) && !private("iris.properties", "shaderPack=a.zip"));
    }

    #[test]
    fn a_shared_pack_can_be_opened_again_and_holds_nothing_private() {
        let folder = "share-test";
        let dir = game::pack_dir(folder);
        let texts = [
            ("mods/online.jar", "a"),
            ("mods/own.jar.disabled", "b"),
            ("options.txt", "fov:1\nlastServer:my.server\n"),
            ("config/mod/a.json", "{}"),
            ("config/music.json", r#"{"refreshToken":"abc"}"#),
            ("servers.dat", "s"),
            ("shaderpacks/s.zip.txt", "x=1"),
            ("saves/w/level.dat", "w"),
        ];
        for (name, text) in texts {
            fs::create_dir_all(dir.join(name).parent().unwrap()).unwrap();
            fs::write(dir.join(name), text).unwrap();
        }
        let sha1 = |t: &str| Sha1::digest(t).iter().map(|b| format!("{b:02x}")).collect::<String>();
        let online = Item { file: "online.jar".into(), on: true, sha1: sha1("a"), url: "https://cdn.modrinth.com/online.jar".into(), ..Item::default() };
        let own = Item { file: "own.jar".into(), sha1: sha1("b"), ..Item::default() };
        let pack = PackFile { title: "Mine".into(), version: "26.4.1".into(), items: vec![online, own], ..PackFile::default() };
        let to = std::env::temp_dir().join(format!("loom-{}-share.mrpack", std::process::id()));
        let take = Take { settings: true, mod_settings: true, packs: true, servers: false, worlds: false, client: false };
        let shared = mrpack(folder, &pack, take, "0.20.1", &to).unwrap();
        assert_eq!((shared.linked, shared.packed, shared.private), (1, 1, vec!["music.json".to_owned()]));

        let back = crate::import::mrpack(&to).unwrap();
        assert_eq!((back.title.as_str(), back.version.as_str()), ("Mine", "26.4.1"));
        assert_eq!((back.items.len(), back.items[0].file.as_str(), back.items[0].on), (1, "online.jar", true));
        assert_eq!(fs::read_to_string(back.dir.join("options.txt")).unwrap(), "fov:1\n");
        let there = |f: &str| back.dir.join(f).exists();
        assert!(there("mods/own.jar.disabled") && there("config/mod/a.json") && there("shaderpacks/s.zip.txt"));
        assert!(!there("config/music.json") && !there("servers.dat") && !there("saves"));
    }
}
