//! Microsoft sign-in with a device code, the ownership check, and the encrypted account file.
use crate::net::{AGENT, Result, read};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::{
    fs,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use windows_sys::Win32::{
    Foundation::LocalFree,
    Security::Cryptography::{
        CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData,
    },
};

/// Code URL, token URL, application ID, scope and ticket prefix.
/// Local development builds can override this with LOOM_SIGN_IN.
const SIGN_IN: &str = match option_env!("LOOM_SIGN_IN") {
    Some(s) => s,
    None => {
        "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode|https://login.microsoftonline.com/consumers/oauth2/v2.0/token|70444d1c-34ab-4481-acd3-7043a5b61b01|XboxLive.signin offline_access|d="
    }
};
fn sign_in(part: usize) -> &'static str {
    SIGN_IN
        .split('|')
        .nth(part)
        .expect("five parts in LOOM_SIGN_IN")
}

#[derive(Clone, Default, Serialize, Deserialize)]
pub struct Account {
    pub name: String,
    pub uuid: String,
    pub token: String,
    /// Address of the skin picture, empty if there is none.
    #[serde(default)]
    pub skin: String,
    /// Empty once Microsoft no longer accepts the sign-in.
    refresh: String,
    expires: u64,
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}
fn text(v: &Value, key: &str) -> Result<String> {
    v[key]
        .as_str()
        .map(str::to_owned)
        .ok_or_else(|| format!("Unexpected answer from the sign-in service ({key} is missing)"))
}

/// Shows a code to the player through `show`, then waits until it was entered on Microsoft's page.
pub fn sign_in_with_code(
    show: &dyn Fn(&str, &str),
    cancelled: &dyn Fn() -> bool,
) -> Result<Account> {
    let form = [
        ("client_id", sign_in(2)),
        ("scope", sign_in(3)),
        ("response_type", "device_code"),
    ];
    let (_, code) = read(AGENT.post(sign_in(0)).send_form(form))?;
    let device = text(&code, "device_code")?;
    show(
        &text(&code, "user_code")?,
        &text(&code, "verification_uri")?,
    );
    let mut pause = Duration::from_secs(code["interval"].as_u64().unwrap_or(5));
    let end = Instant::now() + Duration::from_secs(code["expires_in"].as_u64().unwrap_or(900));
    while Instant::now() < end {
        let next = Instant::now() + pause;
        while Instant::now() < next {
            if cancelled() {
                return Err("Sign-in cancelled".into());
            }
            std::thread::sleep(Duration::from_millis(100));
        }
        let form = [
            ("client_id", sign_in(2)),
            ("device_code", &device),
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
        ];
        let (_, answer) = read(AGENT.post(sign_in(1)).send_form(form))?;
        match answer["error"].as_str() {
            None => return finish(&answer),
            Some("authorization_pending") => {}
            Some("slow_down") => pause += Duration::from_secs(5),
            Some("authorization_declined" | "access_denied") => {
                return Err("Sign-in was declined".into());
            }
            Some("expired_token") => break,
            Some(other) => return Err(format!("Microsoft sign-in failed ({other})")),
        }
    }
    Err("The code has expired. Please try again.".into())
}

/// Account with a token that is valid for at least another hour.
pub fn fresh(account: &Account) -> Result<Account> {
    if account.expires > now() + 3600 {
        return Ok(account.clone());
    }
    if account.refresh.is_empty() {
        return Err(SIGN_IN_AGAIN.into());
    }
    let form = [
        ("client_id", sign_in(2)),
        ("scope", sign_in(3)),
        ("grant_type", "refresh_token"),
        ("refresh_token", &account.refresh),
    ];
    let (status, answer) = read(AGENT.post(sign_in(1)).send_form(form))?;
    match status {
        200 => finish(&answer),
        400 => Err(SIGN_IN_AGAIN.into()),
        _ => Err(format!(
            "Microsoft sign-in is not available right now ({status})"
        )),
    }
}
fn skin_of(profile: &Value) -> String {
    let active = profile["skins"]
        .as_array()
        .and_then(|s| s.iter().find(|s| s["state"] == "ACTIVE"));
    active
        .and_then(|s| s["url"].as_str())
        .unwrap_or_default()
        .replace("http://", "https://")
}
/// Looks up the skin of an account that was saved without one. Empty if the token is too old.
pub fn find_skin(account: &Account) -> String {
    let answer = read(
        AGENT
            .get("https://api.minecraftservices.com/minecraft/profile")
            .header("Authorization", format!("Bearer {}", account.token))
            .call(),
    );
    answer
        .map(|(_, profile)| skin_of(&profile))
        .unwrap_or_default()
}
/// Message for an account that has to be entered again.
pub const SIGN_IN_AGAIN: &str = "This account has to sign in again.";

impl Account {
    pub fn expired(&self) -> bool {
        self.refresh.is_empty()
    }
    pub fn expire(&mut self) {
        self.refresh.clear();
        self.expires = 0;
    }
}

/// Xbox and Minecraft sign-in, then the ownership check. Only an account that owns the game gets through.
fn finish(microsoft: &Value) -> Result<Account> {
    let (ticket, refresh) = (
        text(microsoft, "access_token")?,
        text(microsoft, "refresh_token")?,
    );
    let (_, xbox) = read(AGENT.post("https://user.auth.xboxlive.com/user/authenticate").send_json(json!({
        "Properties": { "AuthMethod": "RPS", "SiteName": "user.auth.xboxlive.com", "RpsTicket": format!("{}{ticket}", sign_in(4)) },
        "RelyingParty": "http://auth.xboxlive.com", "TokenType": "JWT"
    })))?;
    let (_, secure) = read(
        AGENT
            .post("https://xsts.auth.xboxlive.com/xsts/authorize")
            .send_json(json!({
                "Properties": { "SandboxId": "RETAIL", "UserTokens": [text(&xbox, "Token")?] },
                "RelyingParty": "rp://api.minecraftservices.com/", "TokenType": "JWT"
            })),
    )?;
    if let Some(code) = secure["XErr"].as_u64() {
        return Err(match code {
            2148916233 => {
                "This Microsoft account has no Xbox profile yet. Create one on xbox.com first."
                    .into()
            }
            2148916235 => "Xbox is not available in your country.".into(),
            2148916238 => {
                "This is a child account. An adult has to add it to a family first.".into()
            }
            _ => format!("Xbox sign-in failed ({code})"),
        });
    }
    let hash = text(&secure["DisplayClaims"]["xui"][0], "uhs")?;
    let identity = format!("XBL3.0 x={hash};{}", text(&secure, "Token")?);
    let (status, game) = read(
        AGENT
            .post("https://api.minecraftservices.com/authentication/login_with_xbox")
            .send_json(json!({ "identityToken": identity })),
    )?;
    if status == 403 {
        return Err("Mojang has not approved this application for sign-in yet.".into());
    }
    let token = text(&game, "access_token")?;
    let ask = |path: &str| {
        read(
            AGENT
                .get(format!("https://api.minecraftservices.com/{path}"))
                .header("Authorization", format!("Bearer {token}"))
                .call(),
        )
    };
    let (_, owned) = ask("entitlements/mcstore")?;
    if !owned["items"]
        .as_array()
        .is_some_and(|items| items.iter().any(|i| i["name"] == "game_minecraft"))
    {
        return Err("This account does not own Minecraft: Java Edition.".into());
    }
    let (status, profile) = ask("minecraft/profile")?;
    if status != 200 {
        return Err(
            "This account has no Minecraft profile yet. Choose a name on minecraft.net first."
                .into(),
        );
    }
    let skin = skin_of(&profile);
    Ok(Account {
        name: text(&profile, "name")?,
        uuid: text(&profile, "id")?,
        skin,
        refresh,
        expires: now() + game["expires_in"].as_u64().unwrap_or(0),
        token,
    })
}

/// Encrypts or decrypts for the current Windows user.
fn protect(data: &[u8], encrypt: bool) -> Option<Vec<u8>> {
    let input = CRYPT_INTEGER_BLOB {
        cbData: data.len() as u32,
        pbData: data.as_ptr().cast_mut(),
    };
    let mut out = CRYPT_INTEGER_BLOB {
        cbData: 0,
        pbData: std::ptr::null_mut(),
    };
    // SAFETY: `input` points at `data` for the whole call, and Windows only reads it. `out` is filled by Windows and freed once below.
    unsafe {
        let null = std::ptr::null();
        let ok = if encrypt {
            CryptProtectData(
                &input,
                null,
                null.cast(),
                null.cast(),
                null.cast(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut out,
            )
        } else {
            CryptUnprotectData(
                &input,
                std::ptr::null_mut(),
                null.cast(),
                null.cast(),
                null.cast(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut out,
            )
        };
        if ok == 0 {
            return None;
        }
        let bytes = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        LocalFree(out.pbData.cast());
        Some(bytes)
    }
}

/// All signed-in accounts. Encrypted on disk for the current Windows user.
#[derive(Clone, Default, Serialize, Deserialize)]
pub struct Accounts {
    pub list: Vec<Account>,
    /// UUID of the account used when a pack has no own choice.
    pub default: String,
}

impl Accounts {
    pub fn load() -> Self {
        let root = crate::game::root();
        let read = |name: &str| protect(&fs::read(root.join(name)).ok()?, false);
        if let Some(all) = read("accounts.bin").and_then(|d| serde_json::from_slice(&d).ok()) {
            return all;
        }
        // Loom 0.1 kept a single account.
        let mut all = Self::default();
        if let Some(old) = read("account.bin").and_then(|d| serde_json::from_slice(&d).ok()) {
            all.put(old);
            if all.save().is_ok() {
                let _ = fs::remove_file(root.join("account.bin"));
            }
        }
        all
    }

    pub fn save(&self) -> Result<()> {
        let plain = serde_json::to_vec(self).map_err(|e| e.to_string())?;
        let data = protect(&plain, true).ok_or("Windows could not encrypt the accounts")?;
        let root = crate::game::root();
        let part = root.join("accounts.part");
        fs::create_dir_all(&root)
            .and_then(|()| fs::write(&part, data))
            .and_then(|()| fs::rename(&part, root.join("accounts.bin")))
            .map_err(|e| format!("Could not save the accounts: {e}"))
    }

    /// Adds an account or replaces the one with the same UUID.
    pub fn put(&mut self, account: Account) {
        if self.list.is_empty() {
            self.default = account.uuid.clone();
        }
        match self.list.iter_mut().find(|a| a.uuid == account.uuid) {
            Some(old) => *old = account,
            None => self.list.push(account),
        }
    }

    pub fn remove(&mut self, uuid: &str) {
        self.list.retain(|a| a.uuid != uuid);
        if self.default == uuid {
            self.default = self
                .list
                .first()
                .map(|a| a.uuid.clone())
                .unwrap_or_default();
        }
    }

    /// The wanted account, or the default one if it is gone.
    pub fn pick(&self, wanted: Option<&str>) -> Option<&Account> {
        let find = |id: &str| self.list.iter().find(|a| a.uuid == id);
        wanted
            .and_then(find)
            .or_else(|| find(&self.default))
            .or(self.list.first())
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn protected_data_is_unreadable_and_comes_back() {
        let secret = b"refresh token";
        let locked = super::protect(secret, true).unwrap();
        assert!(!locked.windows(secret.len()).any(|w| w == secret));
        assert_eq!(super::protect(&locked, false).unwrap(), secret);
        assert!(super::protect(b"broken", false).is_none());
    }

    fn account(uuid: &str) -> super::Account {
        super::Account {
            uuid: uuid.into(),
            refresh: "r".into(),
            ..Default::default()
        }
    }

    #[test]
    fn packs_fall_back_to_the_default_account() {
        let mut all = super::Accounts::default();
        assert!(all.pick(None).is_none());
        all.put(account("a"));
        all.put(account("b"));
        all.put(account("a"));
        assert_eq!((all.list.len(), all.default.as_str()), (2, "a"));
        assert_eq!(all.pick(Some("b")).unwrap().uuid, "b");
        assert_eq!(all.pick(Some("gone")).unwrap().uuid, "a");
        all.remove("a");
        assert_eq!(all.pick(None).unwrap().uuid, "b");
    }

    #[test]
    fn the_old_single_account_file_still_reads() {
        let old = r#"{"name":"n","uuid":"u","token":"t","refresh":"r","expires":5}"#;
        assert_eq!(
            serde_json::from_str::<super::Account>(old).unwrap().uuid,
            "u"
        );
    }
}
