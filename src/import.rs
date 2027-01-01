//! Packs of other launchers and `.mrpack` files. Everything here only reads.
use crate::{
    game,
    modrinth::Kind,
    net::Result,
    packs::{Item, Source},
};
use rusqlite::{Connection, OpenFlags, Row};
use serde_json::Value;
use std::{
    fs,
    io::Read,
    path::{Path, PathBuf},
    sync::atomic::{AtomicUsize, Ordering},
};

fn roaming() -> Option<PathBuf> {
    // The real folder even if a test moved APPDATA for Loom itself.
    std::env::var_os("LOOM_IMPORT_FROM").or_else(|| std::env::var_os("APPDATA")).map(PathBuf::from)
}
fn open(path: &Path) -> Option<Connection> {
    path.exists().then(|| Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX).ok())?
}
fn rows<T>(db: &Connection, sql: &str, key: &str, read: impl Fn(&Row) -> rusqlite::Result<T>) -> Vec<T> {
    let run = || -> rusqlite::Result<Vec<T>> { db.prepare(sql)?.query_map([key], |r| read(r))?.collect() };
    run().unwrap_or_default()
}

/// Profiles the player made in the NoRisk launcher. NoRisk's own standard profiles are left out.
fn norisk(roaming: &Path) -> Vec<Source> {
    let base = roaming.join("norisk/NoRiskClientV3");
    let Some(db) = open(&base.join("meta/app.db")) else { return Vec::new() };
    let profiles = rows(&db, "select id, name, path, game_version from profiles where loader = ?1 and is_standard_version = 0", "fabric", |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, String>(3)?))
    });
    let item = |r: &Row| -> rusqlite::Result<Item> {
        let source: Value = serde_json::from_str(&r.get::<_, String>(0)?).unwrap_or_default();
        let get = |k: &str| source[k].as_str().unwrap_or_default().to_owned();
        let (file, project, version_id) = (get("file_name"), get("project_id"), get("version_id"));
        Ok(Item { kind: Kind::Mod, file, project, version_id, on: r.get(1)?, title: r.get::<_, Option<String>>(2)?.unwrap_or_default(), ..Item::default() })
    };
    let make = |(id, title, path, version): (String, String, String, String)| {
        let items = rows(&db, "select source, enabled, display_name from profile_mods where profile_id = ?1 and source_type = 'modrinth' order by ordinal", &id, item);
        Source { title, origin: "NoRisk".into(), version, dir: base.join("data/profiles").join(path), shared: None, items }
    };
    profiles.into_iter().map(make).collect()
}

/// Instances of the Modrinth App. Their files are recognised by what is in the folder.
fn modrinth_app(roaming: &Path) -> Vec<Source> {
    let base = roaming.join("ModrinthApp");
    let Some(db) = open(&base.join("app.db")) else { return Vec::new() };
    let read = |r: &Row| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?));
    let mut list = rows(&db, "select i.path, i.name, s.game_version from instances i join instance_content_sets s on s.id = i.applied_content_set_id where s.loader = ?1", "fabric", read);
    if list.is_empty() {
        // The app before summer 2026.
        list = rows(&db, "select path, name, game_version from profiles where mod_loader = ?1", "fabric", read);
    }
    let folder = |path: &str| base.join("profiles").join(path);
    list.into_iter()
        .filter(|(path, ..)| folder(path).is_dir())
        .map(|(path, title, version)| Source { title, origin: "Modrinth App".into(), version, dir: folder(&path), ..Source::default() })
        .collect()
}

fn json(path: &Path) -> Value {
    fs::read(path).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()
}

/// Packs of the LabyMod launcher. Mods belong to a pack, but settings, servers and worlds usually come from `.minecraft`.
/// LabyMod's own addons only run in LabyMod and stay there.
fn labymod(roaming: &Path) -> Vec<Source> {
    let (base, minecraft) = (roaming.join("LabyMod"), roaming.join(".minecraft"));
    let get = |v: &Value| v.as_str().unwrap_or_default().to_owned();
    let list = json(&base.join("instances.json"));
    let Some(list) = list["instances"].as_array() else {
        // LabyMod before summer 2026.
        let old = minecraft.join("labymod-neo/modpacks");
        let packs = json(&old.join("modpacks.json"));
        let fabric = packs["packs"].as_object().into_iter().flatten().filter(|(_, p)| p["modLoader"] == "fabric");
        return fabric
            .map(|(key, p)| {
                let version = get(&p["version"]);
                labymod_pack(get(&p["name"]), version.clone(), old.join(key).join("fabric").join(version), minecraft.clone())
            })
            .collect();
    };
    let make = |i: &Value| {
        let part = |uid: &str| i["components"].as_array()?.iter().find(|c| c["uid"] == uid);
        if part("net.fabricmc.fabric-loader").is_none() && i["labyModLoader"] != "fabric" {
            return None;
        }
        let dir = base.join("instances").join(get(&i["uid"]));
        let shared = if i["separateGameDirectory"] == true { i["gameDirectory"].as_str().map(PathBuf::from).filter(|d| d.is_dir()).unwrap_or_else(|| dir.join("game")) } else { minecraft.clone() };
        Some(labymod_pack(get(&i["name"]), get(&part("net.minecraft")?["version"]), dir, shared))
    };
    list.iter().filter_map(make).collect()
}
fn labymod_pack(title: String, version: String, dir: PathBuf, shared: PathBuf) -> Source {
    Source { title, origin: "LabyMod".into(), version, dir, shared: Some(shared), items: Vec::new() }
}

/// The packs of every launcher Loom knows.
pub fn launchers() -> Vec<Source> {
    let Some(roaming) = roaming() else { return Vec::new() };
    [norisk(&roaming), modrinth_app(&roaming), labymod(&roaming)].concat()
}

pub const ALLOWED: [&str; 4] = ["https://cdn.modrinth.com/", "https://github.com/", "https://raw.githubusercontent.com/", "https://gitlab.com/"];

/// Reads a `.mrpack`. Its extra files are unpacked to a temporary folder that acts as the game folder.
pub fn mrpack(path: &Path) -> Result<Source> {
    let broken = |e: &dyn std::fmt::Display| format!("This is not a readable modpack: {e}");
    let mut zip = zip::ZipArchive::new(fs::File::open(path).map_err(|e| broken(&e))?).map_err(|e| broken(&e))?;
    let mut text = String::new();
    zip.by_name("modrinth.index.json").map_err(|e| broken(&e))?.read_to_string(&mut text).map_err(|e| broken(&e))?;
    let index: Value = serde_json::from_str(&text).map_err(|e| broken(&e))?;
    let version = index["dependencies"]["minecraft"].as_str().ok_or("The modpack names no Minecraft version")?.to_owned();
    if index["dependencies"]["fabric-loader"].is_null() {
        return Err("Loom only supports Fabric, and this modpack needs another loader.".into());
    }
    // Two files opened in the same second must not share a folder.
    static COUNT: AtomicUsize = AtomicUsize::new(0);
    let dir = game::root().join("import").join(format!("{}-{}", crate::logs::stamp(), COUNT.fetch_add(1, Ordering::Relaxed)));
    fs::create_dir_all(&dir).map_err(|e| broken(&e))?;
    for layer in ["overrides/", "client-overrides/"] {
        for i in 0..zip.len() {
            let mut entry = zip.by_index(i).map_err(|e| broken(&e))?;
            let full = entry.name().map_err(|e| broken(&e))?.into_owned();
            let Some(name) = full.strip_prefix(layer).filter(|n| !n.is_empty() && !n.ends_with('/')).map(str::to_owned) else { continue };
            let to = game::inside(&dir, &name)?;
            fs::create_dir_all(to.parent().unwrap_or(&dir)).and_then(|()| fs::File::create(to)).and_then(|mut f| std::io::copy(&mut entry, &mut f)).map_err(|e| broken(&e))?;
        }
    }
    let mut items = Vec::new();
    for f in index["files"].as_array().into_iter().flatten().filter(|f| f["env"]["client"] != "unsupported") {
        let path = f["path"].as_str().ok_or("A file in the modpack has no name")?;
        game::inside(&dir, path)?;
        let (folder, name) = path.split_once('/').unwrap_or(("", path));
        let Some(kind) = Kind::ALL.into_iter().find(|k| k.folder() == folder).filter(|_| !name.contains('/')) else { continue };
        let url = f["downloads"].as_array().into_iter().flatten().filter_map(Value::as_str).find(|u| ALLOWED.iter().any(|a| u.starts_with(a)));
        let url = url.ok_or(format!("{name} would come from a server that is not allowed"))?;
        let plain = name.strip_suffix(".disabled").unwrap_or(name);
        items.push(Item {
            kind,
            file: plain.into(),
            on: plain == name,
            title: plain.into(),
            sha1: f["hashes"]["sha1"].as_str().unwrap_or_default().into(),
            size: f["fileSize"].as_u64().unwrap_or(0),
            url: url.into(),
            ..Item::default()
        });
    }
    Ok(Source { title: index["name"].as_str().unwrap_or("Modpack").into(), origin: "File".into(), version, dir, shared: None, items })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn pack(index: &str, extra: &str) -> PathBuf {
        let path = std::env::temp_dir().join(format!("loom-{}-{}.mrpack", std::process::id(), extra.replace(['/', '.'], "_")));
        let mut zip = zip::ZipWriter::new(fs::File::create(&path).unwrap());
        for (name, text) in [("modrinth.index.json", index), (extra, "x")] {
            zip.start_file(name, zip::write::SimpleFileOptions::default()).unwrap();
            zip.write_all(text.as_bytes()).unwrap();
        }
        zip.finish().unwrap();
        path
    }

    /// An empty APPDATA with these files.
    fn appdata(name: &str, files: &[(&str, &str)]) -> PathBuf {
        let root = std::env::temp_dir().join(format!("loom-{}-{name}", std::process::id()));
        for (file, text) in files {
            fs::create_dir_all(root.join(file).parent().unwrap()).unwrap();
            fs::write(root.join(file), text).unwrap();
        }
        root
    }

    /// The version used to be read from a table where the app no longer keeps it, so no pack was found.
    #[test]
    fn modrinth_app_packs_of_both_layouts_are_found() {
        let new = "create table instances (id, path, applied_content_set_id, name); create table instance_content_sets (id, instance_id, game_version, loader);
            insert into instances values ('1', 'a', 's1', 'Mine'), ('2', 'b', 's2', 'Other loader');
            insert into instance_content_sets values ('s1', '1', '1.21.4', 'fabric'), ('s0', '1', '1.21.1', 'fabric'), ('s2', '2', '1.20.1', 'forge');";
        let old = "create table profiles (path, name, game_version, mod_loader); insert into profiles values ('a', 'Mine', '1.21.4', 'fabric');";
        for (name, sql) in [("new", new), ("old", old)] {
            let root = appdata(name, &[("ModrinthApp/profiles/a/options.txt", ""), ("ModrinthApp/profiles/b/options.txt", "")]);
            Connection::open(root.join("ModrinthApp/app.db")).unwrap().execute_batch(sql).unwrap();
            let found = modrinth_app(&root);
            assert_eq!(found.iter().map(|s| (s.title.as_str(), s.version.as_str())).collect::<Vec<_>>(), [("Mine", "1.21.4")]);
            fs::remove_dir_all(root).unwrap();
        }
    }

    #[test]
    fn labymod_packs_of_both_layouts_are_found() {
        let new = r#"{"instances":[
            {"uid":"u1","name":"Default","components":[{"uid":"net.minecraft","version":"1.21.10"}]},
            {"uid":"u2","name":"Mine","components":[{"uid":"net.minecraft","version":"1.21.11"},{"uid":"net.fabricmc.fabric-loader","version":"latest"}],"separateGameDirectory":false},
            {"uid":"u3","name":"Own folder","labyModLoader":"fabric","components":[{"uid":"net.minecraft","version":"26.2"}],"separateGameDirectory":true,"gameDirectory":"Q:/gone"},
            {"uid":"u4","name":"Old","labyModLoader":"forge","components":[{"uid":"net.minecraft","version":"1.8.9"}]}]}"#;
        let root = appdata("laby", &[("LabyMod/instances.json", new)]);
        let found = labymod(&root);
        assert_eq!(found.iter().map(|s| (s.title.as_str(), s.version.as_str())).collect::<Vec<_>>(), [("Mine", "1.21.11"), ("Own folder", "26.2")]);
        assert_eq!(found[0].shared, Some(root.join(".minecraft")));
        assert_eq!(found[1].shared, Some(root.join("LabyMod/instances/u3/game")));
        let old = r#"{"packs":{"dev":{"name":"Dev","version":"1.21.11","modLoader":"fabric"},"x":{"name":"X","version":"1.8.9","modLoader":"forge"}}}"#;
        let root = appdata("laby-old", &[(".minecraft/labymod-neo/modpacks/modpacks.json", old)]);
        assert_eq!(labymod(&root).iter().map(|s| s.title.as_str()).collect::<Vec<_>>(), ["Dev"]);
        assert!(labymod(&root)[0].dir.ends_with("dev/fabric/1.21.11"));
    }

    #[test]
    fn a_modpack_cannot_write_outside_or_download_from_anywhere() {
        let index = |path: &str, url: &str| {
            format!(r#"{{"name":"n","dependencies":{{"minecraft":"26.3","fabric-loader":"0.20.1"}},"files":[{{"path":"{path}","hashes":{{"sha1":"a"}},"fileSize":1,"downloads":["{url}"]}}]}}"#)
        };
        let good = "https://cdn.modrinth.com/a.jar";
        assert!(mrpack(&pack(&index("mods/a.jar", good), "overrides/../../evil.txt")).unwrap_err().contains("Unsafe"));
        assert!(mrpack(&pack(&index("../a.jar", good), "overrides/b1")).unwrap_err().contains("Unsafe"));
        assert!(mrpack(&pack(&index("mods/a.jar", "https://evil.example/a.jar"), "overrides/b2")).unwrap_err().contains("not allowed"));
        let fine = mrpack(&pack(&index("mods/a.jar.disabled", good), "overrides/config/c.json")).unwrap();
        assert_eq!((fine.items[0].file.as_str(), fine.items[0].on), ("a.jar", false));
        assert!(fine.dir.join("config/c.json").exists());
        let again = mrpack(&pack(&index("mods/a.jar", good), "overrides/b4")).unwrap();
        assert_ne!(again.dir, fine.dir);
        fs::remove_dir_all(fine.dir).unwrap();
    }
}
