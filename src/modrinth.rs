//! Modrinth's public API: searching, versions and updates. No account needed.
use crate::net::{AGENT, Result, read};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use serde_json::{Value, json};
use std::collections::HashMap;

const API: &str = "https://api.modrinth.com/v2/";

#[derive(Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Debug, Default)]
pub enum Kind {
    #[default]
    Mod,
    ResourcePack,
    Shader,
}

impl Kind {
    pub const ALL: [Self; 3] = [Self::Mod, Self::ResourcePack, Self::Shader];
    pub fn folder(self) -> &'static str {
        ["mods", "resourcepacks", "shaderpacks"][self as usize]
    }
    fn project_type(self) -> &'static str {
        ["mod", "resourcepack", "shader"][self as usize]
    }
}

#[derive(Clone, Deserialize, Debug)]
pub struct Hit {
    pub project_id: String,
    pub title: String,
    pub description: String,
    pub author: String,
    #[serde(default)]
    pub icon_url: Option<String>,
}

#[derive(Clone, Deserialize, Debug)]
pub struct Project {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub icon_url: Option<String>,
    #[serde(default)]
    pub categories: Vec<String>,
}

#[derive(Clone, Deserialize, Debug)]
pub struct Hashes {
    pub sha1: String,
}
#[derive(Clone, Deserialize, Debug)]
pub struct RemoteFile {
    pub url: String,
    pub filename: String,
    #[serde(default)]
    pub primary: bool,
    pub size: u64,
    pub hashes: Hashes,
}
#[derive(Clone, Deserialize, Debug)]
pub struct Dependency {
    pub project_id: Option<String>,
    pub dependency_type: String,
}
#[derive(Clone, Deserialize, Debug)]
pub struct Version {
    pub id: String,
    pub project_id: String,
    pub version_number: String,
    #[serde(default)]
    pub version_type: String,
    #[serde(default)]
    pub date_published: String,
    #[serde(default)]
    pub game_versions: Vec<String>,
    pub files: Vec<RemoteFile>,
    #[serde(default)]
    pub dependencies: Vec<Dependency>,
}

impl Version {
    pub fn file(&self) -> Option<&RemoteFile> {
        self.files.iter().find(|f| f.primary).or(self.files.first())
    }
}

fn decode<T: DeserializeOwned>((status, body): (u16, Value)) -> Result<T> {
    match status {
        200 => serde_json::from_value(body).map_err(|e| format!("Unexpected answer from Modrinth: {e}")),
        429 => Err("Modrinth asks for a short break. Please try again in a minute.".into()),
        _ => Err(format!("Modrinth answered with {status}")),
    }
}
fn get<T: DeserializeOwned>(path: &str, query: &[(&str, &str)]) -> Result<T> {
    decode(read(AGENT.get(format!("{API}{path}")).query_pairs(query.iter().copied()).call())?)
}
fn post<T: DeserializeOwned>(path: &str, body: &Value) -> Result<T> {
    decode(read(AGENT.post(format!("{API}{path}")).send_json(body))?)
}

pub fn search(kind: Kind, text: &str, minecraft: &str) -> Result<Vec<Hit>> {
    let mut facets = vec![json!([format!("project_type:{}", kind.project_type())]), json!([format!("versions:{minecraft}")])];
    if kind == Kind::Mod {
        facets.push(json!(["categories:fabric"]));
    }
    find(text, facets)
}
/// Fabric modpacks for one of these Minecraft versions.
pub fn search_modpacks(text: &str, minecraft: &[String]) -> Result<Vec<Hit>> {
    let versions: Vec<String> = minecraft.iter().map(|v| format!("versions:{v}")).collect();
    find(text, vec![json!(["project_type:modpack"]), json!(["categories:fabric"]), json!(versions)])
}
fn find(text: &str, facets: Vec<Value>) -> Result<Vec<Hit>> {
    #[derive(Deserialize)]
    struct Answer {
        hits: Vec<Hit>,
    }
    let index = if text.is_empty() { "downloads" } else { "relevance" };
    let answer: Answer = get("search", &[("query", text), ("limit", "20"), ("index", index), ("facets", &Value::from(facets).to_string())])?;
    Ok(answer.hits)
}

/// Newest first.
pub fn versions(kind: Kind, project: &str, minecraft: &str) -> Result<Vec<Version>> {
    let games = json!([minecraft]).to_string();
    let mut query = vec![("game_versions", games.as_str()), ("include_changelog", "false")];
    if kind == Kind::Mod {
        query.push(("loaders", r#"["fabric"]"#));
    }
    let mut list: Vec<Version> = get(&format!("project/{project}/version"), &query)?;
    list.sort_by(|a, b| b.date_published.cmp(&a.date_published));
    Ok(list)
}

/// The modpack version for the newest Minecraft version. `minecraft` starts with the newest.
pub fn newest_modpack(project: &str, minecraft: &[String]) -> Result<Version> {
    let list: Vec<Version> = get(&format!("project/{project}/version"), &[("loaders", r#"["fabric"]"#), ("include_changelog", "false")])?;
    best_modpack(list, minecraft).ok_or("This modpack is not made for Fabric".into())
}
fn best_modpack(list: Vec<Version>, minecraft: &[String]) -> Option<Version> {
    let age = |v: &Version| minecraft.iter().position(|m| v.game_versions.contains(m)).unwrap_or(usize::MAX);
    // Finished versions before test versions, then the latest.
    list.into_iter().min_by(|a, b| (age(a), a.version_type != "release").cmp(&(age(b), b.version_type != "release")).then(b.date_published.cmp(&a.date_published)))
}

pub fn projects(ids: &[String]) -> Result<Vec<Project>> {
    if ids.is_empty() { Ok(Vec::new()) } else { get("projects", &[("ids", &json!(ids).to_string())]) }
}
pub fn versions_by_id(ids: &[String]) -> Result<Vec<Version>> {
    if ids.is_empty() { Ok(Vec::new()) } else { get("versions", &[("ids", &json!(ids).to_string()), ("include_changelog", "false")]) }
}
/// Finds the versions some files belong to, by their SHA-1.
pub fn by_hash(hashes: &[String]) -> Result<HashMap<String, Version>> {
    if hashes.is_empty() { Ok(HashMap::new()) } else { post("version_files", &json!({ "hashes": hashes, "algorithm": "sha1" })) }
}
/// The newest version for each file.
pub fn updates(hashes: &[String], minecraft: &str) -> Result<HashMap<String, Version>> {
    if hashes.is_empty() {
        return Ok(HashMap::new());
    }
    post("version_files/update", &json!({ "hashes": hashes, "algorithm": "sha1", "loaders": ["fabric"], "game_versions": [minecraft] }))
}

/// Runs `work` for every item on a few threads and keeps the order.
pub fn in_parallel<T: Sync, R: Send>(items: &[T], work: impl Fn(&T) -> R + Sync) -> Vec<R> {
    let next = std::sync::atomic::AtomicUsize::new(0);
    let out = std::sync::Mutex::new(Vec::new());
    std::thread::scope(|s| {
        for _ in 0..8.min(items.len()) {
            s.spawn(|| {
                while let Some((i, item)) = Some(next.fetch_add(1, std::sync::atomic::Ordering::Relaxed)).and_then(|i| Some((i, items.get(i)?))) {
                    let r = work(item);
                    out.lock().unwrap().push((i, r));
                }
            });
        }
    });
    let mut out = out.into_inner().unwrap();
    out.sort_by_key(|(i, _)| *i);
    out.into_iter().map(|(_, r)| r).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_modpack_for_the_newest_game_wins_even_if_an_older_one_was_updated_later() {
        let v = |id: &str, game: &str, kind: &str, date: &str| -> Version {
            serde_json::from_value(json!({"id": id, "project_id": "p", "version_number": "1", "version_type": kind, "date_published": date, "game_versions": [game], "files": []})).unwrap()
        };
        let list = vec![v("old", "26.3", "release", "3"), v("new", "26.4.1", "release", "1"), v("newer", "26.4.1", "release", "2"), v("test", "26.4.1", "beta", "4")];
        assert_eq!(best_modpack(list, &["26.4.1".into(), "26.3".into()]).unwrap().id, "newer");
    }
}
