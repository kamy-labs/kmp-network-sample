# kmp-network-sample

A Compose Multiplatform app for Android and iOS that shows how to use two libraries:

| Library | What it does | Use it when |
|---|---|---|
| [kmp-network](https://github.com/kamy-labs/kmp-network) | Calls JSON APIs, with retries and token refresh | You need an API client for any backend |
| [kmp-auth](https://github.com/kamy-labs/kmp-auth) | Guest login, logout and a secure session. Includes `kmp-network` | Your backend has the `/auth/v1` API it needs |

To add them to your own app, follow the README of the library you need.

## Run the sample

You need JDK 17 or later and the Android SDK. For iOS you also need a Mac with Xcode.

**1. Get the code.** The libraries are Git submodules:

```shell
git clone --recurse-submodules git@github.com:kamy-labs/kmp-network-sample.git
```

If you already cloned it without them, run `git submodule update --init`.

**2. Add the test server (optional).** Without it, the app runs but the login demo is off. Add these lines to
`local.properties` in the project folder. Git ignores this file, so the key stays on your computer.

```properties
qa.baseUrl=https://your-qa-server
qa.key=your-key
```

**3. Run it.**

- **Android:** run `androidApp` from Android Studio, or `./gradlew :androidApp:installDebug`.
- **iOS:** open the [iosApp](iosApp) folder in Xcode and run it. For a real iPhone, set your `TEAM_ID` in
  [Config.xcconfig](iosApp/Configuration/Config.xcconfig) and don't commit it.

## What the app shows

| On the screen | Library | Code |
|---|---|---|
| Load user, missing user, language header | `kmp-network` with a public test API | [NetworkDemo.kt](shared/src/commonMain/kotlin/com/tk/network/sample/NetworkDemo.kt) |
| Guest login, expired and rejected tokens | `kmp-network` with its own small in-memory session | [AuthDemo.kt](shared/src/commonMain/kotlin/com/tk/network/sample/AuthDemo.kt), [DemoSession.kt](shared/src/commonMain/kotlin/com/tk/network/sample/DemoSession.kt) |
| The "kmp-auth" status line | `kmp-auth` | [Auth.kt](shared/src/commonMain/kotlin/com/tk/network/sample/Auth.kt) |

The login buttons don't use `kmp-auth` yet, so they don't change its status line. In your own app, use `AuthManager`
rather than copying `DemoSession`.

## Where to look when you copy the setup

| File | What to copy |
|---|---|
| [settings.gradle.kts](settings.gradle.kts) | `includeBuild` for each library |
| [shared/build.gradle.kts](shared/build.gradle.kts) | The dependencies, and reading the key from `local.properties` |
| [Auth.kt](shared/src/commonMain/kotlin/com/tk/network/sample/Auth.kt) | Creating the `AuthManager` |
| [SampleApplication.kt](androidApp/src/main/kotlin/com/tk/network/sample/SampleApplication.kt) and [AndroidManifest.xml](androidApp/src/main/AndroidManifest.xml) | Starting it on Android |
| [MainViewController.kt](shared/src/iosMain/kotlin/com/tk/network/sample/MainViewController.kt) | Starting it on iOS |

## Project structure

```
androidApp/            Android app
iosApp/                iOS app (Xcode project)
shared/                Shared code and Compose UI
modules/kmp-network/   Library (submodule)
modules/kmp-auth/      Library (submodule)
```

The design and the reasons behind it are in [PLAN.md](PLAN.md).
