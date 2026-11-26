# Free JSON Viewer

A free, open source Android app to view, copy, find, edit and merge JSON files. Written in Kotlin with Jetpack Compose.

## Features

- **Text view**: syntax colours, line numbers and long-press selection. Very long lines, such as minified JSON, are split so they scroll smoothly.
- **Tree view**: collapsible objects and arrays, with expand all and collapse all.
- **Copy**: the whole document, a one-line version, or a single node's value, key or path (for example `$.items[1].title`).
- **Find**: in both views, with a match count, previous and next, and a case toggle. In the tree it opens the parents of each match.
- **Edit**: a text editor that checks the JSON as you type and points to the line and column of an error. In the tree you can edit a value, rename a key, and add, duplicate or delete nodes. Undo and redo cover both.
- **Merge**: merge one or more files, or the clipboard, into the open document. You choose which side wins a conflict and how arrays combine, then review the list of changes and the result before applying.
- **Files**: open, save, save as and share, a recent-files list, and opening `.json` files from other apps. The open document, including unsaved edits, is restored when the app is closed or killed.

Opening and saving a file never changes values you did not touch: object keys keep their order and numbers keep their exact text.

## Merge options

| Option | Choices |
| --- | --- |
| When both have a different value | Use incoming, or keep current |
| Arrays | Treat as one value, append, append new items only, or merge by position |
| Nulls | Optionally, an incoming `null` removes the key |

Objects are always merged key by key. Keys keep the order of the current document, and new keys are added at the end.

## Limits

- Files over 16 MB are refused.
- The text editor is turned off above 1 million characters. The tree view still edits those documents.
- Copying more than about 400,000 characters to the clipboard is refused; use Share or Save as instead.
- Formatting, and any edit made in the tree, rewrites the whole file with the chosen indent.
- Only strict JSON is accepted: no comments, trailing commas or single quotes.

## Build

You need JDK 17 and the Android SDK (platform 36).

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit tests
./gradlew bundleRelease        # app/build/outputs/bundle/release/app-release.aab
```

Release builds are signed when `keystore.properties` exists at the project root (it is not committed):

```properties
storeFile=/path/to/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

Without it, release builds are unsigned. Google Play listing text and graphics are in `play-store/`; the website and privacy policy (GitHub Pages, served from `docs/` on `main`) are in `docs/`.

The app needs Android 8.0 (API 26) or later. Its application ID is `in.krishnapaul.jsonviewer`.

## Project layout

| Path | Contents |
| --- | --- |
| `app/src/main/java/in/krishnapaul/jsonviewer/json/` | Parser and writer, node paths, merge, search, and the text index used by the text view. No Android dependencies. |
| `app/src/main/java/in/krishnapaul/jsonviewer/MainViewModel.kt` | Document state, undo, find, merge sessions, file access and session restore. |
| `app/src/main/java/in/krishnapaul/jsonviewer/ui/` | Compose screens: text view and editor, tree view, merge screen. |
| `app/src/test/` | Unit tests for the parser, merge, paths, search and text index. |

## Author

Krishna Paul: [krishnapaul.in](https://krishnapaul.in), [@krishnapaul242](https://github.com/krishnapaul242)

## License

[MIT](LICENSE)
