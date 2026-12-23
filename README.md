# pwnfox-for-chromium

**Multi-profile color-coded browser launching for Open Suite.** A
functional port of the Burp Suite extension
[PwnFox For Chromium](https://github.com/PortSwigger/pwnfox-for-chromium)
(which itself ports [PwnFox](https://github.com/yeswehack/PwnFox) to
Chromium-based browsers) to Open Suite's extension API.

pwnfox-for-chromium lets you:

- Set up a Chromium browser to fully work with the suite's proxy in a couple of clicks
- Launch Chromium directly from the suite
- Manage 8 separate Chromium user profiles for ease of multi-account   testing
- Clearly distinguish profiles through unique Chromium themes and  color-coded HTTP traffic in the proxy history
- Rename profiles to keep track of which account is logged in where
- Settings persist between sessions and only have to be configured once
- Works on Linux, macOS and Windows

## What you get

- A **pwnfox for chromium** tab with 8 profile buttons — Blue, Cyan, Green, Yellow, Orange, Red, Pink, Magenta — each launching a browser instance tied to that profile. Each profile uses its own user data directory (`<profiles>/browser-data/<color>`), so cookies, sessions and history stay isolated.
- Every launched browser loads three embedded extensions:
  - a **header extension** that stamps every request with     `X-Pwnfox-Color: <profile>`,
  - a **proxy settings editor** (click its icon in the browser toolbar)   to configure the proxy — scheme, host, port, bypass list, on/off    toggle — preconfigured to the suite's proxy listener,
  - a **theme** that colors the browser window frame with the profile    color, so you always know which window you are in.
- Requests carrying `X-Pwnfox-Color` are highlighted with the matching  color in the proxy history — the exact behavior of the Burp versions.
- Click a profile button to launch; **Ctrl+Click** (⌘+Click on macOS) a  button to rename the profile inline — the name shows on the button and in the browser window title.
- **Settings** at the bottom of the tab: path to the browser executable  and path to the profile data directory, both validated live (green field = valid, red = invalid), both persisted. A **locate suite browser** button finds the suite's bundled browser automatically. 
- All browsers launched by the extension are closed when the extension is unloaded or the suite exits (gracefully first, then forced).

## Requirements

- Open Suite, the **2026-12-18 build or newer** (the extension API first appears in that build).
- A Chromium-based browser that still honours `--load-extension`:
  - the suite's own bundled browser (found automatically), or
  - **Chromium**, or **Chrome for Testing**, or a Chromium-based browser that
    has not removed the flag (Brave, Edge and Vivaldi still load unpacked
    extensions from the command line as of writing).

### Google Chrome 137 and newer

Branded **Google Chrome 137 and newer ignores `--load-extension`**: the flag is
accepted and does nothing, and Chrome logs `--load-extension is not allowed in
Google Chrome, ignoring.` The browser still opens with the profile and the
proxy, but the three extensions this tool writes (the `X-Pwnfox-Color` header,
the proxy settings editor, the theme) never load, so there is no colour header
and no coloured history. Chromium and Chrome for Testing are not affected.

Point the browser path at Chromium, Chrome for Testing or the suite's own
browser. The tool now says so when it starts a branded Chrome that ignores the
flag: the launch still happens, and the suite's event log carries the warning
naming the browser version.

## Install

1. Download `pwnfox-for-chromium-suite.jar` from Releases (the name the build script produces, and the name the asset carries).
2. In Open Suite: **Extensions > Installed > Add**, and choose the jar.
3. Open the **pwnfox for chromium** tab and click a color.

Or you can build them yourself as described below 

## Profile data

Browser data lives in `~/.PwnChromiumData` by default (created on first
load, exactly like the original extension). The setting is written on first
load whether or not the folder already exists, so an existing
`~/.PwnChromiumData` from an earlier PwnFox install is picked up instead of
leaving the profile field empty. Point the profile data directory setting
somewhere else to keep each engagement's sessions separate. If you used
PwnFox For Chromium with Burp Suite before, the same directory is reused —
your existing profiles carry over.

## Building from source

Open Suite ships a complete JDK 25 (`runtime/bin/javac`), so you need no
other toolchain. The suite's classes are Java 25, so any JDK older than
25 cannot compile against them — use the bundled one, or a JDK 25 of
your own.

### Windows, with the build script

```bat
build.bat "C:\path\to\OpenSuite"
```

or set `OSROOT` once and run it bare:

```bat
set OSROOT=C:\path\to\OpenSuite
build.bat
```

### Linux / macOS, with the build script

```sh
./build.sh /path/to/OpenSuite
```

or set `OSROOT` once and run it bare:

```sh
export OSROOT=/path/to/OpenSuite
./build.sh
```

If your browser downloaded the script rather than running it, mark it
executable first: `chmod +x build.sh`.

#### Pointing the script at an AppImage

On Linux the download is one AppImage, and the folder it unpacks to is a
complete Open Suite: `app/` holds the suite's jar and `runtime/bin` holds the
JDK. Unpack it and pass that folder:

```sh
chmod +x opensuite-linux-x64.appimage
./opensuite-linux-x64.appimage --appimage-extract
ls squashfs-root/usr/lib/app/opensuite.jar squashfs-root/usr/lib/runtime/bin/javac
./build.sh squashfs-root/usr/lib
```

The folder that holds both `app/` and `runtime/` is the one the script wants;
inside the AppImage that is `squashfs-root/usr/lib`. The extracted tree is
read-only as far as the build is concerned: the script writes only to this
repository's `build/` and the jar beside it.

### Any platform, manually

From the repository root, `OS` being your Open Suite folder:

```bat
set OS=C:\path\to\OpenSuite
"%OS%\runtime\bin\javac.exe" -cp "%OS%\app\*" -d build src\pwnfox\PwnFox.java
mkdir build\META-INF\services
echo pwnfox.PwnFox> build\META-INF\services\opensuite.core.ToolModule
"%OS%\runtime\bin\jar.exe" --create --file pwnfox-for-chromium-suite.jar -C build .
```

Linux / macOS, with the bundled JDK or any JDK 25+:

```sh
OS=/path/to/OpenSuite
"$OS/runtime/bin/javac" -cp "$OS/app/*" -d build src/pwnfox/PwnFox.java
mkdir -p build/META-INF/services
printf 'pwnfox.PwnFox\n' > build/META-INF/services/opensuite.core.ToolModule
"$OS/runtime/bin/jar" --create --file pwnfox-for-chromium-suite.jar -C build .
```

Then load your `pwnfox-for-chromium-suite.jar` under **Extensions > Installed > Add**.

## How it works

The extension declares its suite tab and keeps everything else to the suite's context. Browsers are launched with `ProcessBuilder` using the same argument set as the original (certificate errors ignored, crash reporting off, sync off, and the rest), a per-profile user data directory, and `--load-extension` pointing at the three materialized browser extensions. Every request the browser makes carries `X-Pwnfox-Color: <profile>`; the extension listens to the suite's message store and, for every entry whose request carries that header, sets the entry's highlight to the profile color before it renders in the proxy history — the same place and colors Burp's PwnFox uses. Browsers started by the extension are tracked, and `shutdown` plus a JVM exit
hook close them all.

## Credits

- [PwnFox For Chromium](https://github.com/PortSwigger/pwnfox-for-chromium) by Maksym Vatsyk (MIT), of which this is a similar
- [PwnFox](https://github.com/yeswehack/PwnFox) by yeswehack, the original Burp Suite extension this whole family descends from.
- Open Suite's Extender APIs panel, which documents the whole extension contract in-app.

The MIT licence of PwnFox For Chromium, with its own copyright line, is
reproduced in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Licence

MIT. See [LICENSE](LICENSE).

## Known limitations

- **Branded Google Chrome 137+ does not load the extensions.** The flag is a
  no-op there, so the colour header, the proxy settings editor and the theme do
  not load. Use Chromium, Chrome for Testing, or the suite's own browser. The
  launch warns in the event log when it starts such a browser.
- **The theme is a Chromium theme, not a window frame painted by the tool.** It
  colours the tab strip and toolbar area the way Chrome allows; it cannot
  recolour the title bar on every desktop environment.
- **A profile directory that does not exist is refused, not created.** The
  browser would otherwise start with an empty profile somewhere else and the
  sessions would look lost. Create the directory or point the setting at one
  that exists.
- **The browser version check runs the executable** (`--version`) when a launch
  starts and when the path field is validated; on a slow or network-mounted
  filesystem that costs a moment.
- **Windows does not report a browser version to the tool**, so the Chrome 137
  warning cannot be given there; the launch itself works the same.
- **All launched browsers are killed when the extension is unloaded**, including
  ones you are still working in, exactly like the Burp extension.


