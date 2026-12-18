import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Signing: locally from keystore.properties (gitignored), on CI from env secrets.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
// CI signs from env; all three values must be present. A partial set is a broken secret setup,
// not "unsigned build" — fail loudly instead of producing an APK nobody can update.
val signingEnvNames = listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
val presentSigningEnv = signingEnvNames.filter { !System.getenv(it).isNullOrEmpty() }
if (!keystorePropsFile.exists() && presentSigningEnv.isNotEmpty() && presentSigningEnv.size < signingEnvNames.size) {
    throw GradleException(
        "Incomplete signing environment: missing " +
            (signingEnvNames - presentSigningEnv.toSet()).joinToString() +
            " (set all of ${signingEnvNames.joinToString()} or none)"
    )
}
val hasSigning = keystorePropsFile.exists() || presentSigningEnv.size == signingEnvNames.size

android {
    namespace = "io.celox.leitstand"
    // 37 because termlib 0.4.0 refuses anything lower (checkDebugAarMetadata); targetSdk stays 35.
    compileSdk = 37

    defaultConfig {
        applicationId = "io.celox.leitstand"
        minSdk = 26
        targetSdk = 35
        versionCode = 43
        versionName = "0.14.11"
        vectorDrawables { useSupportLibrary = true }
        // The helper version this app expects (mac/leitstand_iterm/__init__.py): newer or equal is current.
        val helperVersion = Regex("""__version__ = "([^"]+)"""")
            .find(rootProject.file("mac/leitstand_iterm/__init__.py").readText())!!.groupValues[1]
        buildConfigField("String", "EXPECTED_HELPER", "\"$helperVersion\"")
    }

    // English (default) and German only — the Material libraries would otherwise bring their own
    // French, Spanish, … strings into an otherwise English screen. (AGP 9 replaced
    // resourceConfigurations with localeFilters.)
    androidResources { localeFilters += listOf("en", "de") }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                if (keystorePropsFile.exists()) {
                    storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                    storePassword = keystoreProps.getProperty("storePassword")
                    keyAlias = keystoreProps.getProperty("keyAlias")
                    keyPassword = keystoreProps.getProperty("keyPassword")
                } else {
                    storeFile = rootProject.file(System.getenv("KEYSTORE_FILE") ?: "release.jks")
                    storePassword = System.getenv("KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("KEY_ALIAS")
                    keyPassword = System.getenv("KEY_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        release {
            // Off until R8 keep rules for BouncyCastle/sshj reflection are verified (entscheidungen.md).
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true; buildConfig = true }

    packaging {
        resources {
            // BouncyCastle and sshj ship duplicate/irrelevant META-INF entries (docs/entscheidungen.md).
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }
}

// The drift guards (ChangelogTest, ManifestTest, ReadmeSyncTest, ReadmeBadgesTest, LauncherIconTest)
// read files outside the test classpath.
// Declared as inputs, otherwise Gradle calls the test task up to date after a CHANGELOG or
// manifest change and the guard never runs.
tasks.withType<Test>().configureEach {
    inputs.files(
        rootProject.files(
            "README.md", "README.de.md", "CHANGELOG.md", "CHANGELOG.de.md", "LICENSE", "CONTRIBUTING.md",
            "SECURITY.md", "CODE_OF_CONDUCT.md", "mac/README.md", "build.gradle.kts",
        )
    ).withPropertyName("docs").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.file("docs")).withPropertyName("docsDir").withPathSensitivity(PathSensitivity.RELATIVE)
    // The badge counts read every Kotlin file, main and test.
    inputs.dir("src/main/java").withPropertyName("sources").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/java").withPropertyName("testSources").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.file("scripts")).withPropertyName("scripts").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.file(".github")).withPropertyName("github").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("build.gradle.kts").withPropertyName("buildFile").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("src/main/AndroidManifest.xml").withPropertyName("manifest").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/main/res").withPropertyName("res").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/main/assets").withPropertyName("assets").withPathSensitivity(PathSensitivity.RELATIVE)

    // SshjClientIntegrationTest talks to test-infra/sshd when LEITSTAND_SSHD=host:port is set and
    // is skipped otherwise; ScreenshotTest writes its PNGs only with LEITSTAND_SCREENSHOTS=1.
    // Passed explicitly (a long-lived Gradle daemon keeps its own environment) and declared as
    // inputs, so switching them on re-runs the tests.
    for (name in listOf("LEITSTAND_SSHD", "LEITSTAND_SSHD_KEY", "LEITSTAND_SCREENSHOTS")) {
        val value = providers.environmentVariable(name).orElse("")
        inputs.property(name, value)
        environment(name, value.get())
    }
}

// Room writes its expected schema JSON here (checked in) — the reference for migrations.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    // BOM 2026.12.00 maps material3 1.5.0 and Compose UI 1.13.1 (termlib needs Compose >= 1.12).
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    // App lock: Android's fingerprint / screen-lock prompt (needs a FragmentActivity).
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.10.2")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // The daily update check (update/UpdateScheduler). 2.12.0: current stable, builds with
    // compileSdk 37 / AGP 9; merges ACCESS_NETWORK_STATE, WAKE_LOCK, RECEIVE_BOOT_COMPLETED and
    // FOREGROUND_SERVICE into the APK (ManifestTest pins the merged list).
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // Terminal emulator (Apache-2.0, native Compose) — docs/entscheidungen.md "Terminal-Emulator".
    implementation("org.connectbot:termlib:0.4.0")

    // SSH — sshj with the full BouncyCastle provider, swapped in at app start (LeitstandApp).
    implementation("com.hierynomus:sshj:0.41.2")
    implementation("org.bouncycastle:bcprov-jdk18on:1.84")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.84")
    implementation("org.slf4j:slf4j-api:2.0.17")

    // Markdown for the file viewer (BSD-2-Clause): parsed here, drawn by our own Compose code.
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.33.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.33.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.room:room-testing:2.8.5")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // android.jar only ships stubs of org.json; the real one lets the release parsers run on the JVM.
    testImplementation("org.json:json:20261213")
}
