# Building

JDK 17 or later. Android needs the Android SDK, iOS a Mac with Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

| | |
|---|---|
| Tests | `./gradlew :core:jvmTest :shared:jvmTest` |
| Windows, Linux: run it | `./gradlew :shared:run` |
| Windows: its Bluetooth program, before the next line | `cd native/windows-ble && cargo build --release`, needs [Rust](https://rustup.rs) |
| Windows: installer | `./gradlew :shared:packageMsi` |
| Linux: package | `./gradlew :shared:packageDeb` |
| Android | `./gradlew :androidApp:installRelease` |
| iOS | `cd iosApp && xcodegen && open ProxView.xcodeproj`, choose your team, run |

GitHub builds all of them for every push to `main` and every pull request. A tag like `v0.1.0` makes a release with the files.

## Android updates

Without a key of your own each build has another one, and Android installs no update over another key. Make one, keep it:

```
keytool -genkeypair -keystore proxview.jks -alias proxview -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 proxview.jks
```

and store it as secrets of the repository: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
