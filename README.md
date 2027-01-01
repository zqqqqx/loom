# Loom

A clean, minimal launcher for Minecraft: Java Edition, built for Fabric and Modrinth.

> Early development. There is nothing to download yet.

## What it will do

- Create your own modpacks for the Minecraft and Fabric version you choose
- Manage them in one place: add, update, turn off or remove mods, and rename, duplicate or delete whole packs
- Install mods, resource packs and shaders from Modrinth, or add your own `.jar` files
- Import and export `.mrpack` files
- Check dependencies and conflicts before updating mods, and go back in one click
- Show every modpack as its own small 3D world

No ads, no news feed, no in-game features.

## Sign-in

Loom uses the official Microsoft sign-in and requires a Minecraft account that owns the game. There is no offline or cracked mode. Sign-in tokens stay on your PC.

## Privacy

Loom has no server of its own, no telemetry and no ads. It will only connect to:

- Microsoft, Xbox and Minecraft services, to sign you in and check that you own the game
- Mojang, to download the game and Java
- Fabric, to download the mod loader
- Modrinth, to search for and download mods, resource packs, shaders and modpacks
- Sites on Modrinth's list of allowed hosts, if a modpack you import links to files there

Your password never reaches Loom. You enter it on Microsoft's own sign-in page. Sign-in tokens are stored only on your PC, protected by Windows, and deleted when you sign out.

## For the Mojang app review team

- Application name: Loom
- Application ID: `70444d1c-34ab-4481-acd3-7043a5b61b01`
- Purpose: sign players in, verify that they own Minecraft: Java Edition, and load their profile before starting the game
- Loom is free, open source and non-commercial
- The game starts only after a successful sign-in and ownership check
- Game files come directly from Mojang's servers. Loom does not redistribute them
- Status: in development, no public release yet

Questions: please open an issue in this repository.

## Built with

Rust, egui and wgpu. Windows only for now.

## Disclaimer

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Loom is also not affiliated with Modrinth or Fabric.
