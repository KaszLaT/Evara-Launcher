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

## What's new in 2.0.1

### Instances and mods

Every new profile now lives in:

```text
Android/data/com.evara.launcher/files/instances/<profile name>/
```

Inside each instance Evara creates:

```text
mods/  config/  resourcepacks/  shaderpacks/  saves/  screenshots/  logs/
```

Older `custom_instances/` folders are migrated into `instances/` automatically.
The default shared profile still uses `.minecraft`, and `.minecraft/mods/` is
created for it too.

### Open the right folder instantly

Use **⋮ → Open Folder** on any instance card, or **Profile Studio → Mods → Open
Mods Folder**, to jump straight to the folder where the game expects files. On
Android 13+ this also avoids the system file manager blocking `Android/data`.

### No third-party admin panel

Evara 2.0.1 has its own application ID (`com.evara.launcher`) and no longer
connects to a remote control backend, push-notification admin service or
third-party update server. Update checks go directly to the official GitHub
release page.

---

## Install

1. Open the [latest release](https://github.com/KaszLaT/Evara-Launcher/releases/latest).
2. Download the APK.
3. Allow installs from your browser or file manager if Android asks.
4. Open Evara, add an account (a local account is enough for singleplayer) and
   press **PLAY**.

### Upgrading from an older CS Launcher build

Evara 2.0.1 uses the new package name `com.evara.launcher`, so it installs
alongside the old app instead of replacing it. Android keeps app data inside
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
