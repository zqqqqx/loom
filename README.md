<img src="assets/logo/banner.png" alt="Loom">

# Loom

A clean, minimal launcher for Minecraft: Java Edition, built for Fabric and Modrinth.

> First beta. Download `loom.exe` from the [latest release](https://github.com/zqqqqx/loom/releases/latest) and start it, there is nothing to install. Expect bugs, and please report them as an issue.

## What it does

- Create your own modpacks for the Minecraft and Fabric version you choose
- Manage them in one place: add, update, turn off or remove mods, and rename, duplicate or delete whole packs
- Install mods, resource packs and shaders from Modrinth, or add your own `.jar` files
- Import and export `.mrpack` files
- Check dependencies and conflicts before updating mods, and go back in one click
- Show every modpack as its own small 3D world
- Start a pack straight into a world or server, and look through its screenshots
- Play with several accounts, also at the same time

No ads, no news feed, no cosmetics.

## In the game

Loom brings one small mod for Minecraft 26.3 and 26.4.1. Right Shift opens its menu, also from the title screen and the server list. Click the search or just type, and it finds every setting of Loom and of Minecraft. Everything belongs to one of six modules. Loom asks once which ones you want, or Vanilla for none, and you can switch them later in the launcher or in the game. What is off does not run.

Small live pictures show what a setting does before you use it. Most looks come as ready-made styles, and "My own" opens every detail. Whole setups (Clean, Minimal, PvP, Survival or your own) change everything at once.

- **Visuals:** zoom, five kinds of motion blur, fullbright, low fire and shield, clear view, block outline, loot beams for rare things and your own list, lyrics of what you hear in Spotify in the sky, in the world, in front of you or on the screen, waving capes, time of day, clear weather
- **HUD:** keystrokes, armor, potions, totems, scoreboard, FPS, ping, position, day, clock, clicks, reach, combo. Drag, resize, add and remove them on the screen
- **PvP:** crosshair, hitboxes that change their color in reach, hit color, shields of others shown as they really are, freelook, tiers
- **Chat:** mentions, highlights, filters, tabs, search, timestamps, long history, text shortcuts
- **Inventory:** saturation as golden drumsticks, shulker preview, locked slots
- **Tools:** waypoints, screenshot preview, auto reconnect

Some servers forbid some of these. Loom knows the published rules of a few large ones and asks before you join. The rules of a server always come first, so check them yourself.

## Sign-in

Loom uses the official Microsoft sign-in and requires a Minecraft account that owns the game. There is no offline or cracked mode. Sign-in tokens stay on your PC.

## Privacy

Loom has no server of its own, no telemetry and no ads. It will only connect to:

- Microsoft, Xbox and Minecraft services, to sign you in and check that you own the game
- Mojang, to download the game and Java
- Fabric, to download the mod loader
- GitHub, to look for a new version of Loom. It is only downloaded when you click
- Modrinth, to search for and download mods, resource packs, shaders and modpacks
- LRCLIB, only if you switch on lyrics. It gets the name, artist, album and length of the song you play in Spotify
- MCTiers, only if you switch on PvP tiers. It gets the public account ids of the players near you
- Sites on Modrinth's list of allowed hosts, if a modpack you import links to files there

Your password never reaches Loom. You enter it on Microsoft's own sign-in page. Sign-in tokens are stored only on your PC, protected by Windows, and deleted when you sign out.

## For the Mojang app review team

- Application name: Loom
- Application ID: `70444d1c-34ab-4481-acd3-7043a5b61b01`
- Purpose: sign players in, verify that they own Minecraft: Java Edition, and load their profile before starting the game
- Loom is free, open source and non-commercial
- The game starts only after a successful sign-in and ownership check
- Game files come directly from Mojang's servers. Loom does not redistribute them
- Status: first beta is public, it does not use this ID yet

Questions: please open an issue in this repository.

## Built with

Rust, egui and wgpu. Windows only for now.

## Disclaimer

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Loom is also not affiliated with Modrinth or Fabric.
