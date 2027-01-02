//! Connection to the Loom mod inside running games. Only this PC can connect, and only with the key the game was started with.
use crate::net::Result;
use serde_json::{Value, json};
use std::{
    io::{BufRead, BufReader, Read, Write},
    net::{Ipv4Addr, TcpListener, TcpStream},
    sync::{Arc, Mutex},
    time::Duration,
};
use windows_sys::Win32::Security::Cryptography::{BCRYPT_USE_SYSTEM_PREFERRED_RNG, BCryptGenRandom};

/// How long a stranger may take to say the key.
const HELLO: Duration = Duration::from_millis(if cfg!(test) { 300 } else { 5000 });

/// What a game tells Loom.
#[derive(Debug, PartialEq)]
pub enum Said {
    Connected,
    /// Wants to play as the account with this id.
    Switch(String),
    /// Plays as the account with this id from now on.
    Playing(String),
    /// Shows lyrics, or no longer does.
    Music(bool),
    /// Changed the settings file.
    Saved,
    /// Wants this picture in the clipboard.
    Copy(std::path::PathBuf),
}

/// One game's end of the connection.
#[derive(Clone, Default)]
pub struct Line(Arc<Mutex<Option<TcpStream>>>);

impl Line {
    /// Returns false if the game has no Loom mod or is gone.
    pub fn send(&self, message: &Value) -> bool {
        let mut line = self.0.lock().unwrap();
        let Some(stream) = line.as_mut() else { return false };
        let sent = stream.write_all(format!("{message}\n").as_bytes()).is_ok();
        if !sent {
            *line = None;
        }
        sent
    }
    pub fn is_open(&self) -> bool {
        self.0.lock().unwrap().is_some()
    }
}

fn key() -> Result<String> {
    let mut bytes = [0u8; 32];
    // SAFETY: the buffer is valid for its whole length.
    let status = unsafe { BCryptGenRandom(std::ptr::null_mut(), bytes.as_mut_ptr(), bytes.len() as u32, BCRYPT_USE_SYSTEM_PREFERRED_RNG) };
    if status == 0 { Ok(bytes.iter().map(|b| format!("{b:02x}")).collect()) } else { Err("Windows gave no random numbers".into()) }
}

/// Waits for one game in the background. Returns what it needs to find Loom, for its LOOM_BRIDGE variable.
pub fn open(line: &Line, hear: impl Fn(Said) + Send + 'static) -> Result<String> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let (key, line) = (key()?, line.clone());
    let address = format!("{port} {key}");
    std::thread::spawn(move || {
        // Others may knock first. They do not know the key and are sent away.
        while let Ok((stream, _)) = listener.accept() {
            if let Some(reader) = greet(&stream, &key) {
                drop(listener);
                *line.0.lock().unwrap() = Some(stream);
                hear(Said::Connected);
                listen(reader, &hear);
                *line.0.lock().unwrap() = None;
                return;
            }
        }
    });
    Ok(address)
}

fn greet(stream: &TcpStream, key: &str) -> Option<BufReader<TcpStream>> {
    stream.set_read_timeout(Some(HELLO)).ok()?;
    let mut reader = BufReader::new(stream.try_clone().ok()?);
    let hello = next(&mut reader)?;
    // On the reader's own handle: Windows keeps the limit for each of them, and a quiet game would be cut off.
    reader.get_ref().set_read_timeout(None).ok()?;
    (hello["key"] == key).then_some(reader)
}
/// One message. A line that never ends is not read to the end.
fn next(reader: &mut BufReader<TcpStream>) -> Option<Value> {
    let mut text = String::new();
    reader.by_ref().take(64 << 10).read_line(&mut text).ok()?;
    serde_json::from_str(&text).ok()
}
fn listen(mut reader: BufReader<TcpStream>, hear: &dyn Fn(Said)) {
    while let Some(m) = next(&mut reader) {
        let text = |k: &str| m[k].as_str().map(str::to_owned);
        if let Some(id) = text("switch") {
            hear(Said::Switch(id));
        } else if let Some(id) = text("playing") {
            hear(Said::Playing(id));
        } else if let Some(path) = text("copy") {
            hear(Said::Copy(path.into()));
        } else if let Some(yes) = m["music"].as_bool() {
            hear(Said::Music(yes));
        } else if m["saved"] == true {
            hear(Said::Saved);
        }
    }
}

pub fn accounts(list: &[crate::account::Account]) -> Value {
    json!({ "accounts": list.iter().map(|a| json!({ "name": a.name, "uuid": a.uuid, "expired": a.expired() })).collect::<Vec<_>>() })
}
pub fn session(a: &crate::account::Account) -> Value {
    json!({ "session": { "name": a.name, "uuid": a.uuid, "token": a.token } })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::mpsc;

    #[test]
    fn only_the_game_with_the_key_is_heard() {
        let (line, (tell, heard)) = (Line::default(), mpsc::channel());
        let address = open(&line, move |s| tell.send(s).unwrap()).unwrap();
        let (port, key) = address.split_once(' ').unwrap();
        let knock = |text: String| {
            let mut s = TcpStream::connect((Ipv4Addr::LOCALHOST, port.parse().unwrap())).unwrap();
            s.write_all(text.as_bytes()).unwrap();
            s
        };
        let mut stranger = knock("{\"key\":\"wrong\"}\n{\"switch\":\"x\"}\n".into());
        // Closed without an answer.
        assert_eq!(stranger.read(&mut [0; 8]).unwrap_or(0), 0);
        assert!(!line.send(&json!({ "settings": true })));
        let game = knock(format!("{{\"key\":\"{key}\"}}\n{{\"switch\":\"abc\"}}\n{{\"saved\":true}}\n"));
        let wait = Duration::from_secs(5);
        assert_eq!([heard.recv_timeout(wait).unwrap(), heard.recv_timeout(wait).unwrap(), heard.recv_timeout(wait).unwrap()], [Said::Connected, Said::Switch("abc".into()), Said::Saved]);
        assert!(line.send(&json!({ "settings": true })));
        let mut answer = String::new();
        let mut later = game.try_clone().unwrap();
        BufReader::new(game).read_line(&mut answer).unwrap();
        assert_eq!(answer, "{\"settings\":true}\n");
        // A game that has nothing to say for a while is still there.
        std::thread::sleep(HELLO * 3);
        later.write_all(b"{\"music\":true}\n").unwrap();
        assert_eq!(heard.recv_timeout(wait).expect("still connected"), Said::Music(true));
        assert!(line.is_open());
    }
}
