# Third-party notices

WebDAV-sync is released under the [MIT License](LICENSE). The app bundles open-source libraries that keep their own licenses. The complete list is in the app under **Settings → About → Open-source licenses**, with the full license text for each library. The list is generated from the release build's dependencies by the [AboutLibraries](https://github.com/mikepenz/AboutLibraries) Gradle plugin.

| License | Libraries |
|---|---|
| Apache License 2.0 | AndroidX / Jetpack (Compose, Room, WorkManager, DataStore, Navigation, Hilt integration, and others), Kotlin and kotlinx, Ktor, OkHttp, Okio, Dagger/Hilt, Guava, Tink, Gson, UnifiedPush connector, AboutLibraries |
| MIT License | SLF4J API |
| BSD 3-Clause License | Protocol Buffers (as repackaged by `androidx.datastore`) |
| Mozilla Public License 2.0 | dav4jvm (see below) |

Build-time tools that are not in the APK (the Android Gradle plugin, KSP, the Room and Hilt compilers, R8, ASM) are not listed.

## dav4jvm

- Project: <https://github.com/bitfireAT/dav4jvm>
- Version: 6.0.1
- Copyright: bitfire web engineering GmbH and contributors
- License: [Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/)

The APK contains a modified executable form of dav4jvm. During the build, [`Dav4jvmFactoryVisitor.kt`](buildSrc/src/main/kotlin/org/vovchenko/webdavsync/build/Dav4jvmFactoryVisitor.kt) rewrites the upstream jar so the CalDAV and CardDAV property factories are no longer registered, and R8 then removes the unused classes. No other dav4jvm code is changed.

The source code form of dav4jvm 6.0.1 is available from the project link above (tag `6.0.1`). The rewriting step is part of this repository and is licensed under the MIT License; it does not contain dav4jvm source code. The rest of WebDAV-sync is a separate work that uses dav4jvm as a library (a "Larger Work" under MPL-2.0 section 3.3) and remains under the MIT License.
