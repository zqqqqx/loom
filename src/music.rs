//! What Spotify plays, read from the media controls of Windows, and the lyrics for it from LRCLIB. Only runs while a game wants lyrics.
use crate::{bridge::Line, net::AGENT};
use serde_json::{Value, json};
use std::{
    sync::{LazyLock, Mutex},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use windows::{
    Media::Control::{
        GlobalSystemMediaTransportControlsSession as Player, GlobalSystemMediaTransportControlsSessionManager as Manager, GlobalSystemMediaTransportControlsSessionPlaybackStatus as Status,
    },
    Storage::Streams::DataReader,
};

const API: &str = "https://lrclib.net/api";
/// The game corrects small differences on its own, only a jump is worth a message.
const JUMP: i64 = 250;

#[derive(Clone, PartialEq, Debug)]
struct Track {
    title: String,
    artist: String,
    album: String,
    length: i64,
}
#[derive(Clone, Copy)]
struct Place {
    at: i64,
    playing: bool,
    read: Instant,
}
impl Place {
    fn now(&self) -> i64 {
        self.at + if self.playing { self.read.elapsed().as_millis() as i64 } else { 0 }
    }
}

#[derive(Default)]
struct Hub {
    games: Vec<(u64, Line)>,
    running: bool,
    /// Somebody new only knows where the song was when it began.
    joined: bool,
    /// What a game that joins later has to know: the song, and its lyrics.
    song: Option<Value>,
    lyrics: Option<Value>,
}
static HUB: LazyLock<Mutex<Hub>> = LazyLock::new(Mutex::default);

/// A game switched lyrics on or off.
pub fn want(id: u64, line: &Line, yes: bool) {
    let mut hub = HUB.lock().unwrap();
    hub.games.retain(|(g, _)| *g != id);
    if !yes {
        return;
    }
    for message in [&hub.song, &hub.lyrics].into_iter().flatten() {
        line.send(message);
    }
    hub.games.push((id, line.clone()));
    hub.joined = true;
    if !hub.running {
        hub.running = true;
        std::thread::spawn(watch);
    }
}
fn tell(message: &Value) {
    HUB.lock().unwrap().games.iter().for_each(|(_, line)| _ = line.send(message));
}

fn watch() {
    let mut manager = None;
    let (mut before, mut place): (Option<Track>, Option<Place>) = (None, None);
    loop {
        let joined = {
            let mut hub = HUB.lock().unwrap();
            hub.games.retain(|(_, line)| line.is_open());
            if hub.games.is_empty() {
                *hub = Hub::default();
                return;
            }
            std::mem::take(&mut hub.joined)
        };
        if manager.is_none() {
            manager = Manager::RequestAsync().and_then(|m| m.join()).ok();
        }
        let now = manager.as_ref().and_then(spotify).and_then(|p| Some((state(&p)?, p)));
        match now {
            None if before.is_some() || place.is_some() => {
                (before, place) = (None, None);
                let gone = json!({ "song": null });
                let mut hub = HUB.lock().unwrap();
                (hub.song, hub.lyrics) = (Some(gone.clone()), None);
                drop(hub);
                tell(&gone);
            }
            None => {}
            Some(((track, fresh), player)) => {
                let changed = before.as_ref() != Some(&track);
                let jumped = joined || place.is_none_or(|p| p.playing != fresh.playing || (p.now() - fresh.now()).abs() > JUMP);
                if changed {
                    // The cover arrives a little later than the name of the song.
                    std::thread::sleep(Duration::from_millis(250));
                    let cover = cover(&player);
                    let song = json!({ "song": { "title": track.title, "artist": track.artist, "length": track.length, "at": fresh.now(), "playing": fresh.playing,
                        "colors": cover.as_ref().map(|c| c.1), "cover": cover.as_ref().map(|c| base64(&c.0)) } });
                    let mut hub = HUB.lock().unwrap();
                    (hub.song, hub.lyrics) = (Some(song.clone()), None);
                    drop(hub);
                    tell(&song);
                    before = Some(track.clone());
                    std::thread::spawn(move || find(&track));
                } else if jumped {
                    let moved = json!({ "at": fresh.now(), "playing": fresh.playing });
                    if let Some(song) = HUB.lock().unwrap().song.as_mut() {
                        song["song"]["at"] = moved["at"].clone();
                        song["song"]["playing"] = moved["playing"].clone();
                    }
                    tell(&moved);
                }
                if changed || jumped {
                    place = Some(fresh);
                }
            }
        }
        std::thread::sleep(Duration::from_millis(400));
    }
}

/// Only Spotify. What runs in a browser is nobody's business.
fn spotify(manager: &Manager) -> Option<Player> {
    manager.GetSessions().ok()?.into_iter().find(|p| p.SourceAppUserModelId().is_ok_and(|id| id.to_string().to_lowercase().contains("spotify")))
}
fn state(p: &Player) -> Option<(Track, Place)> {
    let about = p.TryGetMediaPropertiesAsync().ok()?.join().ok()?;
    let line = p.GetTimelineProperties().ok()?;
    let playing = p.GetPlaybackInfo().ok()?.PlaybackStatus().ok()? == Status::Playing;
    let track = Track { title: about.Title().ok()?.to_string(), artist: about.Artist().ok()?.to_string(), album: about.AlbumTitle().ok()?.to_string(), length: line.EndTime().ok()?.Duration / 10_000 };
    if track.title.trim().is_empty() {
        return None;
    }
    let mut at = line.Position().ok()?.Duration / 10_000;
    // Spotify only says now and then where it is, and when that was. In hundreds of nanoseconds since 1601.
    let said = line.LastUpdatedTime().ok()?.UniversalTime / 10_000 - 11_644_473_600_000;
    let now = SystemTime::now().duration_since(UNIX_EPOCH).ok()?.as_millis() as i64;
    if playing && said > 0 {
        at += (now - said).max(0);
    }
    if track.length > 0 {
        at = at.min(track.length);
    }
    Some((track, Place { at, playing, read: Instant::now() }))
}

/// The cover as a small PNG, and its two strongest colors.
fn cover(p: &Player) -> Option<(Vec<u8>, [u32; 2])> {
    let stream = p.TryGetMediaPropertiesAsync().ok()?.join().ok()?.Thumbnail().ok()?.OpenReadAsync().ok()?.join().ok()?;
    let size = u32::try_from(stream.Size().ok()?).ok().filter(|s| *s < 8 << 20)?;
    let reader = DataReader::CreateDataReader(&stream).ok()?;
    reader.LoadAsync(size).ok()?.join().ok()?;
    let mut bytes = vec![0; size as usize];
    reader.ReadBytes(&mut bytes).ok()?;
    let mut picture = image::load_from_memory(&bytes).ok()?;
    // Spotify puts its name below the cover and a border around it.
    if (picture.width(), picture.height()) == (300, 300) {
        picture = picture.crop_imm(33, 0, 234, 234);
    }
    let small = picture.resize_exact(96, 96, image::imageops::FilterType::Triangle).to_rgb8();
    let mut png = Vec::new();
    small.write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).ok()?;
    Some((png, colors(small.pixels().map(|p| p.0))))
}
/// The color that is strongest in a picture and another one that differs, both bright enough to read.
fn colors(pixels: impl Iterator<Item = [u8; 3]>) -> [u32; 2] {
    const PARTS: usize = 24;
    let mut sums = [[0.0f32; 4]; PARTS];
    for p in pixels {
        let [r, g, b] = p.map(|c| f32::from(c) / 255.0);
        let (most, least) = (r.max(g).max(b), r.min(g).min(b));
        let range = most - least;
        if range < 0.08 {
            continue;
        }
        let hue = if most == r { (g - b) / range } else if most == g { 2.0 + (b - r) / range } else { 4.0 + (r - g) / range }.rem_euclid(6.0);
        let weight = range * range / most * most.sqrt();
        let part = &mut sums[(hue / 6.0 * PARTS as f32) as usize % PARTS];
        for (sum, c) in part.iter_mut().zip([r, g, b, 1.0]) {
            *sum += c * weight;
        }
    }
    let strongest = |far: &dyn Fn(usize) -> bool| (0..PARTS).filter(|i| sums[*i][3] > 0.5 && far(*i)).max_by(|a, b| sums[*a][3].total_cmp(&sums[*b][3]));
    let bright = |i: usize| {
        let [r, g, b, n] = sums[i];
        let c = [r / n, g / n, b / n];
        let most = c[0].max(c[1]).max(c[2]);
        // Full light, and a little white so that it stays readable.
        c.map(|v| (v / most * 0.78 + 0.22) * 255.0).iter().fold(0, |all, v| all << 8 | *v as u32)
    };
    let Some(first) = strongest(&|_| true) else { return [0xFF_FFFF, 0xC8_D2E6] };
    let second = strongest(&|i| {
        let d = i.abs_diff(first);
        d.min(PARTS - d) >= 3
    });
    [bright(first), second.map_or(0xFF_FFFF, bright)]
}
fn base64(bytes: &[u8]) -> String {
    const LETTERS: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len() * 4 / 3 + 4);
    for part in bytes.chunks(3) {
        let n = part.iter().fold(0u32, |n, b| n << 8 | u32::from(*b)) << (8 * (3 - part.len()));
        for i in 0..4 {
            out.push(if i <= part.len() { LETTERS[(n >> (18 - 6 * i)) as usize & 63] as char } else { '=' });
        }
    }
    out
}

fn find(track: &Track) {
    // Once more after a while, the page may just be busy.
    let lines = lyrics(track).or_else(|()| {
        std::thread::sleep(Duration::from_secs(3));
        lyrics(track)
    });
    let message = match lines {
        Ok(lines) => json!({ "lyrics": lines }),
        Err(()) => json!({ "lyrics": null }),
    };
    let mut hub = HUB.lock().unwrap();
    // The next song may have started in the meantime.
    if hub.song.as_ref().is_some_and(|s| s["song"]["title"] == *track.title && s["song"]["artist"] == *track.artist) {
        hub.lyrics = Some(message.clone());
        drop(hub);
        tell(&message);
    }
}
/// The name without "- Remastered 2011" or "(feat. Somebody)".
fn plain(title: &str) -> &str {
    let end = [" - ", " – ", " (", " ["].iter().filter_map(|s| title.find(s)).filter(|i| *i > 0).min();
    title[..end.unwrap_or(title.len())].trim()
}
fn first(artist: &str) -> &str {
    artist.split([',', ';']).next().unwrap_or_default().trim()
}
/// Empty if nobody wrote them down with times. An error only if the page could not be asked.
fn lyrics(t: &Track) -> Result<Vec<Value>, ()> {
    let seconds = t.length / 1000;
    let ask = |path: &str, with: &[(&str, &str)]| -> Result<Value, ()> {
        let mut request = AGENT.get(format!("{API}/{path}"));
        for (k, v) in with {
            request = request.query(k, v);
        }
        match crate::net::read(request.call()) {
            Ok((200, body)) => Ok(body),
            Ok((400 | 404, _)) => Ok(Value::Null),
            _ => Err(()),
        }
    };
    let synced = |v: &Value| v["syncedLyrics"].as_str().map(parse).filter(|l| !l.is_empty());
    let exact = ask("get", &[("track_name", &t.title), ("artist_name", first(&t.artist)), ("album_name", &t.album), ("duration", &seconds.to_string())])?;
    if let Some(found) = synced(&exact) {
        return Ok(found);
    }
    let all = ask("search", &[("track_name", plain(&t.title)), ("artist_name", first(&t.artist))])?;
    // Another recording has other times, so the length has to fit.
    let off = |v: &Value| (v["duration"].as_f64().unwrap_or(-99.0) - seconds as f64).abs();
    let mut list: Vec<&Value> = all.as_array().into_iter().flatten().filter(|v| off(v) < 4.0).collect();
    list.sort_by(|a, b| off(a).total_cmp(&off(b)));
    Ok(list.into_iter().find_map(synced).unwrap_or_default())
}

/// `1:02.5` in milliseconds.
fn time(text: &str) -> Option<i64> {
    let (minutes, seconds) = text.split_once(':')?;
    let seconds: f64 = seconds.replace(':', ".").parse().ok().filter(|s| (0.0..60.0).contains(s))?;
    Some(minutes.trim().parse::<u16>().ok()? as i64 * 60_000 + (seconds * 1000.0).round() as i64)
}
/// Lines like `[00:12.30] Hello <00:12.80> world`, in order. A line gives its time and text, and the times of its words if they are known.
fn parse(text: &str) -> Vec<Value> {
    let mut out: Vec<(i64, String, Vec<i64>)> = Vec::new();
    for mut line in text.lines().map(str::trim) {
        let mut starts = Vec::new();
        while let Some((stamp, rest)) = line.strip_prefix('[').and_then(|l| l.split_once(']')) {
            let Some(t) = time(stamp) else { break };
            starts.push(t);
            line = rest.trim_start();
        }
        let Some(start) = starts.first().copied() else { continue };
        let (mut words, mut times, mut at, mut known) = (Vec::new(), Vec::new(), start, false);
        for (i, part) in line.split('<').enumerate() {
            let text = match part.split_once('>') {
                Some((stamp, rest)) if i > 0 && let Some(t) = time(stamp) => {
                    (at, known) = (t, true);
                    rest
                }
                _ => part,
            };
            for w in text.split_whitespace() {
                words.push(w);
                times.push(at);
            }
        }
        // A chorus that comes again has more than one time.
        for s in starts {
            out.push((s, words.join(" "), if known { times.iter().map(|t| t - start + s).collect() } else { Vec::new() }));
        }
    }
    out.sort_by_key(|l| l.0);
    out.into_iter().map(|(at, text, times)| json!([at, text, times])).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lines_get_their_times_and_come_in_order() {
        let lines = parse("[ar: Somebody]\n[00:20.5][00:05.25] Chorus here\r\n[00:01.00]<00:01.00> One <00:01.50> two three\n[00:09.1]\nno time\n[99:99.00] broken");
        assert_eq!(json!(lines), json!([[1000, "One two three", [1000, 1500, 1500]], [5250, "Chorus here", []], [9100, "", []], [20500, "Chorus here", []]]));
    }

    #[test]
    fn names_are_searched_without_their_extras() {
        assert_eq!([plain("Song - Remastered 2011"), plain("Song (feat. Me) [Live]"), plain("(I Can't)"), first("A, B")], ["Song", "Song", "(I Can't)", "A"]);
    }

    #[test]
    fn a_cover_gives_two_different_readable_colors() {
        let picture = std::iter::repeat_n([120, 10, 10], 600).chain(std::iter::repeat_n([10, 20, 90], 300)).chain(std::iter::repeat_n([128; 3], 5000));
        let [a, b] = colors(picture);
        assert!(a >> 16 == 255 && a & 255 < 110 && b & 255 == 255 && b >> 16 < 110, "{a:06x} {b:06x}");
        assert_eq!(colors(std::iter::repeat_n([0; 3], 50))[0], 0xFF_FFFF);
    }

    #[test]
    fn base64_is_padded() {
        assert_eq!([b"Man".as_slice(), b"Ma", b"M"].map(base64), ["TWFu", "TWE=", "TQ=="]);
    }

    /// Asks the real Spotify and the real page: `cargo test -- --ignored music`. Says only whether it worked.
    #[test]
    #[ignore = "needs Spotify and the internet"]
    fn spotify_and_the_page_answer() {
        let manager = Manager::RequestAsync().unwrap().join().unwrap();
        let Some(player) = spotify(&manager) else { return println!("Spotify is not open") };
        let (track, place) = state(&player).expect("a song");
        println!("playing {}, place known {}, cover {:?}", place.playing, place.now() > 0, cover(&player).map(|(p, c)| (p.len(), c)));
        println!("lines {:?}", lyrics(&track).map(|l| l.len()));
    }
    /// The whole way from a game's wish to its lyrics, over the real connection.
    #[test]
    #[ignore = "needs Spotify and the internet"]
    fn a_game_that_asks_gets_the_song() {
        use std::io::{BufRead, BufReader, Write};
        let line = Line::default();
        let own = line.clone();
        let address = crate::bridge::open(&line, move |said| {
            println!("heard {said:?}");
            if let crate::bridge::Said::Music(yes) = said {
                want(1, &own, yes);
            }
        })
        .unwrap();
        let (port, key) = address.split_once(' ').unwrap();
        let mut game = std::net::TcpStream::connect(("127.0.0.1", port.parse().unwrap())).unwrap();
        game.set_read_timeout(Some(Duration::from_secs(8))).unwrap();
        game.write_all(format!("{{\"key\":\"{key}\"}}\n{{\"music\":true}}\n").as_bytes()).unwrap();
        let mut reader = BufReader::new(game.try_clone().unwrap());
        for _ in 0..3 {
            let mut text = String::new();
            match reader.read_line(&mut text) {
                Ok(0) => panic!("closed"),
                Ok(n) => {
                    let m: Value = serde_json::from_str(&text).unwrap();
                    println!("got {n} bytes: {:?}, lines {:?}", m.as_object().unwrap().keys().collect::<Vec<_>>(), m["lyrics"].as_array().map(Vec::len));
                }
                Err(e) => println!("nothing more: {e}"),
            }
        }
        assert!(line.is_open());
    }
    /// Plays the launcher for a game in a test: writes the address into the file LOOM_LIVE and answers for two minutes.
    #[test]
    #[ignore = "waits for a game"]
    fn stand_in_for_the_launcher() {
        let line = Line::default();
        let own = line.clone();
        let address = crate::bridge::open(&line, move |said| {
            if let crate::bridge::Said::Music(yes) = said {
                want(1, &own, yes);
            }
        })
        .unwrap();
        std::fs::write(std::env::var("LOOM_LIVE").unwrap(), address).unwrap();
        std::thread::sleep(Duration::from_secs(120));
    }
    #[test]
    #[ignore = "needs the internet"]
    fn the_page_knows_a_famous_song() {
        let t = Track { title: "Midnight City - Remastered".into(), artist: "M83, Somebody".into(), album: String::new(), length: 244_000 };
        assert!(lyrics(&t).unwrap().len() > 10);
    }
}
