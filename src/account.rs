//! Microsoft sign-in with a device code, the ownership check, and the encrypted account file.
use crate::net::{AGENT, Result, read};
use serde_json::{Value, json};
use std::{
    fs,
    path::PathBuf,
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

#[derive(Clone)]
pub struct Account {
    pub name: String,
    pub uuid: String,
    pub token: String,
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
pub fn fresh(account: Account) -> Result<Account> {
    if account.expires > now() + 3600 {
        return Ok(account);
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
        400 => {
            sign_out();
            Err("Your sign-in has expired. Please sign in again.".into())
        }
        _ => Err(format!(
            "Microsoft sign-in is not available right now ({status})"
        )),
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
    let account = Account {
        name: text(&profile, "name")?,
        uuid: text(&profile, "id")?,
        refresh,
        expires: now() + game["expires_in"].as_u64().unwrap_or(0),
        token,
    };
    save(&account)?;
    Ok(account)
}

fn path() -> PathBuf {
    crate::game::root().join("account.bin")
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

fn save(a: &Account) -> Result<()> {
    let plain = json!({ "name": a.name, "uuid": a.uuid, "token": a.token, "refresh": a.refresh, "expires": a.expires }).to_string();
    let data = protect(plain.as_bytes(), true).ok_or("Windows could not encrypt the account")?;
    fs::create_dir_all(crate::game::root())
        .and_then(|()| fs::write(path(), data))
        .map_err(|e| format!("Could not save the account: {e}"))
}

pub fn load() -> Option<Account> {
    let v: Value = serde_json::from_slice(&protect(&fs::read(path()).ok()?, false)?).ok()?;
    let get = |k| text(&v, k).ok();
    Some(Account {
        name: get("name")?,
        uuid: get("uuid")?,
        token: get("token")?,
        refresh: get("refresh")?,
        expires: v["expires"].as_u64()?,
    })
}

pub fn sign_out() {
    let _ = fs::remove_file(path());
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
}
