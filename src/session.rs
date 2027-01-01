//! Signing in, loading and playing, each on its own thread. The window only looks at `Stage`.
use crate::{account, account::Account, game, net::Result};
use std::sync::{
    Arc, Mutex,
    atomic::{AtomicBool, Ordering},
};

#[derive(Clone, PartialEq, Debug)]
pub enum Stage {
    SignedOut,
    /// Waiting for the player to enter this code on Microsoft's page.
    Code {
        code: String,
        url: String,
    },
    Busy(&'static str),
    Ready,
    Loading {
        done: u64,
        total: u64,
    },
    Running,
    /// Message, and whether the game log helps.
    Failed(String, bool),
}

struct Shared {
    stage: Mutex<Stage>,
    account: Mutex<Option<Account>>,
    cancel: AtomicBool,
    /// Called after every change, and with `true` when the window should come back.
    notify: Box<dyn Fn(bool) + Send + Sync>,
}

#[derive(Clone)]
pub struct Session(Arc<Shared>);

impl Session {
    pub fn new(notify: impl Fn(bool) + Send + Sync + 'static) -> Self {
        let account = account::load();
        let stage = if account.is_some() {
            Stage::Ready
        } else {
            Stage::SignedOut
        };
        Self(Arc::new(Shared {
            stage: Mutex::new(stage),
            account: Mutex::new(account),
            cancel: AtomicBool::new(false),
            notify: Box::new(notify),
        }))
    }

    pub fn stage(&self) -> Stage {
        self.0.stage.lock().unwrap().clone()
    }
    pub fn name(&self) -> Option<String> {
        self.0
            .account
            .lock()
            .unwrap()
            .as_ref()
            .map(|a| a.name.clone())
    }
    fn set(&self, stage: Stage) {
        let back = *self.0.stage.lock().unwrap() == Stage::Running;
        *self.0.stage.lock().unwrap() = stage;
        (self.0.notify)(back);
    }

    /// Runs `work` in the background. An error becomes the message in the window.
    fn run(&self, first: Stage, work: impl FnOnce(&Self) -> Result<()> + Send + 'static) {
        self.set(first);
        let session = self.clone();
        std::thread::spawn(move || {
            if let Err(e) = work(&session) {
                session.set(Stage::Failed(e, false));
            }
        });
    }

    pub fn sign_in(&self) {
        self.0.cancel.store(false, Ordering::Relaxed);
        self.run(Stage::Busy("Contacting Microsoft"), |s| {
            let show = |code: &str, url: &str| {
                s.set(Stage::Code {
                    code: code.into(),
                    url: url.into(),
                })
            };
            let result = account::sign_in_with_code(&show, &|| s.0.cancel.load(Ordering::Relaxed));
            if s.0.cancel.load(Ordering::Relaxed) {
                s.set(Stage::SignedOut);
                return Ok(());
            }
            *s.0.account.lock().unwrap() = Some(result?);
            s.set(Stage::Ready);
            Ok(())
        });
    }
    pub fn cancel(&self) {
        self.0.cancel.store(true, Ordering::Relaxed);
    }
    pub fn sign_out(&self) {
        account::sign_out();
        *self.0.account.lock().unwrap() = None;
        self.set(Stage::SignedOut);
    }

    pub fn play(&self, version: &'static str, pack: &'static str) {
        let Some(account) = self.0.account.lock().unwrap().clone() else {
            return self.sign_in();
        };
        self.run(Stage::Busy("Checking files"), move |s| {
            let account = match account::fresh(account) {
                Ok(account) => account,
                Err(e) => {
                    // An expired sign-in was deleted, then the next try starts with signing in.
                    *s.0.account.lock().unwrap() = account::load();
                    return Err(e);
                }
            };
            *s.0.account.lock().unwrap() = Some(account.clone());
            let ready = game::prepare(version, &|done, total| {
                s.set(Stage::Loading { done, total })
            })?;
            s.set(Stage::Busy("Starting"));
            let mut child = game::start(&ready, &account, pack)?;
            s.set(Stage::Running);
            let status = child.wait().map_err(|e| e.to_string())?;
            s.set(if status.success() {
                Stage::Ready
            } else {
                Stage::Failed(
                    format!(
                        "Minecraft closed unexpectedly (code {})",
                        status.code().unwrap_or(-1)
                    ),
                    true,
                )
            });
            Ok(())
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn errors_reach_the_window_and_it_returns_after_the_game() {
        let calls = Arc::new(Mutex::new(Vec::new()));
        let seen = calls.clone();
        let s = Session(Arc::new(Shared {
            stage: Mutex::new(Stage::Ready),
            account: Mutex::new(None),
            cancel: AtomicBool::new(false),
            notify: Box::new(move |back| seen.lock().unwrap().push(back)),
        }));
        s.run(Stage::Running, |_| Err("broken".into()));
        while !matches!(s.stage(), Stage::Failed(..)) || calls.lock().unwrap().len() < 2 {
            std::thread::yield_now();
        }
        assert_eq!(s.stage(), Stage::Failed("broken".into(), false));
        assert_eq!(*calls.lock().unwrap(), [false, true]);
    }
}
