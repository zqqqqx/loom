//! Web requests and verified downloads.
use serde_json::Value;
use sha1::{Digest, Sha1};
use std::{
    fs,
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::{
        LazyLock, Mutex,
        atomic::{AtomicU64, AtomicUsize, Ordering},
    },
    time::Duration,
};

pub type Result<T> = std::result::Result<T, String>;

pub static AGENT: LazyLock<ureq::Agent> = LazyLock::new(|| {
    ureq::Agent::config_builder()
        .user_agent(concat!("zqqqqx/loom/", env!("CARGO_PKG_VERSION")))
        .timeout_connect(Some(Duration::from_secs(15)))
        .timeout_recv_response(Some(Duration::from_secs(30)))
        .timeout_recv_body(Some(Duration::from_secs(600)))
        .http_status_as_error(false)
        .max_idle_connections_per_host(WORKERS)
        .build()
        .into()
});
const WORKERS: usize = 16;

/// Status code and JSON body. An empty or non-JSON body becomes null.
pub fn read(
    response: std::result::Result<ureq::http::Response<ureq::Body>, ureq::Error>,
) -> Result<(u16, Value)> {
    let mut response = response.map_err(|e| format!("No connection: {e}"))?;
    let status = response.status().as_u16();
    Ok((
        status,
        response.body_mut().read_json().unwrap_or(Value::Null),
    ))
}

pub fn get_json(url: &str) -> Result<Value> {
    match read(AGENT.get(url).call())? {
        (200, body) if !body.is_null() => Ok(body),
        (status, _) => Err(format!("{url} answered with {status}")),
    }
}

pub fn get_text(url: &str) -> Result<String> {
    let mut response = AGENT
        .get(url)
        .call()
        .map_err(|e| format!("No connection: {e}"))?;
    if response.status() != 200 {
        return Err(format!("{url} answered with {}", response.status()));
    }
    response
        .body_mut()
        .read_to_string()
        .map_err(|e| e.to_string())
}

pub struct File {
    pub url: String,
    pub path: PathBuf,
    pub sha1: String,
    /// 0 if unknown.
    pub size: u64,
}

fn fetch(file: &File, done: &AtomicU64) -> Result<()> {
    let fail = |e: &dyn std::fmt::Display| {
        format!(
            "{}: {e}",
            file.path.file_name().unwrap_or_default().to_string_lossy()
        )
    };
    let response = AGENT.get(&file.url).call().map_err(|e| fail(&e))?;
    if response.status() != 200 {
        return Err(fail(&format!("server answered with {}", response.status())));
    }
    fs::create_dir_all(file.path.parent().expect("file in a folder")).map_err(|e| fail(&e))?;
    // Written next to the target and renamed at the end, so an interrupted download never looks finished.
    let part = file.path.with_added_extension("part");
    let mut out = fs::File::create(&part).map_err(|e| fail(&e))?;
    let (mut reader, mut hash, mut buffer, mut got) = (
        response.into_body().into_reader(),
        Sha1::new(),
        vec![0; 64 * 1024],
        0,
    );
    loop {
        let n = match reader.read(&mut buffer) {
            Ok(0) => break,
            Ok(n) => n,
            Err(e) => {
                done.fetch_sub(got, Ordering::Relaxed);
                return Err(fail(&e));
            }
        };
        hash.update(&buffer[..n]);
        out.write_all(&buffer[..n]).map_err(|e| fail(&e))?;
        got += n as u64;
        done.fetch_add(n as u64, Ordering::Relaxed);
    }
    drop(out);
    let sum: String = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if sum != file.sha1 {
        done.fetch_sub(got, Ordering::Relaxed);
        let _ = fs::remove_file(&part);
        return Err(fail(&"checksum does not match"));
    }
    fs::rename(&part, &file.path).map_err(|e| fail(&e))
}

/// Gets finished and total bytes, called from several threads. Returning false stops the download.
pub type Progress<'a> = dyn Fn(u64, u64) -> bool + Sync + 'a;

/// Downloads what is missing.
// shortcut: files on disk are trusted by size, hash them too once there is a "repair pack" button
pub fn download(files: &[File], progress: &Progress) -> Result<()> {
    let missing: Vec<&File> = files
        .iter()
        .filter(|f| !is_complete(&f.path, f.size))
        .collect();
    let total = missing.iter().map(|f| f.size).sum();
    let (done, next, error) = (AtomicU64::new(0), AtomicUsize::new(0), Mutex::new(None));
    std::thread::scope(|scope| {
        for _ in 0..WORKERS.min(missing.len()) {
            scope.spawn(|| {
                while let Some(file) = missing.get(next.fetch_add(1, Ordering::Relaxed)) {
                    if error.lock().unwrap().is_some() {
                        return;
                    }
                    let result =
                        (0..3).fold(Err(String::new()), |r, _| r.or_else(|_| fetch(file, &done)));
                    if let Err(e) = result {
                        *error.lock().unwrap() = Some(e);
                    }
                    if !progress(done.load(Ordering::Relaxed), total) {
                        *error.lock().unwrap() = Some("Stopped".into());
                    }
                }
            });
        }
    });
    error.into_inner().unwrap().map_or(Ok(()), Err)
}

fn is_complete(path: &Path, size: u64) -> bool {
    fs::metadata(path).is_ok_and(|m| size == 0 || m.len() == size)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Serves `body` for every request on a local port.
    fn serve(body: &'static [u8]) -> String {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", server.local_addr().unwrap());
        std::thread::spawn(move || {
            for mut stream in server.incoming().flatten() {
                let _ = stream.read(&mut [0; 2048]);
                let _ = write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    body.len()
                );
                let _ = stream.write_all(body);
            }
        });
        url
    }

    #[test]
    fn wrong_checksum_leaves_no_file_behind_and_right_one_does() {
        let dir = std::env::temp_dir().join(format!("loom-test-{}", std::process::id()));
        let path = dir.join("a.jar");
        let mut file = File {
            url: serve(b"abc"),
            path: path.clone(),
            sha1: "0".repeat(40),
            size: 3,
        };
        assert!(
            download(std::slice::from_ref(&file), &|_, _| true)
                .unwrap_err()
                .contains("checksum")
        );
        assert!(!path.exists() && !path.with_added_extension("part").exists());
        file.sha1 = "a9993e364706816aba3e25717850c26c9cd0d89d".into();
        download(&[file], &|_, _| true).unwrap();
        assert_eq!(fs::read(&path).unwrap(), b"abc");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_download_can_be_stopped() {
        let dir = std::env::temp_dir().join(format!("loom-stop-{}", std::process::id()));
        let url = serve(b"abc");
        let file = |n: u32| File {
            url: url.clone(),
            path: dir.join(n.to_string()),
            sha1: "a9993e364706816aba3e25717850c26c9cd0d89d".into(),
            size: 3,
        };
        let files: Vec<File> = (0..200).map(file).collect();
        assert_eq!(download(&files, &|_, _| false).unwrap_err(), "Stopped");
        assert!(fs::read_dir(&dir).unwrap().count() < 200);
        fs::remove_dir_all(dir).unwrap();
    }
}
