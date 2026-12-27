<div align="center">

<img src="assets/readme/logo.png" alt="Evara" width="140">

# Evara Launcher

**Minecraft: Java Edition on Android — fast, clean and built for real devices.**

<sub>EVARA · FIRST LIGHT</sub>

<br>

<a href="https://github.com/KaszLaT/Evara-Launcher/releases/latest"><img src="https://img.shields.io/github/v/release/KaszLaT/Evara-Launcher?style=for-the-badge&label=Latest&color=C6C6CE" alt="Latest release"></a>
&nbsp;
<a href="https://github.com/KaszLaT/Evara-Launcher/releases"><img src="https://img.shields.io/github/downloads/KaszLaT/Evara-Launcher/total?style=for-the-badge&color=2ea043" alt="Downloads"></a>
&nbsp;
<img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 5.0+">
&nbsp;
<img src="https://img.shields.io/badge/License-LGPL--3.0-6e7681?style=for-the-badge" alt="License">

<br><br>

<a href="https://github.com/KaszLaT/Evara-Launcher/releases/latest"><img src="https://img.shields.io/badge/Download%20APK-Latest%20Release-1f6feb?style=for-the-badge&logo=github&logoColor=white" alt="Download APK"></a>
&nbsp;
<a href="https://github.com/KaszLaT/Evara-Launcher/issues"><img src="https://img.shields.io/badge/Report%20an%20Issue-GitHub-16161A?style=for-the-badge&logo=github&logoColor=white" alt="Report an issue"></a>

<br><br>

<img src="assets/readme/screenshots/home.png" alt="Evara Launcher home screen" width="100%">

</div>

---

## What is Evara?

Evara runs **Minecraft: Java Edition** on Android phones and tablets. It bundles
its own Java runtimes, supports the major mod loaders, and keeps the whole
experience in a clean white-and-silver interface.

- **Every profile gets its own instance folder** — worlds, configs, resource
  packs and mods stay separated.
- **Visible `mods/` folders** — drop `.jar` files in and play.
- **Fabric, Quilt, Forge, NeoForge, OptiFine, modpacks and custom JARs.**
- **Bundled Java 17, 21 and 25** — no separate runtime download.
- **High-refresh displays** — 120 Hz detection and uncapped FPS support.
- **Discord Rich Presence** — shows *Evara Launcher* automatically.
- **Reliable downloads and a real game launch**, with clear progress and logs.

> You need your own Minecraft: Java Edition account to play online. Evara is not
> affiliated with Mojang Studios or Microsoft and ships none of their code or
> assets.

---

## What's new in 4.5

### Minecraft Java font on buttons

All Evara custom-control buttons now use the original **Minecraft Java Edition
Mojangles** typeface, in both regular and bold weights, including the FPS
counter's unit text. Button sizes, positions, borders, rotations and behavior
are unchanged — only the font was updated.

### In-game recorder audio fixed

Clean game recording now captures **only the game's own audio** and mixes it
into the MP4. No microphone permission and no screen-capture consent are needed.
The **“Audio capture could not start — recording video only”** issue on upgraded
installs is fixed: the launcher verifies the extracted OpenAL library against
the bundled copy and re-extracts it when stale, and briefly retries if game
audio starts a moment after the first video frame.

### Discord Rich Presence and links updated

- Discord Rich Presence now shows two buttons: **Join our discord** with the
  new working invite (`https://discord.gg/ufQ8uysRBU`) and
  **Explore our website** linking to `https://official.evaralauncher.workers.dev/`.
- The home screen Discord pill uses the same new invite.
- A matching **Explore our website** pill button now sits next to it on the
  home screen.

### Also included

- Instance profiles keep their own `mods/`, `config/`, `resourcepacks/`,
  `shaderpacks/`, `saves/`, `screenshots/` and `logs/` folders (see
  [Where to put mods](#where-to-put-mods)).
- Evara uses its own `com.evara.launcher` package, with update checks going
  directly to the official GitHub release page.

---

## Install

1. Open the [latest release](https://github.com/KaszLaT/Evara-Launcher/releases/latest).
2. Download the APK.
3. Allow installs from your browser or file manager if Android asks.
4. Open Evara, add an account (a local account is enough for singleplayer) and
   press **PLAY**.

### Upgrading from an older CS Launcher build

Evara uses its own `com.evara.launcher` package name, so it installs alongside
the old CS Launcher app instead of replacing it. Android keeps app data inside
each package's private folder, so worlds and instances from the old package are
**not copied automatically**. Before uninstalling the old launcher, export the
worlds you want to keep (or copy them with a file manager that can access
`Android/data`), then import them into Evara.

---

## Requirements

| | |
|:--|:--|
| Android | 5.0+ |
| CPU | arm64-v8a (64-bit ARM) |
| RAM | 2 GB minimum; 4 GB recommended for mods and 1.17+ |
| Storage | ~1 GB for the launcher and runtime, plus game files |

---

## Compatibility

- **Game versions:** release and snapshot versions supported by the bundled
  launcher core.
- **Mod loaders:** Fabric, Quilt, Forge, NeoForge, OptiFine.
- **Content:** Modrinth and CurseForge modpacks, resource packs and shaders.
- **Servers:** any Java Edition server. Some servers restrict third-party
  clients — check their rules before joining.

---

## Where to put mods

| Profile type | Folder |
|:--|:--|
| Instance profile | `instances/<profile name>/mods/` |
| Shared/default profile | `.minecraft/mods/` |

Use **Open Mods Folder** in the launcher so you always land in the right place.

---

## Support

- **Issues:** [KaszLaT/Evara-Launcher/issues](https://github.com/KaszLaT/Evara-Launcher/issues)
- **Logs:** use the in-app **Share log** action when reporting a crash or launch
  failure.

---

## License and credits

Evara is free software under the **GNU LGPL v3**. It is an independent rebrand
built on the open-source **PojavLauncher** family, with direct lineage from
**Amethyst** and **CS Launcher Plus**. Thank you to their contributors.

Every bundled component, author and license is listed in the app under
**About › Legal › Open source notices**, and in `NOTICE` / `assets/licenses` in
this repository. Highlights: OpenJDK (GPL-2.0+CE), LWJGL (BSD-3), GLFW / SDL3
(zlib), Holy GL4ES, Mesa/Zink (MIT), LTW (LGPL-3), MobileGlues (LGPL-2.1),
authlib-injector (AGPL-3, separate program).

Minecraft is a trademark of Mojang Synergies AB / Microsoft. Evara is not
affiliated with Mojang Studios, Microsoft or Craft Studio.

<div align="center">
<br>
<sub>Solo development. | Evara project and the open-source community.</sub>
</div>
