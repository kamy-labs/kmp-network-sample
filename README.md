# kmp-network-sample

A Compose Multiplatform app for Android and iOS that shows how to use two libraries:

| Library | What it does | Use it when |
|---|---|---|
| [kmp-network](https://github.com/kamy-labs/kmp-network) | Calls JSON APIs, with retries and token refresh | You need an API client for any backend |
| [kmp-auth](https://github.com/kamy-labs/kmp-auth) | Guest login, logout and a secure session. Includes `kmp-network` | Your backend has the `/auth/v1` API it needs |

To add them to your own app, follow the README of the library you need, or
[let an AI assistant do it](#add-the-libraries-with-an-ai-assistant).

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
- **iOS:** open the [iosApp](iosApp) folder in Xcode and run it. For a real iPhone, create
  `iosApp/Configuration/Config.local.xcconfig` with the line `TEAM_ID=your-team-id`. Git ignores this file.

## What the app shows

| On the screen | Library | Code |
|---|---|---|
| Load user, missing user, language header | `kmp-network` with a public test API | [NetworkDemo.kt](shared/src/commonMain/kotlin/com/tk/network/sample/NetworkDemo.kt) |
| Guest login, logout, delete account, and the session status | `kmp-auth` | [AuthDemo.kt](shared/src/commonMain/kotlin/com/tk/network/sample/AuthDemo.kt) |

The session is saved on the device, so you stay signed in after closing and reopening the app.

The app prints its network calls. On Android, filter Logcat by `tag:System.out`. On an iPhone, run the app from Xcode and
filter the console by `HttpClient`. More about this in
[kmp-network](https://github.com/kamy-labs/kmp-network#network-log).

## Where to look when you copy the setup

| File | What to copy |
|---|---|
| [settings.gradle.kts](settings.gradle.kts) | `includeBuild` for each library |
| [shared/build.gradle.kts](shared/build.gradle.kts) | The dependencies, and reading the key from `local.properties` |
| [Auth.kt](shared/src/commonMain/kotlin/com/tk/network/sample/Auth.kt) | Creating the `AuthManager` |
| [SampleApplication.kt](androidApp/src/main/kotlin/com/tk/network/sample/SampleApplication.kt) and [AndroidManifest.xml](androidApp/src/main/AndroidManifest.xml) | Starting it on Android |
| [data_extraction_rules.xml](androidApp/src/main/res/xml/data_extraction_rules.xml) and [backup_rules.xml](androidApp/src/main/res/xml/backup_rules.xml) | Keeping the session out of Android backups |
| [MainViewController.kt](shared/src/iosMain/kotlin/com/tk/network/sample/MainViewController.kt) | Starting it on iOS |

## Add the libraries with an AI assistant

Open your app's project in an AI coding assistant that can edit files and run commands, such as Claude Code or Cursor.
Fill in the first part of this prompt and paste it. Don't put API keys in the prompt.

```text
Add the Kotlin Multiplatform libraries kmp-network and kmp-auth to this app.

About my app:
- Library: <kmp-auth if my backend has the /auth/v1 API, otherwise only kmp-network>
- Base URL: <https://api.example.com, or the name of the setting that holds it>
- Extra headers for every call: <none, or the header names>
- Existing login or networking code: <none, or where it is>

Read these first, and follow them instead of guessing the API:
- https://github.com/kamy-labs/kmp-network (README.md)
- https://github.com/kamy-labs/kmp-auth (README.md)
- https://github.com/kamy-labs/kmp-network-sample (a working example; its README lists the files to copy from)

Before you change anything:
1. Check that this is a Kotlin Multiplatform project, and compare its Kotlin, Android Gradle Plugin and minSdk versions
   with the requirements in the READMEs. If they don't fit, stop and tell me.
2. Find the shared module, the Android Application class, the iOS entry point, and any existing login, token storage
   and networking code.
3. Show me a short plan and your questions, and wait for my answer.

Then work in small steps, and build Android and iOS after each one:
1. Add the libraries as Git submodules in modules/, with includeBuild and the dependency. kmp-auth needs kmp-network
   next to it, in the same folder.
2. With kmp-auth: create one AuthManager when the app starts, on Android and iOS. With only kmp-network: create one
   ApiClient.
3. With kmp-auth: choose the screen from authState (Loading, SignedOut, SignedIn). Add guest login, logout and account
   deletion, and show a message for SessionEvent.Expired.
4. Send the app's API calls through the ApiClient (authManager.apiClient with kmp-auth) and handle ApiResult.Failure.
5. With kmp-auth: keep the session out of Android backups, as its README describes.

Rules:
- Don't edit the code in modules/.
- Don't write your own token storage, token refresh or retries. The libraries do this.
- Don't put keys, tokens or private server addresses in files that Git tracks.
- Use an app version with three parts, such as 1.0.0. The server may reject 1.0 with AUTH_VALIDATION_FAILED.
- Turn on enableLogging in debug builds only.
- kmp-auth has only guest login so far. Don't invent Google, Apple or Facebook login.
- Ask me before you remove existing login code. Users who are signed in with it may have to log in again.
- Don't commit or push. I will review the changes first.

At the end, tell me what you changed, what you built and tested, and what I should check on a real phone: login, reopening
the app, logout, and logout without a connection.
```

Review the changes before you commit them, as you would with any other code.

## Project structure

```
androidApp/            Android app
iosApp/                iOS app (Xcode project)
shared/                Shared code and Compose UI
modules/kmp-network/   Library (submodule)
modules/kmp-auth/      Library (submodule)
```

The design and the reasons behind it are in [PLAN.md](PLAN.md).
