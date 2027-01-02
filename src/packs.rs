//! Modpacks on disk: their list of files, installing, updating, going back and moving to another Minecraft version.
use crate::{
    game,
    jar::{self, Info, Problem},
    modrinth::{self, Kind, Version, in_parallel},
    net::{File, Progress, Result, download},
};
use serde::{Deserialize, Serialize};
use sha1::{Digest, Sha1};
use std::{
    collections::{HashMap, HashSet},
    fs,
    path::{Path, PathBuf},
    sync::{LazyLock, Mutex},
};

/// One mod, resource pack or shader of a pack.
#[derive(Clone, Default, Serialize, Deserialize, Debug, PartialEq)]
pub struct Item {
    pub kind: Kind,
    /// File name without `.disabled`.
    pub file: String,
    pub on: bool,
    pub title: String,
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub icon: String,
    /// Modrinth project and version, empty for the player's own files.
    #[serde(default)]
    pub project: String,
    #[serde(default)]
    pub version_id: String,
    pub sha1: String,
    pub size: u64,
    #[serde(default)]
    pub url: String,
    /// Only here because other mods need it.
    #[serde(default)]
    pub library: bool,
}

/// A mod the player wants but that does not exist for this version yet.
#[derive(Clone, Default, Serialize, Deserialize, Debug, PartialEq)]
pub struct Waiting {
    pub project: String,
    pub title: String,
    #[serde(default)]
    pub icon: String,
}

#[derive(Clone, Default, Serialize, Deserialize, Debug)]
#[serde(default)]
pub struct PackFile {
    pub title: String,
    pub version: String,
    /// Name of a built-in island, or a file in the pack folder.
    pub island: String,
    /// Account the pack starts with, empty for the default one.
    pub account: String,
    pub items: Vec<Item>,
    pub waiting: Vec<Waiting>,
    /// Gigabytes for the game, 0 for Mojang's own choice.
    pub memory: u32,
    /// Starts without Loom's own mod.
    pub plain: bool,
    /// The list before the last update, for undo.
    pub before: Option<Vec<Item>>,
    pub created: String,
}

/// Where a pack can come from: another Loom pack, another launcher or a file.
#[derive(Clone, Default, Debug)]
pub struct Source {
    pub title: String,
    /// "Loom", "NoRisk" and so on.
    pub origin: String,
    pub version: String,
    /// Game folder with mods, settings and worlds.
    pub dir: PathBuf,
    /// Another launcher may keep everything except mods and their settings here.
    pub shared: Option<PathBuf>,
    pub items: Vec<Item>,
}

/// What to copy from the source besides its mods.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Take {
    pub settings: bool,
    pub mod_settings: bool,
    pub packs: bool,
    pub servers: bool,
    pub worlds: bool,
    /// Settings of another client, for Loom's modules.
    pub client: bool,
}

#[derive(Clone, Default, Debug)]
pub struct Plan {
    pub items: Vec<Item>,
    pub waiting: Vec<Waiting>,
}

fn cache(item: &Item) -> PathBuf {
    game::root().join("cache").join(&item.sha1)
}
fn on_disk(dir: &Path, item: &Item, on: bool) -> PathBuf {
    dir.join(item.kind.folder()).join(if on { item.file.clone() } else { format!("{}.disabled", item.file) })
}
/// Where the file of an item is right now.
pub fn find_file(dir: &Path, item: &Item) -> Option<PathBuf> {
    [on_disk(dir, item, item.on), on_disk(dir, item, !item.on), cache(item)].into_iter().find(|p| p.exists())
}
fn text(e: impl std::fmt::Display) -> String {
    e.to_string()
}

pub fn load(folder: &str) -> Option<PackFile> {
    serde_json::from_slice(&fs::read(game::pack_dir(folder).join("pack.json")).ok()?).ok()
}

/// The result of a change in the background, without losing a name or island chosen in the meantime.
pub fn merge(now: PackFile, done: PackFile) -> PackFile {
    PackFile { title: now.title, island: now.island, account: now.account, memory: now.memory, plain: now.plain, ..done }
}

pub fn save(folder: &str, pack: &PackFile) -> Result<()> {
    let dir = game::pack_dir(folder);
    let part = dir.join("pack.part");
    fs::create_dir_all(&dir)
        .and_then(|()| fs::write(&part, serde_json::to_vec_pretty(pack)?))
        .and_then(|()| fs::rename(&part, dir.join("pack.json")))
        .map_err(|e| format!("Could not save the pack: {e}"))
}
/// All packs, the newest last.
pub fn all() -> Vec<(String, PackFile)> {
    let folders = fs::read_dir(game::root().join("packs")).into_iter().flatten().flatten();
    let mut list: Vec<(String, PackFile)> = folders.filter_map(|e| e.file_name().into_string().ok()).filter_map(|f| load(&f).filter(|p| !p.title.is_empty()).map(|p| (f, p))).collect();
    list.sort_by(|a, b| (&a.1.created, &a.0).cmp(&(&b.1.created, &b.0)));
    list
}

/// A folder name from a title that no other pack has.
pub fn free_folder(title: &str) -> String {
    let clean: String = title.to_lowercase().chars().map(|c| if c.is_ascii_alphanumeric() || c == '.' { c } else { '-' }).collect();
    let clean = clean.trim_matches(['-', '.']).to_owned();
    let base = if clean.is_empty() { "pack".into() } else { clean };
    (1..).map(|n| if n == 1 { base.clone() } else { format!("{base}-{n}") }).find(|f| !game::pack_dir(f).exists()).expect("endless range")
}

fn fetch(items: &[&Item], progress: &Progress) -> Result<()> {
    let files: Vec<File> = items.iter().filter(|i| !i.url.is_empty()).map(|i| File { url: i.url.clone(), path: cache(i), sha1: i.sha1.clone(), size: i.size }).collect();
    download(&files, progress)
}
fn link(from: &Path, to: &Path) -> std::io::Result<()> {
    fs::create_dir_all(to.parent().expect("file in a folder"))?;
    fs::hard_link(from, to).or_else(|_| fs::copy(from, to).map(|_| ()))
}

/// Makes the folder match `new`. Files that were in `old` but no longer belong are kept in the cache, so undo is instant.
pub fn apply(dir: &Path, old: &[Item], new: &[Item], progress: &Progress) -> Result<()> {
    let missing: Vec<&Item> = new.iter().filter(|i| !on_disk(dir, i, true).exists() && !on_disk(dir, i, false).exists() && !cache(i).exists()).collect();
    fetch(&missing, progress)?;
    for o in old {
        for on in [true, false] {
            let path = on_disk(dir, o, on);
            let stays = new.iter().any(|n| n.kind == o.kind && n.file == o.file && n.sha1 == o.sha1 && n.on == on);
            if stays || !path.exists() {
                continue;
            }
            if !cache(o).exists() {
                link(&path, &cache(o)).map_err(text)?;
            }
            fs::remove_file(&path).map_err(|e| format!("{} is in use: {e}", o.title))?;
        }
    }
    for n in new {
        let path = on_disk(dir, n, n.on);
        if !path.exists() {
            link(&cache(n), &path).map_err(|e| format!("Could not add {}: {e}", n.title))?;
        }
    }
    Ok(())
}

/// What a mod says about itself, from its file or, if it is not here yet, from the web.
fn info(dir: Option<&Path>, item: &Item) -> Option<Info> {
    static KNOWN: LazyLock<Mutex<HashMap<String, Info>>> = LazyLock::new(Mutex::default);
    if let Some(known) = KNOWN.lock().unwrap().get(&item.sha1) {
        return Some(known.clone());
    }
    let here = dir.into_iter().flat_map(|d| [on_disk(d, item, true), on_disk(d, item, false)]);
    let found = match here.chain([cache(item)]).find(|p| p.exists()) {
        Some(path) => jar::read(&path),
        // Some servers do not send parts of a file, then the whole one is needed.
        None if !item.url.is_empty() => jar::read_remote(&item.url, item.size).or_else(|| fetch(&[item], &|_, _| true).ok().and_then(|()| jar::read(&cache(item)))),
        None => None,
    }?;
    KNOWN.lock().unwrap().insert(item.sha1.clone(), found.clone());
    Some(found)
}

/// Enabled mods with what their files say, as index into `items`.
fn infos(dir: Option<&Path>, items: &[Item]) -> Vec<(usize, Info)> {
    let mods: Vec<(usize, &Item)> = items.iter().enumerate().filter(|(_, i)| i.on && i.kind == Kind::Mod).collect();
    in_parallel(&mods, |(n, i)| Some((*n, info(dir, i)?))).into_iter().flatten().collect()
}
fn problems(mods: &[(usize, Info)], minecraft: &str, loader: &str) -> Vec<(usize, Problem)> {
    let list: Vec<&Info> = mods.iter().map(|(_, i)| i).collect();
    let real = |p| if let Problem::Breaks(j) = p { Problem::Breaks(mods[j].0) } else { p };
    jar::check(&list, minecraft, loader).into_iter().map(|(i, p)| (mods[i].0, real(p))).collect()
}

fn from_version(kind: Kind, v: &Version, like: &Item) -> Option<Item> {
    let f = v.file()?;
    let safe = Path::new(&f.filename).file_name()? == std::ffi::OsStr::new(&f.filename) && !f.filename.contains(':');
    safe.then(|| Item {
        kind,
        file: f.filename.clone(),
        version: v.version_number.clone(),
        project: v.project_id.clone(),
        version_id: v.id.clone(),
        sha1: f.hashes.sha1.clone(),
        size: f.size,
        url: f.url.clone(),
        ..like.clone()
    })
}

/// The newest version of a mod that really starts on `minecraft`. The file decides, not the website.
fn best(kind: Kind, project: &str, minecraft: &str, loader: &str, like: &Item) -> Result<Option<(Item, Version)>> {
    for v in modrinth::versions(kind, project, minecraft)?.into_iter().take(4) {
        let Some(item) = from_version(kind, &v, like) else { continue };
        if kind != Kind::Mod {
            return Ok(Some((item, v)));
        }
        if info(None, &item).is_some_and(|i| !jar::check(&[&i], minecraft, loader).iter().any(|(_, p)| *p == Problem::Game)) {
            return Ok(Some((item, v)));
        }
    }
    Ok(None)
}

/// Adds the libraries that enabled mods need and that are not there yet.
fn add_libraries(items: &mut Vec<Item>, dir: Option<&Path>, wanted: &mut HashMap<usize, Version>, minecraft: &str, loader: &str) -> Result<()> {
    for _ in 0..5 {
        let missing: HashSet<usize> = problems(&infos(dir, items), minecraft, loader).into_iter().filter(|(_, p)| matches!(p, Problem::Needs(_))).map(|(i, _)| i).collect();
        let mut projects: Vec<String> = Vec::new();
        for i in missing {
            if !wanted.contains_key(&i)
                && !items[i].version_id.is_empty()
                && let Some(v) = modrinth::versions_by_id(&[items[i].version_id.clone()])?.pop()
            {
                wanted.insert(i, v);
            }
            let needs = wanted.get(&i).into_iter().flat_map(|v| &v.dependencies).filter(|d| d.dependency_type == "required").filter_map(|d| d.project_id.clone());
            projects.extend(needs);
        }
        projects.sort();
        projects.dedup();
        let mut changed = false;
        for p in modrinth::projects(&projects.into_iter().filter(|p| !items.iter().any(|i| i.project == *p && i.on)).collect::<Vec<_>>())? {
            if let Some(there) = items.iter_mut().find(|i| i.project == p.id) {
                there.on = true;
                changed = true;
                continue;
            }
            let like = Item { on: true, title: p.title, icon: p.icon_url.unwrap_or_default(), library: true, ..Item::default() };
            if let Some((item, v)) = best(Kind::Mod, &p.id, minecraft, loader, &like)? {
                wanted.insert(items.len(), v);
                items.push(item);
                changed = true;
            }
        }
        if !changed {
            break;
        }
    }
    Ok(())
}

/// Files of enabled libraries that another enabled mod needs.
fn used_libraries(items: &[Item], dir: Option<&Path>) -> HashSet<String> {
    let all = infos(dir, items);
    let needed = |i: usize, me: &Info| all.iter().any(|(j, o)| *j != i && o.depends.iter().any(|(id, _)| me.version_of(id).is_some()));
    // By project, because the file changes with the version.
    let name = |i: &Item| if i.project.is_empty() { i.sha1.clone() } else { i.project.clone() };
    all.iter().filter(|(i, me)| items[*i].library && needed(*i, me)).map(|(i, _)| name(&items[*i])).collect()
}

/// Turns off libraries that were needed `before` and are not any more. Mods that only call themselves a library stay.
fn rest_unused(items: &mut [Item], dir: Option<&Path>, before: &HashSet<String>) {
    loop {
        let used = used_libraries(items, dir);
        let idle = |i: &&mut Item| i.on && i.library && [&i.project, &i.sha1].into_iter().any(|n| before.contains(n) && !used.contains(n));
        let Some(item) = items.iter_mut().find(idle) else { return };
        item.on = false;
    }
}

/// Finds what a source becomes on `minecraft`: every mod in the right version, checked against each other.
pub fn plan(source: &Source, minecraft: &str, loader: &str) -> Result<Plan> {
    if source.version == minecraft {
        return Ok(Plan { items: source.items.clone(), waiting: Vec::new() });
    }
    let projects: Vec<String> = source.items.iter().filter(|i| !i.project.is_empty()).map(|i| i.project.clone()).collect();
    let libraries: HashSet<String> = modrinth::projects(&projects)?.into_iter().filter(|p| p.categories.iter().any(|c| c == "library")).map(|p| p.id).collect();
    let found = in_parallel(&source.items, |i| -> Result<(Item, Option<(Item, Option<Version>)>)> {
        let i = Item { library: i.library || libraries.contains(&i.project), ..i.clone() };
        if i.project.is_empty() {
            // The player's own file: keep it if it says it runs there.
            let fits = i.kind != Kind::Mod || info(Some(&source.dir), &i).is_some_and(|f| !jar::check(&[&f], minecraft, loader).iter().any(|(_, p)| *p == Problem::Game));
            return Ok((i.clone(), fits.then_some((i, None))));
        }
        let new = best(i.kind, &i.project, minecraft, loader, &i)?.map(|(n, v)| (n, Some(v)));
        // Resource packs and shaders usually keep working even if nobody marked them for the new version.
        let new = if i.kind == Kind::Mod { new } else { new.or(Some((i.clone(), None))) };
        Ok((i, new))
    });
    let (mut plan, mut versions) = (Plan::default(), HashMap::new());
    for result in found {
        match result? {
            (_, Some((item, version))) => {
                versions.extend(version.map(|v| (plan.items.len(), v)));
                plan.items.push(item);
            }
            (old, None) => plan.waiting.push(Waiting { project: old.project, title: old.title, icon: old.icon }),
        }
    }
    add_libraries(&mut plan.items, Some(&source.dir), &mut versions, minecraft, loader)?;
    // What still has a problem waits too, one at a time, because that can solve others.
    while let Some((i, _)) = problems(&infos(Some(&source.dir), &plan.items), minecraft, loader).first() {
        let item = plan.items.remove(*i);
        plan.waiting.push(Waiting { project: item.project, title: item.title, icon: item.icon });
    }
    let source_items: Vec<Item> = source.items.iter().map(|i| Item { library: i.library || libraries.contains(&i.project), ..i.clone() }).collect();
    rest_unused(&mut plan.items, Some(&source.dir), &used_libraries(&source_items, Some(&source.dir)));
    // Libraries are added again by themselves, nobody has to wait for them.
    plan.waiting.retain(|w| !libraries.contains(&w.project));
    Ok(plan)
}

fn copy_missing(from: &Path, to: &Path) -> std::io::Result<()> {
    if from.is_dir() {
        fs::create_dir_all(to)?;
        for e in fs::read_dir(from)? {
            let e = e?;
            copy_missing(&e.path(), &to.join(e.file_name()))?;
        }
    } else if !to.exists() {
        fs::copy(from, to)?;
    }
    Ok(())
}

/// Copies settings from one game folder to another. Files in `to` are replaced, worlds and packs only added.
fn take_over(source: &Source, to: &Path, take: Take) -> Result<()> {
    let from = |name: &str| if name == "config" { &source.dir } else { source.shared.as_ref().unwrap_or(&source.dir) }.join(name);
    let fail = |e: std::io::Error| format!("Could not copy the settings: {e}");
    fs::create_dir_all(to).map_err(fail)?;
    let replace = |name: &str| -> std::io::Result<()> { if from(name).exists() { crate::games::copy_all(&from(name), &to.join(name)) } else { Ok(()) } };
    let add = |name: &str| -> std::io::Result<()> { if from(name).exists() { copy_missing(&from(name), &to.join(name)) } else { Ok(()) } };
    if take.settings {
        replace("options.txt").map_err(fail)?;
    }
    if take.mod_settings {
        replace("config").map_err(fail)?;
    }
    if take.packs {
        add("resourcepacks").and_then(|()| add("shaderpacks")).map_err(fail)?;
    }
    // shortcut: an existing server list is kept as it is, merge both once Loom can read servers.dat (worlds and servers, stage 9)
    if take.servers {
        add("servers.dat").map_err(fail)?;
    }
    if take.worlds {
        add("saves").map_err(fail)?;
    }
    Ok(())
}

const SETTINGS: [&str; 3] = ["options.txt", "config", "servers.dat"];
fn backup(folder: &str) -> PathBuf {
    game::root().join("backup").join(folder)
}
pub fn has_backup(folder: &str) -> bool {
    backup(folder).exists()
}
/// Copies settings into a pack that already exists and keeps the ones it had.
pub fn copy_settings(folder: &str, from: &Source, take: Take) -> Result<()> {
    let (dir, old) = (game::pack_dir(folder), backup(folder));
    if old.exists() {
        fs::remove_dir_all(&old).map_err(text)?;
    }
    fs::create_dir_all(&old).map_err(text)?;
    for name in SETTINGS.iter().filter(|n| dir.join(n).exists()) {
        crate::games::copy_all(&dir.join(name), &old.join(name)).map_err(text)?;
    }
    take_over(from, &dir, take)
}
pub fn restore_settings(folder: &str) -> Result<()> {
    let (dir, old) = (game::pack_dir(folder), backup(folder));
    for name in SETTINGS {
        let (now, before) = (dir.join(name), old.join(name));
        if now.is_dir() {
            fs::remove_dir_all(&now).map_err(text)?;
        } else if now.exists() {
            fs::remove_file(&now).map_err(text)?;
        }
        if before.exists() {
            crate::games::copy_all(&before, &now).map_err(text)?;
        }
    }
    fs::remove_dir_all(old).map_err(text)
}

/// Creates a pack. The source is only read.
pub fn create(title: &str, minecraft: &str, island: &str, source: Option<(&Source, Take)>, plan: Plan, progress: &Progress) -> Result<String> {
    let folder = free_folder(title);
    let dir = game::pack_dir(&folder);
    let result = (|| {
        if let Some((source, take)) = source {
            take_over(source, &dir, take)?;
            // Files that only exist in the source go to the cache first.
            for i in plan.items.iter().filter(|i| !cache(i).exists()) {
                if let Some(path) = [true, false].map(|on| on_disk(&source.dir, i, on)).into_iter().find(|p| p.exists()) {
                    fs::create_dir_all(game::root().join("cache")).and_then(|()| fs::copy(path, cache(i))).map_err(text)?;
                }
            }
        }
        apply(&dir, &[], &plan.items, progress)?;
        let pack = PackFile { title: title.into(), version: minecraft.into(), island: island.into(), items: plan.items, waiting: plan.waiting, created: crate::logs::stamp(), ..PackFile::default() };
        if let Some((source, _)) = source.filter(|(_, take)| take.client)
            && let Some((_, settings)) = crate::client::find(source)
        {
            crate::client::keep(&folder, &settings)?;
        }
        save(&folder, &pack)
    })();
    if result.is_err() && dir.exists() {
        // Only what was just created here. Nothing in it is a link to another folder.
        let _ = fs::remove_dir_all(&dir);
    }
    result.map(|()| folder)
}

/// A complete second pack, with its worlds.
pub fn duplicate(title: &str, folder: &str, pack: &PackFile) -> Result<String> {
    let dir = game::pack_dir(folder);
    let source = Source { title: pack.title.clone(), version: pack.version.clone(), dir: dir.clone(), items: pack.items.clone(), ..Source::default() };
    let plan = Plan { items: pack.items.clone(), waiting: pack.waiting.clone() };
    let new = create(title, &pack.version, &pack.island, Some((&source, Take { settings: true, mod_settings: true, packs: true, servers: true, worlds: true, client: false })), plan, &|_, _| true)?;
    for name in ["island.txt", "client.json"] {
        if dir.join(name).exists() {
            fs::copy(dir.join(name), game::pack_dir(&new).join(name)).map_err(text)?;
        }
    }
    let made = load(&new).ok_or("Could not read the new pack")?;
    save(&new, &PackFile { account: pack.account.clone(), memory: pack.memory, plain: pack.plain, ..made })?;
    Ok(new)
}

/// What changed, for the line under the list.
#[derive(Clone, Default, Debug, PartialEq)]
pub struct Change {
    pub done: Vec<String>,
    /// Left as they were, because the new version would break something.
    pub kept: Vec<String>,
}

/// Changes the list of a pack and its files together.
fn edit(folder: &str, pack: &mut PackFile, items: Vec<Item>, undo: bool) -> Result<()> {
    apply(&game::pack_dir(folder), &pack.items, &items, &|_, _| true)?;
    let old = std::mem::replace(&mut pack.items, items);
    if undo {
        pack.before = Some(old);
    }
    save(folder, pack)
}

pub fn install(folder: &str, pack: &mut PackFile, kind: Kind, project: &str, title: &str, icon: &str, loader: &str) -> Result<Change> {
    let dir = game::pack_dir(folder);
    let like = Item { on: true, title: title.into(), icon: icon.into(), ..Item::default() };
    let (item, version) = best(kind, project, &pack.version, loader, &like)?.ok_or(format!("{title} is not ready for Minecraft {}", pack.version))?;
    let mut items: Vec<Item> = pack.items.iter().filter(|i| i.project != project).cloned().collect();
    let before = problems(&infos(Some(&dir), &items), &pack.version, loader);
    let mut versions = HashMap::from([(items.len(), version)]);
    items.push(item);
    if kind == Kind::Mod {
        add_libraries(&mut items, Some(&dir), &mut versions, &pack.version, loader)?;
        if let Some((i, p)) = problems(&infos(Some(&dir), &items), &pack.version, loader).into_iter().find(|p| !before.contains(p)) {
            return Err(match p {
                Problem::Breaks(j) => format!("{} does not work with {}", items[i].title, items[j].title),
                Problem::Needs(id) => format!("{} needs {id}, which is not ready for Minecraft {}", items[i].title, pack.version),
                Problem::Game => format!("{} is not ready for Minecraft {}", items[i].title, pack.version),
            });
        }
    }
    let done = items.iter().filter(|i| !pack.items.iter().any(|o| o.sha1 == i.sha1)).map(|i| i.title.clone()).collect();
    pack.waiting.retain(|w| w.project != project);
    edit(folder, pack, items, false)?;
    Ok(Change { done, kept: Vec::new() })
}

/// Switches one item. Mods that need it go off with it, and libraries it needs come on with it.
pub fn switch(folder: &str, pack: &mut PackFile, index: usize, on: bool) -> Result<Change> {
    let dir = game::pack_dir(folder);
    let mut items = pack.items.clone();
    items[index].on = on;
    if items[index].kind == Kind::Mod {
        let all: Vec<(usize, Info)> = items.iter().enumerate().filter(|(_, i)| i.kind == Kind::Mod).filter_map(|(n, i)| Some((n, info(Some(&dir), i)?))).collect();
        loop {
            let other_gives = |i: usize, id: &str| all.iter().any(|(k, o)| *k != i && items[*k].on && o.version_of(id).is_some());
            let next = all.iter().find_map(|(i, a)| {
                if !items[*i].on {
                    return None;
                }
                let (id, _) = a.depends.iter().find(|(id, _)| all.iter().any(|(_, b)| b.version_of(id).is_some()) && a.version_of(id).is_none() && !other_gives(*i, id))?;
                if on { all.iter().find(|(_, b)| b.version_of(id).is_some()).map(|(j, _)| (*j, true)) } else { Some((*i, false)) }
            });
            let Some((i, state)) = next else { break };
            items[i].on = state;
        }
    }
    if !on {
        rest_unused(&mut items, Some(&dir), &used_libraries(&pack.items, Some(&dir)));
    }
    let done = items.iter().zip(&pack.items).enumerate().filter(|(i, (a, b))| *i != index && a.on != b.on).map(|(_, (a, _))| a.title.clone()).collect();
    edit(folder, pack, items, false)?;
    Ok(Change { done, kept: Vec::new() })
}

pub fn remove(folder: &str, pack: &mut PackFile, index: usize) -> Result<()> {
    let mut items = pack.items.clone();
    items.remove(index);
    edit(folder, pack, items, true)
}

/// Newer versions for the enabled items, as index and new item.
pub fn find_updates(pack: &PackFile) -> Result<Vec<(usize, Item)>> {
    let mods: Vec<String> = pack.items.iter().filter(|i| i.kind == Kind::Mod && !i.project.is_empty()).map(|i| i.sha1.clone()).collect();
    let newest = modrinth::updates(&mods, &pack.version)?;
    let fresh = |i: &Item| newest.get(&i.sha1).filter(|v| v.id != i.version_id && v.version_type != "alpha").and_then(|v| from_version(i.kind, v, i)).filter(|n| n.sha1 != i.sha1);
    Ok(pack.items.iter().enumerate().filter_map(|(n, i)| Some((n, fresh(i)?))).collect())
}

/// Takes all updates that work together. The others stay as they are.
pub fn update(folder: &str, pack: &mut PackFile, updates: &[(usize, Item)], loader: &str) -> Result<Change> {
    let dir = game::pack_dir(folder);
    let before = problems(&infos(Some(&dir), &pack.items), &pack.version, loader);
    let mut taken: Vec<&(usize, Item)> = updates.iter().collect();
    let items = loop {
        let mut items = pack.items.clone();
        taken.iter().for_each(|(i, new)| items[*i] = new.clone());
        let Some((i, p)) = problems(&infos(Some(&dir), &items), &pack.version, loader).into_iter().find(|p| !before.contains(p)) else { break items };
        let other = if let Problem::Breaks(j) = p { Some(j) } else { None };
        // Give up the update that causes the problem, or the one it cannot live with.
        let culprit = taken.iter().position(|(n, _)| *n == i).or_else(|| taken.iter().position(|(n, _)| Some(*n) == other));
        match culprit.or(if taken.is_empty() { None } else { Some(0) }) {
            Some(at) => drop(taken.remove(at)),
            None => break items,
        }
    };
    let title = |i: usize| pack.items[i].title.clone();
    let change = Change { done: taken.iter().map(|(i, _)| title(*i)).collect(), kept: updates.iter().filter(|u| !taken.contains(u)).map(|(i, _)| title(*i)).collect() };
    if !change.done.is_empty() {
        edit(folder, pack, items, true)?;
    }
    Ok(change)
}

pub fn undo(folder: &str, pack: &mut PackFile) -> Result<()> {
    let Some(before) = pack.before.take() else { return Ok(()) };
    edit(folder, pack, before, false)
}

/// Describes a file the player adds and puts it into the cache.
fn own_file(path: &Path, kind: Kind) -> Result<Item> {
    let bytes = fs::read(path).map_err(text)?;
    let sha1: String = Sha1::digest(&bytes).iter().map(|b| format!("{b:02x}")).collect();
    let file = path.file_name().and_then(|n| n.to_str()).ok_or("Unreadable file name")?;
    let file = file.strip_suffix(".disabled").unwrap_or(file).to_owned();
    let found = (kind == Kind::Mod).then(|| jar::read(path)).flatten();
    let title = found.as_ref().map_or_else(|| file.trim_end_matches(".jar").trim_end_matches(".zip").to_owned(), |i| i.name.clone());
    let version = found.as_ref().and_then(|i| i.ids.first()).map(|(_, v)| v.clone()).unwrap_or_default();
    let item = Item { kind, file, on: true, title, version, size: bytes.len() as u64, sha1, ..Item::default() };
    if !cache(&item).exists() {
        fs::create_dir_all(game::root().join("cache")).and_then(|()| fs::write(cache(&item), &bytes)).map_err(text)?;
    }
    Ok(item)
}

/// Fills in Modrinth's details for files it knows.
fn recognise(items: &mut [Item]) -> Result<()> {
    let unknown: Vec<String> = items.iter().filter(|i| i.project.is_empty()).map(|i| i.sha1.clone()).collect();
    let found = modrinth::by_hash(&unknown)?;
    let projects = modrinth::projects(&found.values().map(|v| v.project_id.clone()).collect::<Vec<_>>())?;
    for i in items.iter_mut().filter(|i| i.project.is_empty()) {
        let Some(v) = found.get(&i.sha1) else { continue };
        i.project.clone_from(&v.project_id);
        i.version_id.clone_from(&v.id);
        i.version.clone_from(&v.version_number);
        i.url = v.files.iter().find(|f| f.hashes.sha1 == i.sha1).map(|f| f.url.clone()).unwrap_or_default();
        if let Some(p) = projects.iter().find(|p| p.id == v.project_id) {
            i.title.clone_from(&p.title);
            i.icon = p.icon_url.clone().unwrap_or_default();
            i.library = p.categories.iter().any(|c| c == "library");
        }
    }
    Ok(())
}

/// Kind by file: a jar with Fabric data is a mod, a zip with `shaders` is a shader, other zips are resource packs.
fn kind_of(path: &Path) -> Option<Kind> {
    let extension = path.extension()?.to_str()?.to_lowercase();
    if extension == "jar" {
        return jar::read(path).map(|_| Kind::Mod);
    }
    let zip = zip::ZipArchive::new(fs::File::open(path).ok()?).ok()?;
    let names: Vec<String> = zip.file_names().filter_map(|n| Some(n.ok()?.into_owned())).collect();
    let shader = names.iter().any(|n| n.starts_with("shaders/") || n.contains("/shaders/")) && !names.iter().any(|n| n == "pack.mcmeta");
    (extension == "zip").then_some(if shader { Kind::Shader } else { Kind::ResourcePack })
}

pub fn add_file(folder: &str, pack: &mut PackFile, path: &Path) -> Result<Change> {
    let name = path.file_name().unwrap_or_default().to_string_lossy();
    let kind = kind_of(path).ok_or(format!("{name} is not a Fabric mod, resource pack or shader"))?;
    let mut new = [own_file(path, kind)?];
    // Without a connection the file is still added, only without its picture.
    let _ = recognise(&mut new);
    let [new] = new;
    let mut items: Vec<Item> = pack.items.iter().filter(|i| i.file != new.file && (new.project.is_empty() || i.project != new.project)).cloned().collect();
    let title = new.title.clone();
    items.push(new);
    edit(folder, pack, items, true)?;
    Ok(Change { done: vec![title], kept: Vec::new() })
}

/// Lists the files of a game folder that `known` does not cover.
fn unlisted(dir: &Path, known: &[Item]) -> Result<Vec<Item>> {
    let mut out = Vec::new();
    for kind in Kind::ALL {
        for e in fs::read_dir(dir.join(kind.folder())).into_iter().flatten().flatten() {
            let name = e.file_name().to_string_lossy().into_owned();
            let plain = name.strip_suffix(".disabled").unwrap_or(&name).to_owned();
            let wanted = plain.ends_with(if kind == Kind::Mod { ".jar" } else { ".zip" });
            if wanted && e.path().is_file() && !known.iter().any(|i| i.kind == kind && i.file == plain) {
                out.push(Item { on: plain == name, ..own_file(&e.path(), kind)? });
            }
        }
    }
    Ok(out)
}

/// Picks up files the player put into or took out of the folder by hand.
pub fn sync(folder: &str, pack: &mut PackFile) -> Result<bool> {
    let dir = game::pack_dir(folder);
    let before = pack.items.clone();
    pack.items.retain(|i| on_disk(&dir, i, true).exists() || on_disk(&dir, i, false).exists());
    for i in &mut pack.items {
        i.on = on_disk(&dir, i, true).exists();
    }
    let mut new = unlisted(&dir, &pack.items)?;
    let _ = recognise(&mut new);
    pack.items.extend(new);
    let changed = pack.items != before;
    if changed {
        save(folder, pack)?;
    }
    Ok(changed)
}

/// Every pack Loom could start from: its own and those of other launchers.
pub fn sources() -> Vec<Source> {
    let own = all().into_iter().map(|(folder, p)| Source { title: p.title, origin: "Loom".into(), version: p.version, dir: game::pack_dir(&folder), shared: None, items: p.items });
    own.chain(crate::import::launchers()).collect()
}

/// Completes a source from another launcher: finds downloads, titles and files that were added by hand.
pub fn complete(source: &mut Source) -> Result<()> {
    let ids: Vec<String> = source.items.iter().filter(|i| i.url.is_empty() && !i.version_id.is_empty()).map(|i| i.version_id.clone()).collect();
    for v in modrinth::versions_by_id(&ids)? {
        if let Some(i) = source.items.iter_mut().find(|i| i.version_id == v.id)
            && let Some(new) = from_version(i.kind, &v, i)
        {
            *i = new;
        }
    }
    let projects = modrinth::projects(&source.items.iter().map(|i| i.project.clone()).filter(|p| !p.is_empty()).collect::<Vec<_>>())?;
    for i in &mut source.items {
        if let Some(p) = projects.iter().find(|p| p.id == i.project) {
            i.title.clone_from(&p.title);
            i.icon = p.icon_url.clone().unwrap_or_default();
            i.library = p.categories.iter().any(|c| c == "library");
        }
    }
    let mut more = unlisted(&source.dir, &source.items)?;
    recognise(&mut more)?;
    source.items.extend(more.into_iter().filter(|m| m.project.is_empty() || !projects.iter().any(|p| p.id == m.project)));
    source.items.retain(|i| !i.sha1.is_empty());
    Ok(())
}

/// Moves a pack to the recycle bin.
pub fn delete(folder: &str) -> Result<()> {
    trash::delete(game::pack_dir(folder)).map_err(|e| format!("Could not delete the pack: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    /// Writes a small mod into the cache and returns its item.
    fn fake(id: &str, version: &str, depends: &str, breaks: &str) -> Item {
        let path = std::env::temp_dir().join(format!("loom-{}-{id}-{version}.jar", std::process::id()));
        let mut zip = zip::ZipWriter::new(fs::File::create(&path).unwrap());
        zip.start_file("fabric.mod.json", zip::write::SimpleFileOptions::default()).unwrap();
        write!(zip, r#"{{"id":"{id}","version":"{version}","name":"{id}","depends":{{{depends}}},"breaks":{{{breaks}}}}}"#).unwrap();
        zip.finish().unwrap();
        let item = own_file(&path, Kind::Mod).unwrap();
        fs::remove_file(path).unwrap();
        item
    }
    fn library(item: Item) -> Item {
        Item { library: true, ..item }
    }
    /// A pack with these items on disk.
    fn pack(name: &str, items: Vec<Item>) -> (String, PackFile) {
        let folder = free_folder(name);
        apply(&game::pack_dir(&folder), &[], &items, &|_, _| true).unwrap();
        (folder, PackFile { title: name.into(), version: "26.3".into(), items, ..PackFile::default() })
    }
    fn on(pack: &PackFile) -> Vec<&str> {
        pack.items.iter().filter(|i| i.on).map(|i| i.title.as_str()).collect()
    }
    fn files(folder: &str) -> Vec<String> {
        let mut names: Vec<String> = fs::read_dir(game::pack_dir(folder).join("mods"))
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .map(|n| n.split_once('-').unwrap().1.split_once('-').unwrap().1.to_owned())
            .collect();
        names.sort();
        names
    }

    #[test]
    fn switching_off_keeps_the_file_and_takes_dependants_along() {
        let (folder, mut p) = pack("switch", vec![library(fake("lib", "1", "", "")), fake("user", "1", r#""lib":"*""#, ""), library(fake("culling", "1", "", ""))]);
        assert_eq!(switch(&folder, &mut p, 0, false).unwrap().done, ["user"]);
        assert_eq!((on(&p), files(&folder)), (vec!["culling"], vec!["culling-1.jar".into(), "lib-1.jar.disabled".into(), "user-1.jar.disabled".into()]));
        assert_eq!(switch(&folder, &mut p, 1, true).unwrap().done, ["lib"]);
        assert_eq!(on(&p), ["lib", "user", "culling"]);
        // The library goes with its last user, a mod that only calls itself a library stays.
        assert_eq!(switch(&folder, &mut p, 1, false).unwrap().done, ["lib"]);
        assert_eq!(on(&p), ["culling"]);
    }

    /// December 2026: Sodium's update would have broken More Culling.
    #[test]
    fn an_update_that_breaks_something_is_left_out_and_undo_restores_the_rest() {
        let (folder, mut p) = pack("update", vec![fake("sodium", "0.9.3", "", ""), fake("moreculling", "1.9.0", "", ""), fake("other", "1", "", "")]);
        let new = [(0, fake("sodium", "0.9.4", "", r#""moreculling":"<1.9.2""#)), (2, fake("other", "2", "", ""))];
        let change = update(&folder, &mut p, &new, "0.20.1").unwrap();
        assert_eq!((change.done, change.kept), (vec!["other".to_owned()], vec!["sodium".to_owned()]));
        assert_eq!(files(&folder), ["moreculling-1.9.0.jar", "other-2.jar", "sodium-0.9.3.jar"]);
        undo(&folder, &mut p).unwrap();
        assert_eq!(files(&folder), ["moreculling-1.9.0.jar", "other-1.jar", "sodium-0.9.3.jar"]);
        // Together with the fitting More Culling it works.
        let both = [new[0].clone(), (1, fake("moreculling", "1.9.2", "", ""))];
        assert_eq!(update(&folder, &mut p, &both, "0.20.1").unwrap().kept, Vec::<String>::new());
    }

    #[test]
    fn a_new_pack_copies_settings_and_leaves_the_old_one_alone() {
        let (folder, p) = pack("old", vec![fake("a", "1", "", "")]);
        let dir = game::pack_dir(&folder);
        for (name, text) in [("options.txt", "fov:1"), ("config/a.json", "{}"), ("servers.dat", "s"), ("saves/w/level.dat", "w")] {
            fs::create_dir_all(dir.join(name).parent().unwrap()).unwrap();
            fs::write(dir.join(name), text).unwrap();
        }
        let source = Source { title: "old".into(), version: "26.3".into(), dir: dir.clone(), items: p.items, ..Source::default() };
        let take = Take { settings: true, mod_settings: true, packs: true, servers: true, worlds: false, client: false };
        let plan = plan(&source, "26.3", "0.20.1").unwrap();
        let new = game::pack_dir(&create("old", "26.3", "cherry", Some((&source, take)), plan, &|_, _| true).unwrap());
        assert!(new != dir && new.join("config/a.json").exists() && new.join("servers.dat").exists() && !new.join("saves").exists());
        fs::write(new.join("options.txt"), "fov:2").unwrap();
        assert_eq!(fs::read_to_string(dir.join("options.txt")).unwrap(), "fov:1");
        assert_eq!(fs::read_dir(new.join("mods")).unwrap().count(), 1);
    }

    #[test]
    fn a_duplicate_has_worlds_settings_and_island_of_its_own() {
        let (folder, p) = pack("twin", vec![Item { on: false, ..fake("twin", "1", "", "") }]);
        let dir = game::pack_dir(&folder);
        fs::create_dir_all(dir.join("saves/w")).unwrap();
        fs::write(dir.join("saves/w/level.dat"), "w").unwrap();
        fs::write(dir.join("island.txt"), "i").unwrap();
        let p = PackFile { island: "own".into(), memory: 6, account: "me".into(), ..p };
        let new = duplicate("twin copy", &folder, &p).unwrap();
        let (copy, there) = (load(&new).unwrap(), game::pack_dir(&new));
        assert_eq!((copy.title.as_str(), copy.island.as_str(), copy.memory, copy.account.as_str(), copy.items), ("twin copy", "own", 6, "me", p.items));
        assert!(new != folder && there.join("saves/w/level.dat").exists() && there.join("island.txt").exists());
    }

    #[test]
    fn a_source_can_keep_mod_settings_and_the_rest_in_two_folders() {
        let root = game::root().join("two");
        for (file, text) in [("own/config/a", "1"), ("own/options.txt", "wrong"), ("shared/options.txt", "right"), ("shared/config/b", "1")] {
            fs::create_dir_all(root.join(file).parent().unwrap()).unwrap();
            fs::write(root.join(file), text).unwrap();
        }
        let source = Source { dir: root.join("own"), shared: Some(root.join("shared")), ..Source::default() };
        take_over(&source, &root.join("to"), Take { settings: true, mod_settings: true, packs: false, servers: false, worlds: false, client: false }).unwrap();
        assert_eq!(fs::read_to_string(root.join("to/options.txt")).unwrap(), "right");
        assert!(root.join("to/config/a").exists() && !root.join("to/config/b").exists());
    }

    #[test]
    fn copied_settings_can_be_taken_back() {
        let (folder, _) = pack("target", Vec::new());
        let (dir, other) = (game::pack_dir(&folder), game::root().join("other"));
        for (base, text) in [(&dir, "mine"), (&other, "theirs")] {
            fs::create_dir_all(base.join("config")).unwrap();
            fs::write(base.join("options.txt"), text).unwrap();
            fs::write(base.join("config").join(text), text).unwrap();
        }
        let take = Take { settings: true, mod_settings: true, packs: false, servers: false, worlds: false, client: false };
        copy_settings(&folder, &Source { dir: other, ..Source::default() }, take).unwrap();
        assert_eq!(fs::read_to_string(dir.join("options.txt")).unwrap(), "theirs");
        restore_settings(&folder).unwrap();
        assert_eq!(fs::read_to_string(dir.join("options.txt")).unwrap(), "mine");
        assert!(dir.join("config/mine").exists() && !dir.join("config/theirs").exists() && !has_backup(&folder));
    }

    #[test]
    fn a_new_name_survives_an_install_that_was_still_running() {
        let now = PackFile { title: "New".into(), memory: 6, ..Default::default() };
        let done = PackFile { title: "Old".into(), items: vec![fake("merged", "1", "", "")], ..Default::default() };
        let pack = merge(now, done);
        assert_eq!((pack.title.as_str(), pack.memory, pack.items.len()), ("New", 6, 1));
    }

    #[test]
    fn files_added_or_removed_by_hand_are_noticed() {
        let (folder, mut p) = pack("sync", vec![fake("gone", "1", "", ""), fake("stays", "1", "", "")]);
        let mods = game::pack_dir(&folder).join("mods");
        fs::remove_file(mods.join(&p.items[0].file)).unwrap();
        fs::rename(mods.join(&p.items[1].file), mods.join(format!("{}.disabled", p.items[1].file))).unwrap();
        assert!(sync(&folder, &mut p).unwrap());
        assert_eq!((p.items.len(), p.items[0].title.as_str(), p.items[0].on), (1, "stays", false));
    }
}
