<p align="center"><img src="https://raw.githubusercontent.com/jarrunner/jr/main/icon/jr-icon.svg" width="96" alt="jr"></p>

# jr-maven-plugin

Give your Java app its own launcher from `mvn package`: a Windows exe, a macOS binary or app, and Linux binaries, with your name, icon and version, run by [jr](https://github.com/jarrunner/jr).

- **One file to ship.** The exe carries the app's settings (Java version, JVM options, arguments). jr checks them while the build runs, so a bad setting fails the build rather than your user's launch.
- **Java and the jar arrive by themselves.** jr finds or downloads Java. A release exe can fetch its jar on first run and check it against the SHA-256 baked in.
- **Updates.** With an `updateUrl`, `myapp -Xjr:update` moves the app to its next version, even while it runs.
- **Windows, macOS and Linux from one build**, on your machine or in CI.

**Try it:** add the plugin block below after your shade plugin and run `mvn package`. `target/jr/<artifactId>.exe` runs the jar you just built. The [tutorial](docs/tutorial.md) takes you from there to releases, updates and GitHub Actions.

[Tutorial](docs/tutorial.md) · [Parameters](#parameters) · [jr](https://github.com/jarrunner/jr) · [jr-apputils](https://github.com/jarrunner/jr-apputils) · [jarrunner.github.io](https://jarrunner.github.io)

## How it works

The plugin builds a [jr](https://github.com/jarrunner/jr) launcher exe for a Java app as part of its Maven build: `io.github.jarrunner:jr-maven-plugin`, goal `jr:exe`, bound to `package` by default.

It hashes the app's shaded jar (SHA-256 and CRC32), writes the jrc-json, and has jr itself check and bake that config, the icon and the version info into a copy of the jr exe bundled in the plugin. The result is one exe that carries everything it needs: its config cannot be overridden by a file beside it, and a release exe fetches its jar on first run, verifies it, and updates itself with `-Xjr:update`.

The Windows exes are stamped through Windows' own resource calls, so they are built on Windows (on another OS that part logs a warning and is skipped); the macOS and Linux outputs (see below) are built on any OS. On Maven Central as `io.github.jarrunner:jr-maven-plugin:1.10.0`, which bundles jr 1.7.0. The plugin bundles the jr binaries of one jr release, without the jr icon: the build downloads them from [jr's releases](https://github.com/jarrunner/jr/releases) and checks each against a SHA-256 sum written in the pom (`jr.release` and the `jr.sha256.*` properties), so `mvn install` needs nothing else.

New to it? [docs/tutorial.md](docs/tutorial.md) walks through a Windows exe and a macOS binary from one build, icons for both, releases and updates, and GitHub Actions.

## Use

Declare it after the shade plugin, so it hashes the jar shade just wrote:

```xml
<plugin>
  <groupId>io.github.jarrunner</groupId>
  <artifactId>jr-maven-plugin</artifactId>
  <version>1.10.0</version>
  <executions><execution><goals><goal>exe</goal></goals></execution></executions>
  <configuration>
    <icon>${project.basedir}/app.ico</icon>
    <javaVersion>25+</javaVersion>
    <jvmMode>dll</jvmMode>
    <jarUrl>https://github.com/OWNER/REPO/releases/download/v${project.version}/app.jar</jarUrl>
    <updateUrl>https://github.com/OWNER/REPO/releases/latest/download/app.update.json</updateUrl>
  </configuration>
</plugin>
```

```
mvn package                          target/jr/<name>.exe runs the jar just built (source=path)
mvn -Djr.source=url package          a release exe: fetches jarUrl on first run
mvn -Djr.installDir=<dir> package    also copies the exe to <dir>
```

`installDir` is meant to come from outside the project (`-D`, or a profile in `~/.m2/settings.xml`), never from a pom, so a personal tools folder never ends up in a public repository. An exe there that is running is renamed to `<exe>.jr-replaced` first, which jr deletes on its next start.

**A trap met in practice:** if the plugin is inherited from a parent pom, bind it to `verify` rather than `package`: an inherited plugin runs before the module's own shade plugin in the same phase, and would hash the previous jar.

## Parameters

- `jar` (`jr.jar`): the jar to launch, default `target/<finalName>.jar`.
- `name` (`jr.name`): the exe's name, default the artifactId.
- `source` (`jr.source`): where the exe finds its jar: `path` (default, the local build), `maven`, or `url`. With `maven` or `url` the exe downloads the jar and checks it against the baked SHA-256.
- `jarPath`, `mavenCoords` (default the project's own coordinates), `jarUrl`: the location for each source. `jarUrl` may contain `{sha8}`, replaced by the first 8 hex digits of the jar's SHA-256 (`app-win-{sha8}.jar` -> `app-win-a0c0b76e.jar`): every build of the jar then has its own file name, so a stale exe asks for a file that is not there instead of downloading another build and failing its check, and the release page shows which jar belongs to which exe. The release folder uses the resolved name.
- `jarVerify` (`jr.jarVerify`): the check on every run for a downloaded jar: `crc32` (default, against the CRC32 baked into the exe), `sha256`, or `none`.
- `appId` (default `groupId:artifactId`), `appVersion` (default the project version): the update feature matches on these.
- `updateUrl`, `updateChannel`: where `-Xjr:update` and `-Xjr:update-check` read the update file (format in jr's README), and which channel.
- `javaVersion` (`25`; `25` and `25+` both mean at least 25 with 25 preferred), or `javaMin` / `javaPreferred` / `javaMax` (numbers, not together with `javaVersion`); `javaType` (`jre`/`jdk`), `javaHome`, `javaAutoinstall`. jr uses an installed Java of exactly the preferred version, else downloads it, else the nearest installed one within min/max. AOT (on unless `aot` is false) needs Java 25, so it raises a lower version to 25 with a build warning. Contradictions (min above max, a max below 25 with AOT) fail the build. Rules and reasons: jr's PRP-31.
- `supportName`, `supportEmail`, `supportIssues`, `supportUrl`: who supports the app, shown in jr's error dialog (Email and Report issue buttons, which open a pre-filled mail or GitHub issue) and in `-Xjr:doctor`. Each defaults from the pom: `<organization><name>` or the first developer's name, the first developer's email, `<issueManagement><url>`, `<url>`.
- `jvmMode` (`dll` runs the JVM inside the exe, so the process carries the app's name), `vmArgs` (a list), `appArgs` (a list), `javaArgs` (instead of a jar, for a classpath launch), `aot`.
- `icon` (a 256px PNG-compressed entry; if the small caption icon looks smeared, add hand-drawn 16-32px entries case by case, see jr's README and `icon/jr-icon.ico`), `fileDescription` (what Task Manager shows, default the name), `productName`, `companyName`, `copyright`.
- `architectures`: `x86_64` (default) and/or `arm64`; with several, the exes are named `<name>-windows-<arch>.exe`.
- `nativeName` (`jr.nativeName`, default `name`): the base name of the native zips. Two exes over one library set the same value and download it once.
- `nativeLibraries`, `nativeUrl` (`jr.nativeUrl`), `nativeVerify` (`jr.nativeVerify`), `nativeZipLevel` (`jr.nativeZipLevel`, 0-9, default 9): a GraalVM-built native library per platform, and how jr checks it at every launch. See "Native images" below: the plugin does not build them, and there is no on/off switch.
- `outputDirectory` (default `target/jr`), `installDir` (`jr.installDir`), `skip` (`jr.skip`).

## Native images

jr and this plugin do not build native images. A native image is a GraalVM `native-image --shared` build of your app, done by you (or your CI) for each platform; the plugin only takes the finished library, checks it, zips it and tells jr where to download it. The zip is compressed with java.util.zip Deflater level 9 by default (`nativeZipLevel`, property `jr.nativeZipLevel`, 0 to 9; the zip is the same bytes for the same library and level). Turning native on does not mean anything compiles for you, so there is no `<native>true</native>`: a platform runs native only if you hand the plugin that platform's library, and the build fails if you declare one that is missing or is not the right kind of file.

1. Build the library with GraalVM's `native-image --shared` for the platform, with the jr entry points in it: an exported `jr_main(thread, argc, argv)` (a `@CEntryPoint` that calls your `main`, returns the exit code and joins your non-daemon threads) and, optionally, `jr_set_exit_callback(thread, void(*)(void))` and `jr_set_property(thread, key, value)` (a `@CEntryPoint` that calls `System.setProperty`, so the app sees the same `io.github.jarrunner.jr.*` properties as on a JVM; without it jr-apputils finds no config in a native run); `--shared` itself exports `graal_create_isolate`. The first app to do this and its entry class are described in jr's `docs/apps.md`, "A GraalVM native image inside jr's process".
2. Declare each library, per platform (`windows-x86_64`, `windows-aarch64`, `macos-arm64`, `macos-x86_64`, `linux-x86_64`, `linux-aarch64`), pointing at the file the build produced:

```xml
<nativeLibraries>
  <nativeLibrary>
    <platform>windows-x86_64</platform>
    <file>${project.build.directory}/native/myapp.dll</file>
  </nativeLibrary>
</nativeLibraries>
<nativeUrl>https://github.com/me/myapp/releases/download/v${project.version}/{name}-{platform}-{sha8}.{ext}.zip</nativeUrl> <!-- optional -->
<nativeVerify>crc32</nativeVerify> <!-- optional: crc32 (default), sha256 or none, the check jr makes at every launch -->
```

3. The plugin writes, for each platform, `<name>-<platform>-<sha8>.<dll|dylib|so>.zip` (a flat zip holding the library as `<name>-<platform>.<ext>`, the same bytes every time) into the release folder and SHA256SUMS, and bakes the zip's SHA-256, the library's CRC32 and SHA-256 and the address into the exe's config. Without `nativeUrl` the address is the release's base url (`releaseBaseUrl`, else the folder of `jarUrl`) plus the zip's name. An exe takes only its own platform's entry; a platform you did not list runs the jar, which stays the fallback for every platform.

What the guard checks for every declared library, and fails the build when it is not so: the file exists (a CI step that should have brought another platform's library but did not fails by name); on Windows, the PE export table: the right machine (x86_64 or aarch64) and the exports `jr_main` and `graal_create_isolate`; on macOS and Linux, the Mach-O (dylib, right CPU) or ELF (shared object, right CPU) header and that both names are in the file as whole symbol strings. The limit of the macOS and Linux check: it does not parse those formats' symbol tables, so it proves "a shared library of that platform that names jr's entry points", not that they work; a run of the baked exe is the proof of that. The message of a failed check says that jr and the plugin do not compile native images, that the library must come from `native-image --shared` for that platform with the jr entry points, and points here.
**Licence:** binaries built with Oracle GraalVM are under the GraalVM Free Terms and Conditions (free redistribution, no fee may be charged for them or for a product that bundles them). Anyone who charges for an app should build it with GraalVM Community Edition instead.

## macOS (1.2.0)

**A Windows-only app has nothing to do here.** `platforms` defaults to `windows`, and none of the `macos*` settings below, nor the permission check, is read unless `macos` is listed in `platforms` (or a build passes `-Djr.platforms=macos`). Read on only when the app is also built for a Mac.

`platforms` (`jr.platforms`): `windows` (default), `macos` and/or `linux` (see "Linux" below). The Windows exes are stamped with Windows' own resource calls, so they are built only on Windows. The macOS outputs are built on any OS, Windows and CI included, and land in `target/jr/macos/`:

- **A GUI app or a command-line tool.** Both are built the same way; what differs is how the user installs them. A GUI app runs `-Xjr:install` (usually through its own `install` command) and becomes an `.app`. A command-line tool is only copied into `~/.local/bin` and stays a plain binary with no Dock tile: do not call `-Xjr:install` or jr-apputils' `Install` for it.
- `macosForms` (`jr.macosForms`): `binary` (default) and/or `app`.
  - `binary` is one file, `<name>`, with the app's config embedded in it. It copies and installs like any command-line tool. Since PRP-42 it also carries its app: the Info.plist, PkgInfo and the icon (one PNG image, 512 px if it fits beside the config, else 256 px; a 512 px `.png` given as the icon is used byte for byte, so a hand-optimized palette PNG stays small). `<name> -Xjr:install` writes `~/Applications/<Display Name>.app` from them, copies the binary into it, and links `~/.local/bin/<name>` to that copy, so one file is both the app (Dock, Finder, Launchpad) and the command. jr (1.6.1 or newer) signs that app ad hoc, so it passes `codesign --verify --strict`, and started through the link it keeps the app's identity. After `-Xjr:update` replaces that binary, its next launch rewrites the bundle's files from it. The same files go into the `app` form's binary, with the same Info.plist, so jr leaves a plugin-built bundle as it is.
  - `app` is `<Display Name>.app` (Info.plist, the binary, the icon) plus `<name>-<version>-macos.zip` of it, which is the single file to download. The zip keeps the executable bit. The app never carries the jar: as on Windows, `source=path` names the build's own jar (or `jarPath`), and `maven`/`url` are downloaded by jr into its cache, so a new jar needs no new app. For an app meant to run on other Macs, use `maven` or `url`. When the build runs on a Mac, Apple's `codesign` seals the bundle ad hoc; built elsewhere, the zip is unsealed (`codesign -v` says so) until the app is first launched, when jr 1.6.1 or newer signs it ad hoc.
- `macosArchitecture` (`jr.macosArchitecture`): `arm64`, `x86_64`, or `universal` (default; one fat binary for both).
- `macosIcon`: a `.png`, `.icns`, or PNG-entry `.ico`; default `icon`. `macosNoIcon` (`jr.macosNoIcon`) leaves the icon out. Inside the app, jr passes `-Xdock:name` and `-Xdock:icon` to Java, so the Dock shows the app's name and icon rather than "java".
- `macosDisplayName` (default `productName`, else `name`), `macosBundleId` (default `appId` with `:` as `.`). The app needs macOS 13 or later.
- **Permissions (PRP-61): what the app needs from macOS is said up front, and the build checks.** On Windows an app just runs; on a Mac the microphone, the camera, the Documents, Desktop and Downloads folders and more need a sentence in the Info.plist, and without it macOS gives the app silence instead of the thing, with no error anywhere. Apps get built and tried on Windows, so the sentence is forgotten. The build therefore gathers it from four places and checks the last:
  1. **Libraries declare what they need.** A library that records sound ships `META-INF/jarrunner/macos-permissions/<library>.json` in its own jar: `{"permissions": {"NSMicrophoneUsageDescription": "Dictation records what you say and turns it into text."}}`. The plugin reads these out of the jar it hashes (shaded libraries included) and writes the keys, so an app that uses the library cannot forget them. This is how a Cordova plugin or an Expo config plugin brings its own Info.plist key. Use a unique file name (the library's artifactId), so shading never merges two of them.
  2. **The app declares its own, and may reword a library's sentence:** `macosPermissions`, any Info.plist key (or an alias: `microphone`, `camera`, `documents`, `desktop`, `downloads`, `removableVolumes`, `networkVolumes`, `speechRecognition`, `appleEvents`, `localNetwork`, `bluetooth`, `contacts`) to the sentence the person reads when macOS asks. The aliases are shorthand, not a closed list. `screenRecording`, `accessibility`, `inputMonitoring` and `fullDiskAccess` have no Info.plist key: macOS gives no prompt, someone turns them on in System Settings, Privacy and Security, and their text goes only into the report.

     ```xml
     <macosPermissions>
       <documents>Opens and saves the files you choose in your Documents folder.</documents>
       <microphone>The notes app listens while you dictate into a note.</microphone>
     </macosPermissions>
     ```
  3. **`macosInfoPlist` still works:** a usage key set there counts as declared. Other keys (`LSUIElement`, ...) belong there.
  4. **The safety net: what the jar's classes suggest.** The build looks through every class for uses that need a permission: a recording line (`javax.sound`'s `TargetDataLine`), a webcam library, screen capture, global key listening, `osascript`. If it finds one that nothing declared, it reports it, as Apple's own submission check does for the App Store. On a **release build** (`release=true`, or `source=url`) that stops the build; on any other build it warns. Path strings such as `/Documents` only produce a hint in the log. Library code that the app never calls is found too: say so with a reason, which silences just that suspicion and is written into the report:

     ```xml
     <macosPermissionsNotNeeded>
       <microphone>The recording code in the library is never called.</microphone>
     </macosPermissionsNotNeeded>
     ```

  An app where nothing is declared or suspected needs nothing in the pom. `macosPermissionsCheck` (`jr.macosPermissionsCheck`): `auto` (default), `fail` (every build stops) or `warn` (nothing stops). The build also writes `target/jr/macos/<name>.permissions.txt`, a plain-text list of what the app will ask for, whose sentence, and what is turned on by hand, to hand to whoever approves the app on a Mac. A scan is a nudge, never a proof: it cannot see reflection, native code or the folders a user picks, so check each prompt on a real Mac, with the app started by `open` and not from a terminal.
- **File types (`macosDocumentTypes`, `macosImportedTypes`).** So Finder offers the app in Open With and it can be made the default for a kind of file, declare the kinds it opens; the plugin writes `CFBundleDocumentTypes` (and `UTImportedTypeDeclarations`) into the Info.plist of both forms. A `documentType` has a `name`, a `role` (`Editor` default, `Viewer`), a `rank` (`Alternate` default: offered in Open With; `Default`: preferred over an alternate; `Owner`) and `utis` and/or `extensions`. A type macOS has no name for (an extension no system type covers) is named by an `importedType` (`identifier`, `description`, `conformsTo`, default `public.data`, and `extensions`), and a `documentType` lists its identifier among its `utis`:

  ```xml
  <macosDocumentTypes>
    <documentType>
      <name>Markdown document</name>
      <rank>Default</rank>
      <utis><uti>net.daringfireball.markdown</uti></utis>
    </documentType>
  </macosDocumentTypes>
  ```

  Declaring only makes the app offered. Receiving the file that was opened is the app's own job (in Java, `Desktop.setOpenFileHandler`; not yet tried under jr). Making it the default is the person's choice in Finder (Get Info, Open with, Change All), or a Launch Services setting.
- Tested on a real macOS runner: the `macos` workflow builds `examples/macos-check` and `check.sh` verifies the Info.plist keys, the signature, `-Xjr:install`, and that Launch Services offers the installed app for its declared file types and not for an undeclared one. A runner has no person at its screen, so a permission prompt itself is not seen there.
- With `source=path` and no `jarPath`, a `binary` built on a Mac runs the build's own jar, as on Windows. Built anywhere else it expects `<jar name>` beside itself.
- How the config gets in: jr's macOS build carries an empty `__DATA,__jrc` section (32 KB since PRP-42; jr 1.3.1 and earlier: 16 KB). The plugin writes the config there, followed by the app's bundle files (below), and recomputes the affected page hashes of the binary's ad-hoc signature, so the result runs on Apple silicon without a Mac in the build. jr reads its config from there and from nowhere else, as on Windows.
- Signing: ad hoc only, with no Apple Developer ID. A copy downloaded with a browser is blocked by Gatekeeper until the user allows it (System Settings, Privacy & Security, Open Anyway). Installing with `curl` avoids that. See jr's `docs/macos.md`.
- In a release, the binary and the app's zip are published, listed in `SHA256SUMS`, and written into the update file (PRP-42): the binary under `exe`, the zip under `app`, each keyed `macos-<architecture>` (`macos-universal`, `macos-arm64`, `macos-x86_64`). `-Xjr:update` on a Mac replaces a bare binary in place, and an app as a whole bundle (see jr's `docs/development.md`, self-update). Needs a jr release whose macOS build has `-Xjr:update` (after 1.3.1).

## Linux (1.10.0)

`platforms` takes `linux` too (`-Djr.platforms=linux`, or with the others: `windows`, `macos`, `linux`). Like the macOS outputs, the Linux binaries are built on any OS, Windows and CI included, and land in `target/jr/linux/`:
- `linuxArchitectures` (`jr.linuxArchitectures`): `x86_64` and/or `aarch64` (`arm64` is taken as `aarch64`); default both. Each is `<name>-linux-<arch>`, for any distribution with glibc 2.17 or newer.
- How the config gets in: the plugin appends it to the jr-linux binary of that architecture (the config, its length as 4 little-endian bytes, then `JRCTAIL1`), which jr 1.7.0 and later reads from `/proc/self/exe`. Nothing else in the binary changes. Building again replaces the config.
- `source=path` with no `jarPath`, built on another OS: the build machine's path means nothing on Linux, so the binary expects the jar beside it (it logs this). Built on Linux, it runs the build's own jar, as on Windows.
- In a release, each binary is published under its own name, listed in `SHA256SUMS`, and written into the update file under `exe`, keyed `linux-x86_64` and `linux-aarch64`, the keys `-Xjr:update` looks for on Linux.
- Not on Linux yet: `-Xjr:install` (macOS only; put the binary on the PATH yourself, `~/.local/bin` is usual) and native libraries (the jar runs).

## The release folder (1.2.0)

For a release build (`source=url`, or `release=true`) the goal also writes everything a release publishes into `releaseDirectory` (default `target/jr/release`, emptied first), so no script has to assemble it:

- the exe(s), and the jar under the file name its `jarUrl` downloads, copied from the very jar whose SHA-256 the exe carries;
- `version.txt` (the version, no newline) and any `releaseFiles` (each must exist, or the build fails naming it);
- `SHA256SUMS`, `<sha256>  <name>` per file, sorted, LF: the format `sha256sum` writes;
- `<name>.update.json`, jr's update format 1: this release first, with each exe's SHA-256 and its url (`releaseBaseUrl`, default `jarUrl`'s folder, plus the exe's name), the channel (`updateChannel`, default `stable`) set to this version, and, from `updateMergeFrom`, the channels and other releases of the previous update file. Publish it at `updateUrl`.

Parameters: `release` (`jr.release`), `releaseDirectory`, `releaseBaseUrl` (`jr.releaseBaseUrl`), `releaseFiles` (a list), `updateMergeFrom` (`jr.updateMergeFrom`).

**One jar per platform.** When the jar carries one platform's natives (JavaFX does), build once per jar: for example `-Pwin` for the Windows exe, then the Apple silicon jar with `-Djr.platforms=macos -Djr.macosArchitecture=arm64`, then the Intel one with `x86_64`, each run with `-Djr.updateMergeFrom=<the update file of the run before>`. A run whose version is already in that file keeps that release's platforms and adds its own, so the last run's update file lists them all. Gather the runs' release folders into one GitHub release. A single-architecture macOS binary and zip carry the architecture in their release names (`myapp-macos-arm64`, `myapp-1.0-macos-arm64.zip`), so both fit in one release; a universal build keeps `myapp` and `myapp-1.0-macos.zip`. jr on a Mac takes `macos-universal` if the release has it, else its own architecture's entry. When the jar is the same for every platform, one run with the default universal binary is all it takes.

The jrc-json it writes is kept beside the exe as `<name>.jrc.json`, for review; the exe never reads it from there.

The app receives its whole config as `-Dio.github.jarrunner.jr.<path>` properties; [jr-apputils](https://github.com/jarrunner/jr-apputils) reads them (`JrApp`) and gives the app its own update and install commands.
