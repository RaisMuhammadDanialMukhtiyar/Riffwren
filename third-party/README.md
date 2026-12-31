# Dependency sources and licences

Riffwren 0.1.18, version code 20, 30 December 2026

## Android and JVM inputs

In a Git checkout, follow [the setup steps](../BUILD.md#engine-and-source-inputs) to restore the engine AARs, managed libraries, source JARs and native runtime source archives from the complete release ZIP. Their checksums, notices and origin records are tracked here. The restored files stay local.

The packaging script reads the 22 runtime JARs and AARs in ../dependencies/runtime. Each has a matching source JAR in jvm. SOURCES.txt lists the origins and SHA-256 checksums. The corresponding Maven descriptors are in poms. UPSTREAM.sha256.txt records additional direct upstream references and the SHA-256 of the stored bytes. Gitiles text is decoded from base64 and the anti-XSSI prefix is removed from Gitiles JSON.

LibVLC's DisplayManager references AndroidX ContextCompat, LiveData and Observer. The local AAR does not supply its Maven dependency graph. The seven files in ../verification/androidx-runtime.txt supply those classes and required supporting libraries. These include AndroidX Core 1.6.0, Lifecycle Common, LiveData Core and Runtime 2.3.1, Arch Core Common and Runtime 2.1.0 and VersionedParcelable 1.1.1. The existing Collection and Annotation inputs remain in place. No app permissions have been added.

The aar-inputs directory preserves the resource and manifest inputs from the Android archives. AAPT2 consumes the libraries' res folders and generates resource IDs. The application uses its own AndroidManifest.xml. The upstream directory supplies the Media3 module and build logic files, all 83 original ExoPlayer string sets, Kotlin and Guava build metadata and selected upstream licence files. The exact compiled inputs are pinned independently, so modifying a dependency requires rebuilding it and updating its local pin. See ../BUILD.md for how to replace libraries and sign your copy.

JDK analysis also resolves types from JSR-305, Checker Qual, Error Prone annotations, J2ObjC annotations and Kotlin JVM annotations. The five JARs in ../dependencies/analysis are for verification only. Their sources, descriptors, provenance and the Checker Qual MIT licence are in analysis. They are excluded from D8. Apache 2.0 terms are in ../app/src/main/assets/licenses. The Gradle and Zig build tool notices are in build-tools.

## C++ runtime sources

The native-source archive at the top level of the complete release ZIP contains the matching VLC and libvlcjni sources, patches, recipes, contribution archives, upstream notices and instructions. It also contains the original review evidence. The release ZIP’s top-level rebuild folder describes the later build from the same inputs. Each shipped libc++_shared.so is stripped. Compare its loaded sections with the corresponding library in the official Linux SDK package using the recorded hashes. Symbol and debug tables can differ.

* For x86 and armeabi-v7a use Android NDK r21e (21.4.7075529). ndk/r21e contains the tagged AOSP external/libcxx, external/libcxxabi and external/libunwind_llvm archives, including Android.mk files and upstream notices. Use the AOSP paths in default.xml. The support, bionic header, NDK build, toolchain and compiler-rt inputs are separate. The Libcxx class in ndk/checkbuild.py uses the external/libcxx Android.mk and Application.mk files.
* For arm64-v8a and x86_64 use Android NDK r29 (29.0.14206865). ndk/r29 includes the libcxx, libcxxabi, libunwind and compiler-rt directories at the Android LLVM revision reported by the compiler. The Android toolchain recipe and patches in llvm-build.tar.gz match the revision in clang_source_info.md. Check the source index and apply the recorded patch set when starting from upstream. The NDK build imports the corresponding android_libc++/ndk runtime.

The public source supplements provide specific runtime trees, toolchain recipes, patches and headers. An entire Android platform checkout, prebuilt compilers, SDK, Gradle distribution and JDK are external prerequisites where applicable. The app rebuild uses the pinned dependencies. It does not bootstrap the upstream toolchains. Keep the complete notices and licence texts with these sources and any distributed copies. The combined work is supplied without warranty.
