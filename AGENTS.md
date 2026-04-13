# Repository Guidelines

## Project Structure & Module Organization
This repository is a single-module Android app built with Gradle Kotlin DSL. The root contains shared build files: `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, and the version catalog at `gradle/libs.versions.toml`. Application code belongs under `app/`. Use `app/src/main/java/com/example/player/` for Java sources, `app/src/main/res/` for Android resources, `app/src/test/` for local JVM tests, and `app/src/androidTest/` for device or emulator tests.

## Build, Test, and Development Commands
Run commands from the repository root.

- `.\gradlew.bat assembleDebug` builds the debug APK.
- `.\gradlew.bat testDebugUnitTest` runs local JUnit tests in `app/src/test`.
- `.\gradlew.bat connectedDebugAndroidTest` runs instrumentation tests on a connected device or emulator.
- `.\gradlew.bat lint` runs Android lint checks for the app module.

Prefer the Gradle wrapper instead of a system Gradle install so the project uses the pinned Android Gradle Plugin version.

## Coding Style & Naming Conventions
Use Java 11, matching the module compile options. Follow standard Android conventions: 4-space indentation, one top-level class per file, `PascalCase` for classes, `camelCase` for methods and fields, and lowercase package names such as `com.example.player`. Keep resource names lowercase with underscores, for example `activity_main.xml` or `ic_player_pause.xml`.

## Testing Guidelines
Unit tests use JUnit 4. Instrumentation tests use AndroidX JUnit and Espresso. Name test classes after the target class with a `Test` suffix, and prefer descriptive method names such as `playbackStarts_whenSourceIsValid`. Add JVM tests for logic that does not need Android framework APIs, and reserve `androidTest` for UI, context, or integration behavior.

## Commit & Pull Request Guidelines
This workspace does not include `.git`, so commit conventions cannot be verified from history. Use short, imperative commit subjects such as `Add player controls screen` or `Fix release ProGuard config`. Pull requests should describe user-visible changes, list test commands run, and include screenshots for UI changes. Link the related issue when one exists.

## Configuration Tips
Do not commit machine-specific changes from `local.properties`. Keep SDK paths local, and update dependency versions through `gradle/libs.versions.toml` instead of hardcoding versions in module build files.
