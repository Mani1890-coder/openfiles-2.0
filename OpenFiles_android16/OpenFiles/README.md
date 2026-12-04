# OpenFiles

An open-source Android 16 (API 36) file manager written in Kotlin with Jetpack Compose and Material 3.

OpenFiles uses **only documented Android APIs**: no Shizuku, no root, no ADB, no hidden APIs, no
security bypasses. It is built to be honest about what Android forbids. A folder that Android will not
let it read is reported as *blocked*, never shown as *empty*.

> **Build status:** the source was written without access to an Android SDK, so it has **not been
> compiled or run on a device yet**. Open it in Android Studio, build, and please report any compile
> error as an issue. Expect small fixes (for example library version bumps).

## What it can and cannot do on Android 16

| Location / API | What Android allows | OpenFiles behavior |
|---|---|---|
| Shared storage with **All files access** (`MANAGE_EXTERNAL_STORAGE`) | Direct path access to shared storage, except `Android/data` and other apps' app-specific folders in `Android/data` and `Android/obb` | Full browse, copy, move, rename, delete, search |
| `Android/data/<other app>`, `Android/obb/<other app>` | **Blocked** for third-party apps since Android 11, even with All files access | Shows a "Protected by Android" screen and the closest alternatives. Never lists them, never shows them empty |
| `ACTION_OPEN_DOCUMENT_TREE` | Cannot grant the storage root, `Download`, `Android/data`, `Android/obb` (and subfolders) | Grants any other folder, including `Android/media`; persisted across reboots |
| Storage Access Framework generally | Reaches only what you could reach without All files access | Browse, copy, move, rename, delete inside granted trees |
| MediaStore | Images, video, audio with `READ_MEDIA_*`; other apps' non-media files only with All files access | Media library views, search, delete via system confirmation |
| This app's own `Android/data/<package>` | Always accessible | Accessible |
| System Files app | A separate system app; may or may not show protected folders on a given device | "Try the system Files app" button launches it (best effort, gives OpenFiles no access) |

Android 16 behavior-change notes relevant here (targetSdk 36): edge-to-edge cannot be opted out of
(handled with `enableEdgeToEdge()`), and predictive back is on by default (handled with Compose
`BackHandler`). The Android 16 developer documentation lists no change to the `Android/data` rules,
which date from Android 11. The **Restrictions screen** in the app runs live probes on your device so
you can see the real behavior instead of trusting this table.

### Telegram, WhatsApp and similar apps

If an app stores downloads in `Android/data/<package>`, no third-party file manager can open them.
Options that do work:

1. Look in `Android/media/<package>` (OpenFiles has a one-tap button). Many apps keep user-visible
   files there, depending on the app and version.
2. Use the app's own *Save to Downloads / Gallery / Export / Share* feature.
3. Use the system Files app; whether it shows the folder is up to the device.

## Features

- Browse all storage volumes, folders and subfolders; breadcrumb navigation
- Browse `Android/media`; inspect (and see the refusal for) `Android/data` and `Android/obb`
- Folder grants through the system picker, remembered via persistable URI permissions, revocable
- MediaStore library: Images, Videos, Audio, Documents, Downloads
- Open (via `FileProvider` or document URIs), copy, move, rename, delete, create folder, multi-select
- Name search across a folder tree; reports folders it could not search
- Clear permission-denied and protected-folder messages
- Restrictions and diagnostics screen with live probes

## Architecture

```
app/src/main/java/org/openfiles/app/
  MainActivity.kt                 edge-to-edge entry point
  data/
    FileNode.kt                   model + FsError / FsException
    StorageRestrictions.kt        path policy (Allowed / OwnAppDir / Blocked) + live probes
    Permissions.kt                runtime media permission logic per API level
    FileRepository.kt             RAW (java.io.File) and SAF (DocumentsContract) operations
    MediaStoreRepository.kt       MediaStore queries and delete requests
    FolderGrantStore.kt           persisted SAF grants (system list is the source of truth)
  ui/
    BrowserViewModel.kt           single UiState StateFlow, all operations
    OpenFilesRoot.kt              Scaffold, top bar, dialogs, activity-result launchers
    HomeScreen.kt / BrowserScreen.kt / RestrictionsScreen.kt
    UiUtils.kt                    intents, icons, formatting
    theme/Theme.kt                Material 3 with dynamic color
```

## Build and install

Requirements: Android Studio (current stable), JDK 17+ (bundled with Android Studio), Android SDK
Platform 36.

1. Clone the repository and open it in Android Studio. Let Gradle sync (it uses Gradle 8.13).
2. Connect a phone with USB debugging enabled, or start an Android 16 emulator, and press **Run**.
3. Or build an APK: `Build > Build Bundle(s) / APK(s) > Build APK(s)`. The file is
   `app/build/outputs/apk/debug/app-debug.apk`. Copy it to the phone and open it (allow installs from
   your file source when asked). End users need no PC or ADB; only developers building the app do.
4. Command line: install Gradle 8.13 and run `gradle assembleDebug` (or run
   `gradle wrapper --gradle-version 8.13` once to generate `gradlew`; the wrapper JAR is a binary that
   is not included in this source drop).
5. Release builds must be signed: `Build > Generate Signed Bundle / APK`.

On first launch tap **Grant** next to *All files access*; Android opens its settings page for the app.

### Google Play note

`MANAGE_EXTERNAL_STORAGE` is restricted by Google Play policy. File managers are a listed use case,
but you must apply for it. Distribution through GitHub or F-Droid has no such review.

## Known limitations

- Renaming media owned by other apps (needs a system write request) and moving media-library items
  are not implemented; the UI says so instead of failing silently.
- Copy and move across providers stream the data (slow for large trees); move falls back to
  copy-then-delete and deletes the source only after the copy succeeded.
- Search is a simple breadth-first name match (500 results max), not an index.
- No archive handling, thumbnails or trash yet. Contributions welcome.

## License

MIT, see `LICENSE`.
