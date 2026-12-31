import java.util.Properties
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.gradle.api.artifacts.transform.InputArtifact
import org.gradle.api.artifacts.transform.TransformAction
import org.gradle.api.artifacts.transform.TransformOutputs
import org.gradle.api.artifacts.transform.TransformParameters
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.provider.Provider
import org.gradle.api.artifacts.type.ArtifactTypeDefinition

/**
 * Gradle ArtifactTransform that re-zips ftpserver-core JARs, omitting
 * FtpResponseEncoder.class.  This ensures D8/R8 never sees that class
 * from the upstream library — only our local thread-safe patch survives
 * into the final DEX, eliminating the "defined multiple times" error.
 */
abstract class StripFtpEncoder : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    abstract val inputArtifact: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = inputArtifact.get().asFile
        val output = outputs.file(input.name)
        if (input.name.startsWith("ftpserver-core")) {
            ZipInputStream(input.inputStream().buffered()).use { zin ->
                ZipOutputStream(output.outputStream().buffered()).use { zout ->
                    var entry: ZipEntry? = zin.nextEntry
                    while (entry != null) {
                        if (entry.name != "org/apache/ftpserver/listener/nio/FtpResponseEncoder.class") {
                            zout.putNextEntry(ZipEntry(entry.name))
                            zin.copyTo(zout)
                            zout.closeEntry()
                        }
                        zin.closeEntry()
                        entry = zin.nextEntry
                    }
                }
            }
        } else {
            input.copyTo(output)
        }
    }
}

/** Custom attribute used to request the stripped variant of all JARs. */
val strippedJar: Attribute<Boolean> = Attribute.of("za.kilowatch.strippedJar", Boolean::class.javaObjectType)

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.gms.google.services)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.licensee)
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(FileInputStream(localPropertiesFile))
}
val googleDriveTvClientId = localProperties.getProperty("GOOGLE_DRIVE_TV_CLIENT_ID")
    ?: System.getenv("GOOGLE_DRIVE_TV_CLIENT_ID")
    ?: "YOUR_GOOGLE_DRIVE_TV_CLIENT_ID"

val googleDriveMobileDebugClientId = localProperties.getProperty("GOOGLE_DRIVE_MOBILE_DEBUG_CLIENT_ID")
    ?: System.getenv("GOOGLE_DRIVE_MOBILE_DEBUG_CLIENT_ID")
    ?: "YOUR_MOBILE_DEBUG_CLIENT_ID"

val googleDriveMobileReleaseClientId = localProperties.getProperty("GOOGLE_DRIVE_MOBILE_RELEASE_CLIENT_ID")
    ?: System.getenv("GOOGLE_DRIVE_MOBILE_RELEASE_CLIENT_ID")
    ?: "YOUR_MOBILE_RELEASE_CLIENT_ID"

/** Helper to derive the redirect scheme from a Google Drive Client ID. */
fun getGoogleDriveMobileScheme(clientId: String): String {
    // ID: 123-abc.apps.googleusercontent.com -> Scheme: com.googleusercontent.apps.123-abc
    return "com.googleusercontent.apps." + clientId.split(".")[0]
}

val googleDriveTvClientSecret = localProperties.getProperty("GOOGLE_DRIVE_TV_CLIENT_SECRET")
    ?: localProperties.getProperty("GOOGLE_DRIVE_CLIENT_SECRET")
    ?: System.getenv("GOOGLE_DRIVE_TV_CLIENT_SECRET")
    ?: "YOUR_SECRET_HERE"

val dropboxAppKey = localProperties.getProperty("DROPBOX_APP_KEY")
    ?: System.getenv("DROPBOX_APP_KEY")
    ?: "YOUR_KEY_HERE"

val dropboxAppSecret = localProperties.getProperty("DROPBOX_APP_SECRET")
    ?: System.getenv("DROPBOX_APP_SECRET")
    ?: "YOUR_SECRET_HERE"

// ── Single source of truth — bump these on every release ────────────────────
val appVersionCode = 340          // Mobile versionCode; TV = this + 1
val appVersionName = "2.3.9"      // Shown in Play Store listing
// ─────────────────────────────────────────────────────────────────────────────

// TODO: REMOVE — Set to true to simulate an older version for auto-update testing
val simulateOldVersion = false

val effectiveAppVersionCode = if (simulateOldVersion) {
    appVersionCode - 8
} else {
    appVersionCode
}

val effectiveAppVersionName = if (simulateOldVersion) {
    try {
        val parts = appVersionName.split(".").map { it.toInt() }
        "${parts[0]}.${parts[1]}.${maxOf(0, parts[2] - 4)}"
    } catch (_: Exception) {
        "2.0.0"
    }
} else {
    appVersionName
}


android {
    namespace = "za.kilowatch.ultimatefilemanager"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "za.kilowatch.ultimatefilemanager"
        minSdk = 26
        targetSdk = 37
        // versionCode / versionName are set per device flavor below

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        
        // Explicitly define supported languages to exclude invalid language resources 
        // (like 'tv') introduced by local folders or third-party libraries.
        resourceConfigurations += setOf("en", "ar", "de", "es", "fr", "hi", "id", "in", "it", "ja", "ko", "nl", "pl", "pt", "ru", "sv", "tr", "uk", "zh")
        
        val allSupportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        val devAbi = (project.findProperty("devAbi") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val isBundleTask = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
        val requestedSplitAbis = (project.findProperty("splitAbis") as? String)
            ?.split(Regex("[,+;|]"))
            ?.map { it.trim() }
            ?.filter { it in allSupportedAbis }
            ?: allSupportedAbis
        val includeUniversalApk = project.findProperty("includeUniversalApk")?.toString()?.toBoolean() ?: true
        val enableAbiSplits = (project.findProperty("enableAbiSplits")?.toString()?.toBoolean() ?: !isBundleTask) &&
            devAbi == null && !isBundleTask && requestedSplitAbis.isNotEmpty()

        if (!enableAbiSplits) {
            ndk {
                if (devAbi != null) {
                    abiFilters.add(devAbi)
                } else {
                    // Combined AAB or Universal-only APK includes all 4 ABIs
                    abiFilters.addAll(allSupportedAbis)
                }
            }
        }

    }

    // ── Per-ABI Split APKs + Universal Combined APK (APK builds only; AAB stays combined) ──
    val allAbisForSplits = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    val devAbiForSplits = (project.findProperty("devAbi") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    val isBundleTaskForSplits = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    val splitAbisForBlock = (project.findProperty("splitAbis") as? String)
        ?.split(Regex("[,+;|]"))
        ?.map { it.trim() }
        ?.filter { it in allAbisForSplits }
        ?: allAbisForSplits
    val includeUniversalForBlock = project.findProperty("includeUniversalApk")?.toString()?.toBoolean() ?: true
    val enableAbiSplitsBlock = (project.findProperty("enableAbiSplits")?.toString()?.toBoolean() ?: !isBundleTaskForSplits) &&
        devAbiForSplits == null && !isBundleTaskForSplits && splitAbisForBlock.isNotEmpty()

    splits {
        abi {
            isEnable = enableAbiSplitsBlock
            reset()
            if (splitAbisForBlock.isNotEmpty()) {
                include(*splitAbisForBlock.toTypedArray())
            }
            isUniversalApk = includeUniversalForBlock
        }
    }

    // ── Two-dimension flavor model ────────────────────────────────────────────────
    //  Dimension 1 — "device": mobile (phones/tablets) vs tv (Android TV / Fire TV)
    //  Dimension 2 — "store" : google (Google Play) vs amazon (Amazon Appstore)
    //
    //  This gives 4 build variants:
    //    mobileGoogle  →  Google Play, phone/tablet
    //    mobileAmazon  →  Amazon Appstore, phone/tablet (Fire tablets)
    //    tvGoogle      →  Google Play, Android TV
    //    tvAmazon      →  Amazon Appstore, Fire TV
    // ─────────────────────────────────────────────────────────────────────────────
    flavorDimensions += listOf("device", "store")
    productFlavors {

        // ── Device dimension ─────────────────────────────────────────────────────
        create("mobile") {
            dimension = "device"
            // Mobile version: leanback not required (allows phones/tablets)
            versionCode = effectiveAppVersionCode
            versionName = effectiveAppVersionName
        }
        create("tv") {
            dimension = "device"
            // TV version: always one ahead of mobile so both can coexist on the same account
            versionCode = effectiveAppVersionCode + 1
            versionName = effectiveAppVersionName
        }

        // ── Store dimension ───────────────────────────────────────────────────────
        create("google") {
            dimension = "store"
            versionNameSuffix = "-GOOGLE"
            // Google Play Billing active; Amazon IAP never used in this variant.
            buildConfigField("Boolean", "AMAZON_IAP_ENABLED", "false")
            buildConfigField("Boolean", "AMAZON_RATING_ENABLED", "false")
            buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")
            // OneDrive (MSAL) is available on Google Play builds.
            buildConfigField("Boolean", "ONEDRIVE_ENABLED", "true")
            // Box — available on Google Play builds.
            buildConfigField("Boolean", "BOX_ENABLED", "true")
            buildConfigField("Boolean", "IS_FOSS", "false")
        }
        create("amazon") {
            dimension = "store"
            versionNameSuffix = "-AMAZON"
            // ─── FLIP TO true ONCE YOU ARE READY TO RELEASE ON THE AMAZON APPSTORE ───
            buildConfigField("Boolean", "AMAZON_IAP_ENABLED", "true")
            buildConfigField("Boolean", "AMAZON_RATING_ENABLED", "true")
            buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")
            // OneDrive is disabled on Amazon builds: MSAL pulls in Google Play Services
            // (com.google.android.gms:*) which Amazon's policy scanner rejects.
            buildConfigField("Boolean", "ONEDRIVE_ENABLED", "false")
            // Box — available on Amazon builds (no Google Play Services dependency).
            buildConfigField("Boolean", "BOX_ENABLED", "true")
            buildConfigField("Boolean", "IS_FOSS", "false")
        }

        create("foss") {
            dimension = "store"
            applicationIdSuffix = ".foss"
            versionNameSuffix = "-FOSS"
            // All proprietary SDKs disabled — pure open-source build.
            buildConfigField("Boolean", "AMAZON_IAP_ENABLED", "false")
            buildConfigField("Boolean", "AMAZON_RATING_ENABLED", "false")
            buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")
            buildConfigField("Boolean", "ONEDRIVE_ENABLED", "false")
            buildConfigField("Boolean", "GOOGLE_DRIVE_ENABLED", "false")
            buildConfigField("Boolean", "DROPBOX_ENABLED", "false")
            buildConfigField("Boolean", "BOX_ENABLED", "false")
            buildConfigField("Boolean", "IS_FOSS", "true")
        }

    }

    buildTypes {
        debug {
            // Debug build: use the debug Android OAuth client
            buildConfigField(
                "String", "GOOGLE_DRIVE_MOBILE_CLIENT_ID",
                "\"$googleDriveMobileDebugClientId\""
            )
            manifestPlaceholders["googleDriveMobileScheme"] = getGoogleDriveMobileScheme(googleDriveMobileDebugClientId)
            // TV client — same for debug and release (no SHA-1 required)
            buildConfigField(
                "String", "GOOGLE_DRIVE_TV_CLIENT_ID",
                "\"$googleDriveTvClientId\""
            )
            buildConfigField(
                "String", "GOOGLE_DRIVE_TV_CLIENT_SECRET",
                "\"$googleDriveTvClientSecret\""
            )
            buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")
            buildConfigField("String", "DROPBOX_APP_SECRET", "\"$dropboxAppSecret\"")
            manifestPlaceholders["dropboxAuthScheme"] = "db-$dropboxAppKey"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Only extract native debug symbols for Play Store AAB bundles (SYMBOL_TABLE gives full
            // crash stack traces while avoiding heavy FULL symbol extraction on APK/FOSS builds).
            val isBundleTaskForRelease = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
            ndk {
                debugSymbolLevel = if (isBundleTaskForRelease) "SYMBOL_TABLE" else "NONE"
            }
            // Release build: use the production Android OAuth client
            buildConfigField(
                "String", "GOOGLE_DRIVE_MOBILE_CLIENT_ID",
                "\"$googleDriveMobileReleaseClientId\""
            )
            manifestPlaceholders["googleDriveMobileScheme"] = getGoogleDriveMobileScheme(googleDriveMobileReleaseClientId)
            // TV client — same for debug and release (no SHA-1 required)
            buildConfigField(
                "String", "GOOGLE_DRIVE_TV_CLIENT_ID",
                "\"$googleDriveTvClientId\""
            )
            buildConfigField(
                "String", "GOOGLE_DRIVE_TV_CLIENT_SECRET",
                "\"$googleDriveTvClientSecret\""
            )
            buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")
            buildConfigField("String", "DROPBOX_APP_SECRET", "\"$dropboxAppSecret\"")
            manifestPlaceholders["dropboxAuthScheme"] = "db-$dropboxAppKey"
        }
    }
    // ── NDK / libnfs native build ────────────────────────────────────────────
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
    ndkVersion = "28.2.13676358"

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE.md",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                // Ktor / Netty conflict resolution
                "META-INF/io.netty.versions.properties",
                "META-INF/INDEX.LIST",
                "META-INF/license/**",
                "META-INF/native-image/**",
                "META-INF/native/**"
            )
        }
        jniLibs {
            // libspake2.so (bundled by libadb-android) has no debug symbols to strip.
            // Opt it out of stripping to suppress the "Unable to strip" warning.
            keepDebugSymbols += setOf("**/libspake2.so")
        }
    }

    sourceSets {
        getByName("google") {
            java.srcDirs("src/google/java", "src/nonfoss/java")
        }
        getByName("amazon") {
            java.srcDirs("src/amazon/java", "src/nonfoss/java")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

// ── Artifact transform registration ──────────────────────────────────────────
// Tell Gradle that plain JARs start with strippedJar=false, and register the
// StripFtpEncoder transform to produce strippedJar=true variants on demand.
dependencies {
    attributesSchema { attribute(strippedJar) }
    artifactTypes.named("jar") { attributes.attribute(strippedJar, false) }
    registerTransform(StripFtpEncoder::class) {
        from.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
            .attribute(strippedJar, false)
        to.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
            .attribute(strippedJar, true)
    }
}

// Request the stripped variant on every configuration that feeds the compiler
// or the D8/R8 dexer (i.e. all *CompileClasspath and *RuntimeClasspath confs, excluding unit tests).
configurations.matching {
    !it.name.contains("UnitTest", ignoreCase = true) &&
    (it.name.endsWith("CompileClasspath", ignoreCase = true) ||
     it.name.endsWith("RuntimeClasspath", ignoreCase = true))
}.configureEach {
    attributes.attribute(strippedJar, true)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.leanback)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    // Ktor embedded HTTP server for FileServer (replaces NanoHTTPD in FileServer.kt)
    // SEC: upgraded 3.5.0 -> 3.6.3 (fixes KTOR-10091, KTOR-10240) which natively uses Netty 4.2.22.Final
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    // NanoHTTPD retained for PairingServer (HTTPS/TLS TV pairing — uses makeSecure())
    implementation(libs.nanohttpd)
    // Google Play Billing (Tip Jar — Google variants)
    "googleImplementation"(libs.billing.ktx)
    // Amazon Appstore SDK 3.0.9 (Tip Jar — Amazon variants)
    "amazonImplementation"(libs.amazon.appstore.sdk)
    implementation(libs.commons.net)
    implementation(libs.sshd.core)
    implementation(libs.sshd.sftp)
    implementation(libs.sshd.scp)
    implementation(libs.ftpserver.core)

    // Apache POI 3.17 — intentionally held for legacy binary MS Office (DOC/XLS/PPT)
    // POI 5.x/6.x pull in java.awt.* (missing on Android) & log4j-api; modern OOXML uses direct ZIP+XML
    implementation(libs.poi)
    implementation(libs.poi.scratchpad)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.heifwriter) // Official AndroidX HEIF/HEIC encoder (API 28+ via MediaCodec/MediaMuxer)
    "googleImplementation"(libs.firebase.analytics)
    
    // Archive Support
    implementation(libs.zip4j)
    implementation(libs.commons.compress)
    implementation(libs.tukaani.xz)
    // zstd-jni: the plain JAR ships desktop-only native libs (linux/win/darwin), so on
    // Android the native library is never packaged and every .zst/.tar.zst operation
    // crashed with UnsatisfiedLinkError (dlopen failed: libzstd-jni-*.so not
    // found). The AAR packages the Android libs into lib/<abi>/ so System.loadLibrary
    // finds them. Built with NDK r29, compatible with 16 KB page sizes.
    // Keep the plain JAR for JVM unit tests (which need the desktop libs).
    implementation("com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar")
    testImplementation(libs.zstd.jni)
    "googleImplementation"(libs.play.review)
    implementation(libs.libadb) {
        exclude(group = "org.bouncycastle")
    }
    // Conscrypt provides public TLS 1.3 exportKeyingMaterial() required by libadb-android
    // PairingConnectionCtx on Android 11-16 (avoids blocked hidden com.android.org.conscrypt reflection).
    implementation(libs.conscrypt.android)

    // Animated image support (APNG, GIF, animated WebP, SVG)
    implementation(libs.coil.core)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.gifencoder)
    implementation(libs.avif.coder) // AVIF decoding for API 26–30 (API 31+ uses ImageDecoder); avif-coder by awxkee
    implementation(libs.jxl.coder)  // JPEG XL decoding/encoding (API 21+); jxl-coder by awxkee
    implementation(libs.apng.core)
    // BouncyCastle for certificate generation and SSHD cryptography
    // SEC: upgraded 1.84 → 1.87 to fix ~50+ CVEs across 1.85–1.87
    implementation(libs.bouncycastle.bcpkix)
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.bouncycastle.bcutil)
    
    // EdDSA for Ed25519 SSH keys
    implementation(libs.eddsa)
    
    // SLF4J for logging (using a more modern Android binding)
    implementation(libs.slf4j.android)

    
    // Room Database
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.ktx)
    
    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    
    // MSAL and REST libs for OneDrive
    // MSAL is used exclusively for OneDrive authentication.
    // Amazon build variants must NOT include MSAL because it transitively pulls in
    // com.google.android.gms:play-services-* (via credentials-play-services-auth),
    // which Amazon's policy scanner flags as prohibited ad-network/GMS libraries.
    // OneDrive is hidden from the Amazon UI entirely — see src/amazon/ source-set overrides.
    "googleImplementation"(libs.msal.android)
    implementation(libs.zxing.core)
    implementation(libs.gson)
    implementation(libs.androidx.browser) // Chrome Custom Tabs for Google Drive mobile OAuth
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.rtsp)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    implementation(libs.porter.extras)
    implementation(libs.porter.shizuku.compat)
    implementation(libs.libsu.core)
    implementation(libs.libsu.nio)
    implementation(libs.lottie)
    implementation(libs.skydoves.balloon)
    implementation(libs.blurview)
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle")
    }
    // Offline OCR (Tesseract 5), Background Removal (ONNX Runtime), and Markdown-to-PDF (CommonMark)
    implementation(libs.tesseract4android)
    implementation(libs.onnxruntime.android)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.jaudiotagger)
    implementation(libs.androidx.webkit)
    // libtorrent4j: native BitTorrent client engine & platform splits
    implementation(libs.libtorrent4j.core)
    implementation(libs.libtorrent4j.arm)
    implementation(libs.libtorrent4j.arm64)
    implementation(libs.libtorrent4j.x86)
    implementation(libs.libtorrent4j.x8664)
    // Android TV Preview Channels & Programs
    implementation(libs.androidx.tvprovider)
    // libnfs: native NFS v2/v3/v4 client via JNI (built from source in src/main/cpp/)



    // Native Go engine (RClone cloud storage, SMB2/3, WebDAV, GoHTTP, RAR4/RAR5) via gomobile bind
    implementation(files("libs/rclone.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

licensee {
    // Apache 2.0 — used by smbj, commons-net, poi, poi-scratchpad, AndroidX libs
    allow("Apache-2.0")

    // LGPL 2.1 — used by jcifs-ng
    allow("LGPL-2.1")
    allow("LGPL-2.1-only")
    allow("LGPL-2.1-or-later")

    // BSD — used by NanoHTTPD (BSD-3-Clause) and BouncyCastle
    allow("BSD-3-Clause")
    allow("BSD-2-Clause")

    // Apache 2.0 covers Ktor, Netty, and many transitive deps
    // (already allowed above, but noted here for clarity)
    // MIT — common transitive dependency license
    allow("MIT")

    // EPL — Eclipse Public License (some Apache POI transitive deps)
    allow("EPL-1.0")
    allow("EPL-2.0")

    // New additions
    allow("CC0-1.0")
    allow("ISC")
    allowUrl("https://developer.android.com/studio/terms.html")
    allowUrl("https://www.bouncycastle.org/licence.html")
    allowUrl("https://www.gnu.org/licenses/lgpl.txt")
    allowUrl("https://opensource.org/license/mit")
    allowUrl("https://api.github.com/licenses/lgpl-3.0")
    allowUrl("https://developer.android.com/guide/playcore/license")
    allowUrl("https://github.com/aldenml/libtorrent4j/blob/master/LICENSE.md")
    // The Porter SDK 0.7.0 needs no extra licensee entry: `sdk` and `sdk-extras` are SPDX Apache-2.0
    // (allowed above) and `shizuku-compat` / protocol siblings are Apache-2.0 / MIT (allowed above).

    ignoreDependencies("com.github.topjohnwu.libsu", "core")
    ignoreDependencies("com.github.topjohnwu.libsu", "nio")
    ignoreDependencies("com.microsoft.identity.client", "msal")
    ignoreDependencies("com.microsoft.identity", "common")
    ignoreDependencies("com.microsoft.identity", "common4j")
    ignoreDependencies("com.microsoft.device.display", "display-mask")
    ignoreDependencies("org.tukaani", "xz")
    ignoreDependencies("com.github.MuntashirAkon", "libadb-android")
    ignoreDependencies("com.github.AdrienPoupa", "jaudiotagger")
    // Amazon Appstore SDK uses a proprietary license; managed outside Gradle licensee.
    ignoreDependencies("com.amazon.device", "amazon-appstore-sdk")
    // Tesseract4Android (Apache-2.0) omits <licenses> in its Maven POM.
    ignoreDependencies("cz.adaptech.tesseract4android", "tesseract4android")
}

// Copy licensee's artifacts.json into raw resources after the task runs.
// The task is named licenseeAndroidMobile<Variant> and licenseeAndroidTV<Variant> for product flavors.
afterEvaluate {
    val rawDir = file("src/main/res/raw")
    // Two-dimension flavors → 8 variants (device × store × buildType)
    listOf(
        "mobileGoogleDebug", "mobileGoogleRelease",
        "mobileAmazonDebug", "mobileAmazonRelease",
        "mobileFossDebug",   "mobileFossRelease",
        "tvGoogleDebug",    "tvGoogleRelease",
        "tvAmazonDebug",    "tvAmazonRelease",
        "tvFossDebug",      "tvFossRelease"
    ).forEach { variant ->
        val variantCapitalized = variant.replaceFirstChar { it.uppercase() }
        val taskName = "licenseeAndroid$variantCapitalized"
        tasks.findByName(taskName)?.doLast {
            rawDir.mkdirs()
            val report = file("build/reports/licensee/android$variantCapitalized/artifacts.json")
            if (report.exists()) {
                report.copyTo(file("$rawDir/licenses.json"), overwrite = true)
            }
        }
    }
}

// Disable google-services tasks for Amazon and FOSS variants to prevent processing/merging GMS configurations
tasks.configureEach {
    if (name.startsWith("process") &&
        (name.contains("Amazon", ignoreCase = true) || name.contains("Foss", ignoreCase = true)) &&
        name.endsWith("GoogleServices")) {
        enabled = false
    }
}