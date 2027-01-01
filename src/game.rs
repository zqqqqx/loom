//! Downloads Minecraft, Java and Fabric and starts the game.
use crate::{
    account::Account,
    net::{File, Progress, Result, download, get_json, get_text},
};
use serde_json::Value;
use std::{
    collections::HashSet,
    fs,
    os::windows::process::CommandExt as _,
    path::{Path, PathBuf},
    process::{Child, Command},
};

const VERSIONS: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const JAVA: &str = "https://piston-meta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
pub const CREATE_NO_WINDOW: u32 = 0x0800_0000;

pub fn root() -> PathBuf {
    PathBuf::from(std::env::var_os("APPDATA").expect("APPDATA is set on Windows")).join("Loom")
}
pub fn pack_dir(pack: &str) -> PathBuf {
    root().join("packs").join(pack)
}

/// Everything needed to start, with all files on disk.
pub struct Ready {
    java: PathBuf,
    main_class: String,
    jvm: Vec<String>,
    game: Vec<String>,
    classpath: Vec<PathBuf>,
    asset_index: String,
    version: String,
}

/// Mojang's rules for a 64-bit Windows PC without any optional feature.
// shortcut: a rule with a Windows version range counts as "Windows 10 1803 or newer", read the real build if older systems matter
fn allowed(rules: &Value) -> bool {
    let Some(rules) = rules.as_array() else {
        return true;
    };
    rules.iter().fold(false, |now, rule| {
        let os = &rule["os"];
        let applies = rule["features"].is_null()
            && os["name"].as_str().is_none_or(|n| n == "windows")
            && os["arch"].is_null()
            && os["versionRange"]["max"].is_null();
        if applies {
            rule["action"] == "allow"
        } else {
            now
        }
    })
}

fn arguments(list: &Value) -> Vec<String> {
    let plain = |v: &Value| -> Vec<String> {
        match v {
            Value::String(s) => vec![s.clone()],
            Value::Array(a) => a
                .iter()
                .filter_map(|s| s.as_str().map(str::to_owned))
                .collect(),
            _ => Vec::new(),
        }
    };
    let Some(list) = list.as_array() else {
        return Vec::new();
    };
    list.iter()
        .filter(|a| allowed(&a["rules"]))
        .flat_map(|a| {
            if a.is_object() {
                plain(&a["value"])
            } else {
                plain(a)
            }
        })
        .collect()
}

/// `group:name:version[:classifier]` as a path in a Maven repository.
fn maven_path(name: &str) -> Option<String> {
    let p: Vec<&str> = name.split(':').collect();
    let [group, artifact, version, rest @ ..] = &p[..] else {
        return None;
    };
    let tail = rest.first().map(|c| format!("-{c}")).unwrap_or_default();
    Some(format!(
        "{}/{artifact}/{version}/{artifact}-{version}{tail}.jar",
        group.replace('.', "/")
    ))
}

/// Joins a path from a downloaded list to `base` and refuses anything that would leave it.
fn inside(base: &Path, relative: &str) -> Result<PathBuf> {
    let safe = Path::new(relative)
        .components()
        .all(|c| matches!(c, std::path::Component::Normal(_)));
    if safe && !relative.contains(':') {
        Ok(base.join(relative))
    } else {
        Err(format!("Unsafe file path: {relative}"))
    }
}

fn file(entry: &Value, path: PathBuf) -> Result<File> {
    let get = |k: &str| {
        entry[k]
            .as_str()
            .map(str::to_owned)
            .ok_or(format!("Download entry without {k}"))
    };
    Ok(File {
        url: get("url")?,
        path,
        sha1: get("sha1")?,
        size: entry["size"]
            .as_u64()
            .ok_or("Download entry without size")?,
    })
}

/// Vanilla and Fabric libraries. Where both bring the same one, Fabric's wins.
fn libraries(fabric: &Value, vanilla: &Value, dir: &Path) -> Result<Vec<File>> {
    let (mut seen, mut out) = (HashSet::new(), Vec::new());
    for lib in [fabric, vanilla]
        .iter()
        .filter_map(|v| v["libraries"].as_array())
        .flatten()
    {
        let name = lib["name"].as_str().ok_or("Library without a name")?;
        let parts: Vec<&str> = name.split(':').collect();
        let other_cpu = name.ends_with("windows-arm64") || name.ends_with("windows-x86");
        if other_cpu
            || !allowed(&lib["rules"])
            || !seen.insert((parts[0], parts.get(1).copied(), parts.get(3).copied()))
        {
            continue;
        }
        let path = maven_path(name).ok_or_else(|| format!("Bad library name: {name}"))?;
        let artifact = &lib["downloads"]["artifact"];
        out.push(if artifact.is_object() {
            file(
                artifact,
                inside(dir, artifact["path"].as_str().unwrap_or(&path))?,
            )?
        } else {
            let mut entry = lib.clone();
            entry["url"] = format!(
                "{}{path}",
                lib["url"].as_str().unwrap_or("https://maven.fabricmc.net/")
            )
            .into();
            if entry["sha1"].is_null() {
                // Fabric lists its own loader without checksum and size, the checksum lies next to the file.
                entry["sha1"] = get_text(&format!(
                    "{}.sha1",
                    entry["url"].as_str().unwrap_or_default()
                ))?
                .trim()
                .into();
                entry["size"] = 0.into();
            }
            file(&entry, inside(dir, &path)?)?
        });
    }
    Ok(out)
}

/// Loads a JSON file from disk, or downloads it first.
fn cached(entry: &Value, path: PathBuf) -> Result<Value> {
    download(&[file(entry, path.clone())?], &|_, _| true)?;
    let bytes = fs::read(&path).map_err(|e| e.to_string())?;
    serde_json::from_slice(&bytes).map_err(|e| format!("{}: {e}", path.display()))
}

/// Downloads everything for `version` with the newest stable Fabric. Files that are already there are kept.
pub fn prepare(version: &str, progress: &Progress) -> Result<Ready> {
    let root = root();
    let manifest = get_json(VERSIONS)?;
    let entry = manifest["versions"]
        .as_array()
        .and_then(|v| v.iter().find(|e| e["id"] == version))
        .ok_or(format!("Minecraft {version} does not exist"))?;
    // The version list has no size, so this small file is always fetched again.
    let vanilla = get_json(entry["url"].as_str().ok_or("Version without an address")?)?;
    let loaders = get_json(&format!(
        "https://meta.fabricmc.net/v2/versions/loader/{version}"
    ))?;
    let loader = loaders
        .as_array()
        .and_then(|l| l.iter().find(|e| e["loader"]["stable"] == true))
        .and_then(|e| e["loader"]["version"].as_str());
    let loader = loader.ok_or(format!("There is no Fabric for Minecraft {version} yet"))?;
    let fabric = get_json(&format!(
        "https://meta.fabricmc.net/v2/versions/loader/{version}/{loader}/profile/json"
    ))?;

    let client = inside(&root.join("versions"), &format!("{version}/{version}.jar"))?;
    let mut files = vec![file(&vanilla["downloads"]["client"], client.clone())?];
    let libs = libraries(&fabric, &vanilla, &root.join("libraries"))?;
    let classpath = libs
        .iter()
        .map(|f| f.path.clone())
        .chain([client])
        .collect();
    files.extend(libs);

    let assets = root.join("assets");
    let index = &vanilla["assetIndex"];
    let asset_index = index["id"].as_str().ok_or("No asset index")?.to_owned();
    let list = cached(
        index,
        inside(&assets, &format!("indexes/{asset_index}.json"))?,
    )?;
    let mut seen = HashSet::new();
    for object in list["objects"]
        .as_object()
        .ok_or("Empty asset index")?
        .values()
    {
        let hash = object["hash"]
            .as_str()
            .filter(|h| h.len() == 40 && h.bytes().all(|b| b.is_ascii_hexdigit()))
            .ok_or("Bad asset entry")?;
        if seen.insert(hash) {
            let path = format!("{}/{hash}", &hash[..2]);
            files.push(File {
                url: format!("https://resources.download.minecraft.net/{path}"),
                path: assets.join("objects").join(path),
                sha1: hash.into(),
                size: object["size"].as_u64().unwrap_or(0),
            });
        }
    }

    let component = vanilla["javaVersion"]["component"]
        .as_str()
        .ok_or("No Java version given")?;
    let java_list = get_json(JAVA)?;
    let runtime = &java_list["windows-x64"][component][0]["manifest"];
    let java = inside(&root.join("java"), component)?;
    let java_files = cached(runtime, java.with_added_extension("json"))?;
    for (path, entry) in java_files["files"]
        .as_object()
        .ok_or("Empty Java list")?
        .iter()
        .filter(|(_, e)| e["type"] == "file")
    {
        files.push(file(&entry["downloads"]["raw"], inside(&java, path)?)?);
    }
    download(&files, progress)?;

    let mut jvm = arguments(&vanilla["arguments"]["default-user-jvm"]);
    jvm.extend(arguments(&vanilla["arguments"]["jvm"]));
    jvm.extend(arguments(&fabric["arguments"]["jvm"]));
    let mut game = arguments(&vanilla["arguments"]["game"]);
    game.extend(arguments(&fabric["arguments"]["game"]));
    Ok(Ready {
        java: java.join("bin/javaw.exe"),
        main_class: fabric["mainClass"]
            .as_str()
            .ok_or("Fabric profile without a main class")?
            .into(),
        jvm,
        game,
        classpath,
        asset_index,
        version: version.into(),
    })
}

/// Replaces `${name}`. Unknown names become empty, which is what the game expects for unused ones.
fn fill(argument: &str, values: &dyn Fn(&str) -> String) -> String {
    let mut out = String::new();
    let mut rest = argument;
    while let Some((before, after)) = rest.split_once("${") {
        let (name, tail) = after.split_once('}').unwrap_or((after, ""));
        out.push_str(before);
        out.push_str(&values(name));
        rest = tail;
    }
    out + rest
}

/// Starts the game in `dir`. Everything it prints goes to `log`, which stays open as long as the game runs.
pub fn start(ready: &Ready, account: &Account, dir: &Path, log: &Path) -> Result<Child> {
    let root = root();
    let natives = root.join("natives").join(&ready.version);
    fs::create_dir_all(dir)
        .and_then(|()| fs::create_dir_all(&natives))
        .map_err(|e| format!("Could not create the pack folder: {e}"))?;
    let classpath = std::env::join_paths(&ready.classpath)
        .map_err(|e| e.to_string())?
        .to_string_lossy()
        .into_owned();
    let values = |name: &str| match name {
        "auth_player_name" => account.name.clone(),
        "auth_uuid" => account.uuid.clone(),
        "auth_access_token" => account.token.clone(),
        "version_name" => ready.version.clone(),
        "version_type" => "release".into(),
        "game_directory" => dir.display().to_string(),
        "assets_root" => root.join("assets").display().to_string(),
        "assets_index_name" => ready.asset_index.clone(),
        "natives_directory" => natives.display().to_string(),
        "launcher_name" => "Loom".into(),
        "launcher_version" => env!("CARGO_PKG_VERSION").into(),
        "classpath" => classpath.clone(),
        _ => String::new(),
    };
    let output = fs::File::create(log).map_err(|e| format!("Could not write the log: {e}"))?;
    let errors = output.try_clone().map_err(|e| e.to_string())?;
    Command::new(&ready.java)
        .args(ready.jvm.iter().map(|a| fill(a, &values)))
        .args(["-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"])
        .arg(&ready.main_class)
        .args(ready.game.iter().map(|a| fill(a, &values)))
        .current_dir(dir)
        .stdout(output)
        .stderr(errors)
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
        .map_err(|e| format!("Java could not be started: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn rules_pick_windows_and_skip_optional_features() {
        assert!(allowed(&Value::Null));
        assert!(allowed(
            &json!([{ "action": "allow", "os": { "name": "windows" } }])
        ));
        assert!(!allowed(
            &json!([{ "action": "allow", "os": { "name": "osx" } }])
        ));
        assert!(!allowed(
            &json!([{ "action": "allow" }, { "action": "disallow", "os": { "name": "windows" } }])
        ));
        let args = arguments(
            &json!(["--a", { "rules": [{ "action": "allow", "features": { "is_demo_user": true } }], "value": "--demo" }, { "rules": [{ "action": "allow", "os": { "name": "windows", "versionRange": { "min": "10" } } }], "value": ["-b", "-c"] }]),
        );
        assert_eq!(args, ["--a", "-b", "-c"]);
    }

    #[test]
    fn fabric_wins_over_the_same_vanilla_library_and_natives_stay() {
        let lib =
            |name: &str| json!({ "name": name, "url": "https://maven/", "sha1": "x", "size": 1 });
        let fabric = json!({ "libraries": [lib("org.ow2.asm:asm:9.10")] });
        let vanilla = json!({ "libraries": [lib("org.ow2.asm:asm:9.6"), lib("org.lwjgl:lwjgl:3"), lib("org.lwjgl:lwjgl:3:natives-windows"), lib("org.lwjgl:lwjgl:3:natives-windows-arm64")] });
        let urls: Vec<String> = libraries(&fabric, &vanilla, Path::new("l"))
            .unwrap()
            .into_iter()
            .map(|f| f.url)
            .collect();
        assert_eq!(
            urls,
            [
                "https://maven/org/ow2/asm/asm/9.10/asm-9.10.jar",
                "https://maven/org/lwjgl/lwjgl/3/lwjgl-3.jar",
                "https://maven/org/lwjgl/lwjgl/3/lwjgl-3-natives-windows.jar"
            ]
        );
    }

    #[test]
    fn paths_cannot_leave_their_folder() {
        for bad in ["../x", "a/../../x", "/x", "C:/x", "C:x", "a/b:stream"] {
            assert!(inside(Path::new("base"), bad).is_err(), "{bad}");
        }
        assert!(inside(Path::new("base"), "a/b.jar").is_ok());
    }

    #[test]
    fn placeholders_are_filled() {
        let v = |n: &str| {
            if n == "a" {
                "1".to_owned()
            } else {
                String::new()
            }
        };
        assert_eq!(fill("x=${a}/${b}y", &v), "x=1/y");
        assert_eq!(fill("plain", &v), "plain");
    }
}
