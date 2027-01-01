//! What a mod file says about itself: what it needs, what it breaks, and Fabric's rules for version ranges.
use crate::net::AGENT;
use serde_json::Value;
use std::{
    cmp::Ordering,
    collections::HashMap,
    io::{Read, Seek, SeekFrom},
    path::Path,
};

/// `1.2.3-beta.1+build` as comparable parts. Build data does not count.
#[derive(Clone, PartialEq, Debug)]
struct Version {
    numbers: Vec<u64>,
    /// None for a release. An empty one is lower than every other pre-release.
    pre: Option<Vec<String>>,
}

impl Version {
    fn parse(text: &str) -> Option<Self> {
        let text = text.split('+').next()?;
        let (numbers, pre) = text.split_once('-').map_or((text, None), |(n, p)| (n, Some(p)));
        let numbers = numbers.split('.').map(|n| n.parse().ok()).collect::<Option<Vec<u64>>>()?;
        let pre = pre.map(|p| p.split('.').filter(|s| !s.is_empty()).map(str::to_owned).collect());
        Some(Self { numbers, pre })
    }
    fn number(&self, i: usize) -> u64 {
        self.numbers.get(i).copied().unwrap_or(0)
    }
    fn compare(&self, other: &Self) -> Ordering {
        let length = self.numbers.len().max(other.numbers.len());
        let numbers = (0..length).map(|i| self.number(i).cmp(&other.number(i))).find(|o| o.is_ne());
        numbers.unwrap_or_else(|| match (&self.pre, &other.pre) {
            (None, None) => Ordering::Equal,
            (None, Some(_)) => Ordering::Greater,
            (Some(_), None) => Ordering::Less,
            (Some(a), Some(b)) => {
                let part = |a: &String, b: &String| match (a.parse::<u64>(), b.parse::<u64>()) {
                    (Ok(a), Ok(b)) => a.cmp(&b),
                    (Ok(_), Err(_)) => Ordering::Less,
                    (Err(_), Ok(_)) => Ordering::Greater,
                    _ => a.cmp(b),
                };
                a.iter().zip(b).map(|(a, b)| part(a, b)).find(|o| o.is_ne()).unwrap_or(a.len().cmp(&b.len()))
            }
        })
    }
}

fn one_matches(rule: &str, version: &str) -> bool {
    if rule == "*" {
        return true;
    }
    let (operator, wanted) = [">=", "<=", ">", "<", "=", "~", "^"].iter().find_map(|o| rule.strip_prefix(o).map(|r| (*o, r))).unwrap_or(("", rule));
    let Some(v) = Version::parse(version) else { return wanted == version };
    let core = wanted.split(['-', '+']).next().unwrap_or(wanted);
    if let Some(at) = core.split('.').position(|p| matches!(p, "x" | "X" | "*")) {
        return core.split('.').take(at).enumerate().all(|(i, p)| p.parse() == Ok(v.number(i)));
    }
    let Some(w) = Version::parse(wanted) else { return wanted == version };
    let order = v.compare(&w);
    match operator {
        ">=" => order.is_ge(),
        "<=" => order.is_le(),
        ">" => order.is_gt(),
        "<" => order.is_lt(),
        "~" => order.is_ge() && v.number(0) == w.number(0) && v.number(1) == w.number(1),
        "^" => order.is_ge() && v.number(0) == w.number(0),
        _ => order.is_eq(),
    }
}

/// Whether `version` fits one of the ranges. Parts separated by spaces must all fit.
pub fn matches(ranges: &[String], version: &str) -> bool {
    ranges.iter().any(|r| r.split_whitespace().all(|rule| one_matches(rule, version)))
}

/// A mod ID with the version ranges wanted or refused.
pub type Rules = Vec<(String, Vec<String>)>;

#[derive(Clone, Default, Debug, PartialEq)]
pub struct Info {
    /// The mod itself first, then everything it brings along, each with its version.
    pub ids: Vec<(String, String)>,
    pub name: String,
    pub depends: Rules,
    pub breaks: Rules,
}

impl Info {
    pub fn version_of(&self, id: &str) -> Option<&str> {
        self.ids.iter().find(|(i, _)| i == id).map(|(_, v)| v.as_str())
    }
}

fn rules(v: &Value) -> Rules {
    let ranges = |v: &Value| match v {
        Value::String(s) => vec![s.clone()],
        Value::Array(a) => a.iter().filter_map(|s| s.as_str().map(str::to_owned)).collect(),
        _ => vec!["*".into()],
    };
    v.as_object().into_iter().flatten().map(|(id, r)| (id.clone(), ranges(r))).collect()
}

/// `limit` leaves out larger files inside, which only hold natives and the like.
fn read_zip<R: Read + Seek>(file: R, depth: u32, limit: u64) -> Option<Info> {
    let mut zip = zip::ZipArchive::new(file).ok()?;
    let mut text = Vec::new();
    zip.by_name("fabric.mod.json").ok()?.read_to_end(&mut text).ok()?;
    // Some mods have raw line breaks inside texts, which strict JSON refuses.
    text.iter_mut().filter(|b| **b < 32).for_each(|b| *b = b' ');
    let json: Value = serde_json::from_slice(&text).ok()?;
    let (id, version) = (json["id"].as_str()?.to_owned(), json["version"].as_str().unwrap_or("0").to_owned());
    let provided = json["provides"].as_array().into_iter().flatten().filter_map(|p| p.as_str());
    let mut ids: Vec<(String, String)> = std::iter::once(id.as_str()).chain(provided).map(|i| (i.to_owned(), version.clone())).collect();
    if depth < 4 {
        for inner in json["jars"].as_array().into_iter().flatten().filter_map(|j| j["file"].as_str()) {
            let mut bytes = Vec::new();
            if zip.by_name(inner).is_ok_and(|mut f| f.compressed_size() <= limit && f.read_to_end(&mut bytes).is_ok())
                && let Some(info) = read_zip(std::io::Cursor::new(bytes), depth + 1, limit)
            {
                ids.extend(info.ids);
            }
        }
    }
    Some(Info { ids, name: json["name"].as_str().unwrap_or(&id).to_owned(), depends: rules(&json["depends"]), breaks: rules(&json["breaks"]) })
}

/// None if the file is not a Fabric mod.
pub fn read(path: &Path) -> Option<Info> {
    read_zip(std::io::BufReader::new(std::fs::File::open(path).ok()?), 0, u64::MAX)
}

/// A file on a web server that is read in pieces, so that only the needed ones are downloaded.
struct Remote<'a> {
    url: &'a str,
    size: u64,
    at: u64,
    pieces: HashMap<u64, Vec<u8>>,
}
const PIECE: u64 = 128 << 10;

impl Read for Remote<'_> {
    fn read(&mut self, out: &mut [u8]) -> std::io::Result<usize> {
        if self.at >= self.size {
            return Ok(0);
        }
        let number = self.at / PIECE;
        if !self.pieces.contains_key(&number) {
            let (from, to) = (number * PIECE, ((number + 1) * PIECE).min(self.size) - 1);
            let mut answer = AGENT.get(self.url).header("Range", format!("bytes={from}-{to}")).call().map_err(std::io::Error::other)?;
            if answer.status() != 206 {
                return Err(std::io::Error::other("the server does not send parts"));
            }
            let piece = answer.body_mut().read_to_vec().map_err(std::io::Error::other)?;
            if piece.len() as u64 != to - from + 1 {
                return Err(std::io::ErrorKind::UnexpectedEof.into());
            }
            self.pieces.insert(number, piece);
        }
        let piece = &self.pieces[&number][(self.at % PIECE) as usize..];
        let n = piece.len().min(out.len());
        out[..n].copy_from_slice(&piece[..n]);
        self.at += n as u64;
        Ok(n)
    }
}
impl Seek for Remote<'_> {
    fn seek(&mut self, to: SeekFrom) -> std::io::Result<u64> {
        let at = match to {
            SeekFrom::Start(n) => Some(n),
            SeekFrom::End(n) => self.size.checked_add_signed(n),
            SeekFrom::Current(n) => self.at.checked_add_signed(n),
        };
        self.at = at.ok_or(std::io::ErrorKind::InvalidInput)?;
        Ok(self.at)
    }
}

/// Reads what a mod says about itself without downloading all of it.
pub fn read_remote(url: &str, size: u64) -> Option<Info> {
    read_zip(Remote { url, size, at: 0, pieces: HashMap::new() }, 0, 2 << 20)
}

#[derive(Clone, PartialEq, Debug)]
pub enum Problem {
    /// Does not run on this Minecraft version.
    Game,
    /// Needs this mod ID, which is missing or has the wrong version.
    Needs(String),
    /// Does not work together with the mod at this index.
    Breaks(usize),
}

/// Checks mods against each other and the game, like Fabric does at the start. Returns index and problem.
pub fn check(mods: &[&Info], minecraft: &str, loader: &str) -> Vec<(usize, Problem)> {
    let mut out = Vec::new();
    for (i, m) in mods.iter().enumerate() {
        for (id, ranges) in &m.depends {
            let fits = match id.as_str() {
                "minecraft" => matches(ranges, minecraft),
                "fabricloader" | "fabric-loader" => matches(ranges, loader),
                // Java is always the one Mojang ships for this version, MixinExtras is part of the loader.
                "java" | "mixinextras" => true,
                _ => mods.iter().filter_map(|o| o.version_of(id)).any(|v| matches(ranges, v)),
            };
            if !fits {
                out.push((i, if id == "minecraft" { Problem::Game } else { Problem::Needs(id.clone()) }));
            }
        }
        for (id, ranges) in &m.breaks {
            if id == "minecraft" && matches(ranges, minecraft) {
                out.push((i, Problem::Game));
            }
            let other = mods.iter().enumerate().find(|(j, o)| *j != i && o.version_of(id).is_some_and(|v| matches(ranges, v)));
            out.extend(other.map(|(j, _)| (i, Problem::Breaks(j))));
        }
    }
    out
}

#[cfg(test)]
pub mod tests {
    use super::*;

    fn fits(range: &str, version: &str) -> bool {
        matches(&[range.to_owned()], version)
    }

    #[test]
    fn exact_versions_do_not_include_the_next_patch() {
        assert!(fits("26.4", "26.4") && !fits("26.4", "26.4.1"));
        assert!(fits("~26.4", "26.4.1") && !fits("~26.4", "26.5"));
        assert!(fits("26.4.x", "26.4.1") && fits("26.4.x", "26.4") && !fits("26.4.x", "26.3"));
        assert!(fits(">=26.4 <26.5", "26.4.1") && !fits(">=26.4 <26.5", "26.5"));
        assert!(fits(">=26.4-", "26.4-pre.1") && !fits(">=26.4", "26.4-pre.1"));
        assert!(fits("^1.2", "1.9.0+fabric") && !fits("^1.2", "2.0"));
        assert!(fits("*", "anything") && fits("odd-version", "odd-version"));
        assert!(matches(&["26.3".into(), "26.4.1".into()], "26.4.1"));
    }

    #[test]
    fn beta_numbers_compare_as_numbers() {
        assert!(fits(">=1.0-beta.2", "1.0-beta.10") && fits(">1.0-beta.10", "1.0") && !fits(">=1.0-beta.2", "1.0-alpha.9"));
    }

    pub fn info(id: &str, version: &str, depends: &[(&str, &str)], breaks: &[(&str, &str)]) -> Info {
        let list = |l: &[(&str, &str)]| l.iter().map(|(i, r)| ((*i).to_owned(), vec![(*r).to_owned()])).collect();
        Info { ids: vec![(id.into(), version.into())], name: id.into(), depends: list(depends), breaks: list(breaks) }
    }

    /// The real case from December 2026: the new Sodium refuses the old More Culling.
    #[test]
    fn sodium_and_old_more_culling_are_found_before_the_start() {
        let sodium = info("sodium", "0.9.4+mc26.3", &[("minecraft", "26.3")], &[("moreculling", "<1.9.2")]);
        let old = info("moreculling", "1.9.0", &[("cloth-config", "*")], &[]);
        let new = info("moreculling", "1.9.2", &[], &[]);
        assert_eq!(check(&[&sodium, &old], "26.3", "0.20.1"), [(0, Problem::Breaks(1)), (1, Problem::Needs("cloth-config".into()))]);
        assert_eq!(check(&[&sodium, &new], "26.3", "0.20.1"), []);
        assert_eq!(check(&[&sodium], "26.4.1", "0.20.1"), [(0, Problem::Game)]);
    }
}
