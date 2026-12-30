# piko fork: build and test notes

Fork of [crimera/piko](https://github.com/crimera/piko). Fork-only patches go on `dev`, rebased on `upstream/dev`. Leave this file and those patches out of upstream PRs.

## Build

- Build from `dev` with JDK 21: `JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home ./gradlew :patches:buildAndroid`. The output is `patches/build/libs/patches-<version>.mpp`. JDK 27 fails in Android's `JdkImageTransform` (`jlink`).
- Supported X versions: classic X is `COMPATIBILITY_X` in `patches/src/main/kotlin/app/crimera/patches/twitter/utils/Constants.kt`; NewX is `COMPATIBILITY_NEW_X` in `patches/src/main/kotlin/app/crimera/patches/newx/utils/Constants.kt`.

## Get an APK for static analysis

- `apkeep -a 'com.twitter.android@<version>' -d apk-pure -o 'acknowledge_dangers=true,arch=arm64-v8a' .` (APKMirror returns 403 to scripts.)
- APKPure can serve modified APKs. Check the signer with `apksigner verify --print-certs` (it must be `O="Twitter, Inc."`), and never install that copy.

## Test a patch without a phone

Run `java -jar morphe-desktop-<v>-all.jar patch -p <mpp> --exclusive -e "<patch name>" --unsigned -o out.apk <base apk>` (from [MorpheApp/morphe-cli](https://github.com/MorpheApp/morphe-cli) releases), then read the injected code with `dexdump -d`.

## Obfuscated fields

- Extension code that reads X's fields through the compile-only stubs in `extensions/twitter/stub` and `extensions/newx/stub` depends on names that only hold for the supported X version. After a version bump, check every field it uses against the new APK's dexdump, because a wrong name fails only at runtime.
- Code whose fields are resolved at patch time, such as `HideUnfollowedVideosPatch.kt`, doesn't use stub names for them.
