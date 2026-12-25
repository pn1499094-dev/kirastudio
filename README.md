# Kira Motion Studio 0.2 (foundation)

- `animation/`: pure Kotlin engine (keyframes, easing, playback) and JVM tests
- `app/`: Compose editor (canvas, layers, properties, timeline), MVVM

Why: the engine has no Android imports, so it is quick to test; tracks are immutable, so Compose redraws reliably; each property has its own channel, so bones can reuse it.

Build: open in Android Studio (JDK 17), or push to GitHub and download the APK from Actions.
Command line: `gradle :animation:test :app:assembleDebug` (Gradle 8.9, Android SDK 35)

## Changelog 0.3
- Vector brush, line, rectangle, ellipse, eraser (whole object), fill; colors, size, opacity
- Undo/redo (100 immutable snapshots rather than command objects), delete layer
- Versioned JSON autosave, restored on launch

Status: not compiled or tested yet.

## 0.3.1
Bezier pen, select/edit points, polygon, pinch zoom, onion skin, keyframe dragging, timeline zoom, Open/Save as. Not compiled or tested yet.

## 0.3.2
Fixed Pen tap jitter and Select drag jumping; updated CI actions and dependencies; four more tests. Not compiled or tested yet.

## 0.3.3
Graph editor: value curves, drag keys, Bezier easing handles. Not compiled or tested yet.
