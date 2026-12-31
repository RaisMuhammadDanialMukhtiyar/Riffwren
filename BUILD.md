# Building Riffwren 0.1.18

The release application ID is `dev.zoop.player`. The installable test application uses `dev.zoop.player.dev`. Both have version code 20. The displayed package versions are 0.1.18 and 0.1.18-test. Both require Android 14 or newer (API 34) and target API 36. Choose one matching ABI for each device.

## Engine and source inputs

For a Git checkout, get `Riffwren-0.1.18-source.zip` from this repository's **Releases → Riffwren 0.1.18 (v0.1.18) → Assets**. GitHub's generated source archives contain only the Git tree. Place the complete release ZIP one directory above your checkout, or supply its actual local path. Run setup from the repository root before using either the packaging script or Gradle.

```sh
python verification/setup_inputs.py ../Riffwren-0.1.18-source.zip
python verification/setup_inputs.py --check
```

Setup uses Python 3.11 or newer and works offline. It checks the release SHA-256 before opening the ZIP, verifies each missing file against the tracked checksum lists and restores only those files. It leaves matching copies alone. If you modified a file, move it aside before restoring the release copy. The `--check` command only reads the installed inputs. The ZIP itself can be kept outside the checkout.

If you start from the complete release ZIP instead, extract it to a short path and enter `Riffwren`. It already contains the inputs. To rebuild or modify the engine, unpack `native-source-0.1.18.zip` from the release asset separately and follow its BUILD.md.

The engine is checked twice against verification/engines.sha256. All 22 JVM runtime files are in dependencies/runtime. Their checksums and public origin URLs are in verification/runtime.sha256 and verification/runtime-urls.txt. Source JARs are in third-party/jvm. Read third-party/README.md for resources, build definitions, analysis inputs and native runtime sources. Preserve the upstream terms and notices.

## APK build used for the test and release files

Use Python 3.11 or later, a JDK 17, Gradle 8.13, Zig 0.14.1 on PATH and the Android SDK. The original build host used Windows. Set up a tools folder outside the source tree with these paths.

* jdk/bin/java and jdk/include/jni.h from JDK 17
* gradle/lib with the Gradle 8.13 distribution, including its Kotlin 2.0.21 compiler
* sdk/platforms/android-36/android.jar and sdk/build-tools/35.0.0

Run the packaging script in the app root with a new output directory. The following examples use PowerShell.

```powershell
$tools = (Resolve-Path ../tools).Path
$env:JAVA_HOME = "$tools/jdk"
$env:PATH = "$tools/jdk/bin;$tools/sdk/build-tools/35.0.0;$env:PATH"
python verification/package.py $tools arm64-v8a ../build-arm64
python verification/package.py $tools armeabi-v7a ../build-arm32 --reuse ../build-arm64
python verification/package.py $tools x86 ../build-x86 --reuse ../build-arm64
python verification/package.py $tools x86_64 ../build-x64 --reuse ../build-arm64
python verification/verify_deps.py $tools ../build-arm64
```

For a standalone target, omit --reuse. Reuse is only for a trusted build from this checkout with the same SDK and compiler. Input hashes cover the generated resource IDs, Kotlin sources and Java library contents. The script always links the ABI's own thumbnail preview bridge against its LibVLC, packages its own libraries and checks the package, version and alignment. It produces two unsigned files per ABI. Debuggable mode is off. Zip timestamps and compiler details can affect file hashes.

Repeat the verify_deps.py command with each build directory for a JDK dependency audit. The analysis-only annotation JARs stay out of D8.

## Relinking, changing and installing

To change a library, edit the matching sources, rebuild the corresponding AAR or JAR, retain its file name and record its new SHA-256 in the appropriate local pin file. A local replacement does not need the original developer's signature. Preserve any new notices. Run the same build again without --reuse to relink the bridge and regenerate the app. Matching checksums are build provenance checks, not a restriction on modification.

Use Android build-tools apksigner to sign your copy with a key you control. Here is an example for the arm64 test package. Replace the keystore path with your own. Use the password prompt.

```powershell
apksigner sign --ks ../my-test.jks --out ../Riffwren-local.apk ../build-arm64/Riffwren-0.1.18-arm64-v8a-dev-unsigned.apk
apksigner verify --verbose --print-certs ../Riffwren-local.apk
zipalign -c -P 16 4 ../Riffwren-local.apk
adb install -r ../Riffwren-local.apk
```

Updates require a compatible signing identity. Use a separate profile, emulator or a different application ID when testing with your own key. Restore private media before any uninstall or app-data reset. Do not include a signing key in a source release.

## Developer checks

The optional Gradle project is for IDE use, lint and tests. Set ANDROID_HOME and JAVA_HOME. With a verified engine in place run `gradlew.bat -PriffwrenAbi=x86 :app:lintRelease :app:testDebugUnitTest`. Substitute the ABI as needed. The Gradle developer build resolves plugins and transitive dependencies and may package different assets than the pinned APK route above. Use the Python route to match this release. The Android device checklist is in verification/DEVICE-TESTS.md.
