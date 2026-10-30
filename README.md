# SQLab

An offline Oracle SQL and PL/SQL workbench for Android and iPhone, made for BDDAV-style courses.
One Kotlin codebase (Compose Multiplatform); the database is SQLite bundled in the app, with an
Oracle compatibility layer and a PL/SQL simulator on top. See `DESIGN.md` for what it emulates.

## What's in the app

- **Editor**: tabs, syntax colors, line numbers, Run statement (▶) / Run script (⏩), live Oracle checks,
  autocomplete, a symbol bar above the keyboard, snippets, find & replace, undo/redo, format, autosave.
- **Results / Output / Problems / History** panel, like SQL Developer's grid and Script Output.
- **Schema**: tables, columns, keys, row counts, data, DDL, procedures, functions, triggers.
- **Files**: several databases and scripts; open `.sql`, `.db` and exercise `.json` files; share them.
- **Practice**: write your own questions with a hidden reference query, then test yourself.
  Share a set with classmates as a `.json` file.
- First launch creates the database `commandes` (the exercise sheet's schema with test data),
  the sheet's 41 questions as a script, and a PL/SQL examples script.

## Build for Android

1. Install **Android Studio** (2024.2 or newer).
2. **File → Open** and choose this `SQLab` folder. Wait for the Gradle sync to finish.
   The first sync downloads Kotlin, Compose and Android libraries.
3. Plug in your phone (with USB debugging on) or start an emulator, pick the `composeApp`
   run configuration, and press **Run**.

To get an APK to share with classmates:

```bash
./gradlew :composeApp:assembleRelease
```

The file is `composeApp/build/outputs/apk/release/composeApp-release.apk`. It is signed with the
debug key, so it installs directly; classmates need to allow "Install unknown apps" once.

## Build for iPhone (on your Mac)

1. Install **Xcode** (15 or newer) and open it once to install its components.
2. Make sure Java 17+ is available to Gradle. Android Studio's bundled JDK works:
   `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
3. Open `iosApp/iosApp.xcodeproj` in Xcode.
4. Select the **iosApp** target → **Signing & Capabilities** → choose your **Team**
   (a free Apple ID works for your own phone), or put your team ID in `iosApp/Configuration/Config.xcconfig`.
5. Choose your iPhone or a simulator and press **Run**. The first build compiles the Kotlin
   framework through Gradle and takes several minutes.

If Xcode can't find `java`, run the Gradle step once from Terminal:
`./gradlew :composeApp:embedAndSignAppleFrameworkForXcode` is called by Xcode; you can also run
`./gradlew :composeApp:linkDebugFrameworkIosSimulatorArm64` to check the Kotlin side builds.

## Project layout

```
composeApp/src/commonMain/kotlin/dz/kay/sqlab/
  engine/   SQL engine: lexer, script splitter, Oracle translation and checks, errors, sessions,
            ALTER TABLE rebuilds, triggers, formatter, autocomplete, result comparison
  plsql/    PL/SQL simulator: parser, compile checks, interpreter, built-in functions
  app/      app state, settings, samples
  ui/       Compose screens: editor, schema, files, practice, settings
  platform/ file access and sharing (expect/actual)
composeApp/src/androidMain   Android entry point and file sharing
composeApp/src/iosMain       iOS entry point and file sharing
iosApp/                      Xcode project
```

## Tests

The engine (everything in `engine/` and `plsql/`) was tested against real SQLite with 186 checks,
including every question of the revision sheet, Oracle error codes, sequences, ALTER TABLE,
procedures, functions, cursors, exceptions and triggers.

## Known limits

- PL/SQL is simulated: packages, `TYPE … IS RECORD/TABLE`, `BULK COLLECT`, `MERGE` and `GOTO`
  aren't supported yet. Check important code on a real Oracle database before an exam.
- Auto-commit: every change is saved immediately, so `ROLLBACK` doesn't undo anything.
- The interface is in English; the sample scripts are in French.

## Desktop (Linux, Windows, macOS)

Run it from the project folder with `./gradlew :composeApp:run` (JDK 17). Wide windows get an IDE-style
layout: activity bar, explorer tree, editor and results, status bar.

Installers: on GitHub, open **Actions → Desktop installers → Run workflow**. It builds a macOS `.dmg`,
a Windows `.msi` and, for Linux, a `.deb` (Debian, Ubuntu, Mint, Pop!_OS), an `.rpm` (Fedora, openSUSE) and a
portable `SQLab-linux-x86_64.tar.gz` for any other distro; download them from the run's **Artifacts**. Each one
is built on its own operating system, so they can't all be made on one computer. The Linux ones are built on
Ubuntu 22.04 so the `.deb` installs on 22.04 and newer.
