import java.util.Properties
import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Coverage-Gate (Roadmap Punkt 1): Kover 0.8.3, kompatibel mit AGP 8.5 / Kotlin 1.9
    id("org.jetbrains.kotlinx.kover") version "0.8.3"
    // Statisches Qualitäts-Gate: detekt; Regel-Abweichungen stehen in
    // config/detekt/detekt.yml. Die Baseline ist leer — bewusst belassene
    // Ausnahmen stehen als begründetes @Suppress(...) im Code (ThemePrefs,
    // KeyTabImeService, EditorPanel, TabController).
    id("io.gitlab.arturbosch.detekt") version "1.23.7"
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    baseline = file("$rootDir/config/detekt/baseline.xml")
    parallel = true
}

// Coverage-Gate: koverVerify ist das harte Gate (70 % Zeilen, 60 % Branches).
// Die Schwellen liegen bewusst einige Punkte unter dem gemessenen Stand
// (Neumessung 2026-11-29: 84,7 % Zeilen (4388/5182) / 66,9 % Branches
// (2396/3580) im "application"-Report, den `koverVerify` prüft). Sie fangen
// echte Regressionen, ohne bei kleinen Umbauten zu flattern. Historie:
// 20 % (Deko) → 60/45 (2026-09-28, Messung damals 70,8/55,7) → 70/55
// (2026-11-16, Messung 79,2/61,2) → 70/60 (2026-11-29, Messung 84,7/66,9).
kover {
    reports {
        /*
         Messmenge = Produktions- und Debug-Quellen der App, OHNE die reinen
         Testhilfsklassen aus app/src/debug (ImeTargetActivity = Ziel-Fenster für
         die instrumentierten UiAutomator-Tests, TestRunnerState = deren State).
         Beide laufen in Unit-Tests nie — sie ins Gate zu nehmen erhöht nur den
         Nenner. Kover 0.8: reports.filters gilt für html+log+verify gemeinsam.
        */
        filters {
            excludes {
                classes(
                    "com.piotv.keytab.ImeTargetActivity",
                    "com.piotv.keytab.TestRunnerState"
                )
            }
        }
        verify {
            rule {
                bound {
                    minValue = 70 // Prozent Zeilen-Coverage
                }
            }
            rule {
                bound {
                    coverageUnits = CoverageUnit.BRANCH
                    aggregationForGroup = AggregationType.COVERED_PERCENTAGE
                    minValue = 60 // Prozent Branch-Coverage
                }
            }
        }
    }
}

// Bequemer Einpunkt-Task für CI: Report + Log + hartes Gate.
tasks.register("coverageGate") {
    group = "verification"
    dependsOn("koverHtmlReport", "koverLog", "koverVerify")
    doLast {
        println("Coverage-Gate bestanden (Schwellen: 70 % Zeilen / 55 % Branches; Report: build/reports/kover)")
    }
}

android {
    namespace = "com.piotv.keytab"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.piotv.keytab"
        minSdk = 24
        targetSdk = 36
        versionCode = 42
        versionName = "0.26"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // F-Droid-kompatibles Release-Signing: Passwörter kommen NUR
            // aus der Umgebung oder aus keystore/keystore.properties (gitignored) —
            // keine Defaults im Buildfile. Ohne Credentials bleibt das Release-APK
            // unsigniert (Debug-Builds sind davon unberührt).
            val props = Properties().apply {
                val f = rootProject.file("keystore/keystore.properties")
                if (f.exists()) f.inputStream().use { load(it) }
            }
            fun credential(envKey: String, propKey: String): String? =
                System.getenv(envKey) ?: props.getProperty(propKey)
            val ksPassword = credential("KEYTAB_KEYSTORE_PASSWORD", "KEYTAB_KEYSTORE_PASSWORD")
            val keyPassword = credential("KEYTAB_KEY_PASSWORD", "KEYTAB_KEY_PASSWORD")
            if (ksPassword != null && keyPassword != null) {
                signingConfig = signingConfigs.create("release") {
                    // Relativpfade aus keystore.properties sind relativ zum
                    // Repository-Root, nicht zum app-Modul.
                    storeFile = file(
                        rootProject.file(
                            System.getenv("KEYTAB_KEYSTORE")
                                ?: props.getProperty("KEYTAB_KEYSTORE")
                                ?: "keystore/keytab-release.jks"
                        )
                    )
                    storePassword = ksPassword
                    this.keyAlias = credential("KEYTAB_KEY_ALIAS", "KEYTAB_KEY_ALIAS") ?: "keytab"
                    this.keyPassword = keyPassword
                }
            } else {
                logger.warn(
                    "Release-Signing übersprungen: KEYTAB_KEYSTORE_PASSWORD/KEYTAB_KEY_PASSWORD " +
                        "fehlen (Env oder keystore/keystore.properties). Release-APK bleibt unsigniert."
                )
            }
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    // F-Droid-Reproducible-Builds: Der AGP-Signaturblock "Dependency metadata"
    // (ID 0x504B4453, fuer Google Play) wird von fdroidserver abgelehnt:
    // "Found extra signing block 'Dependency metadata'" (check-apk-Job). Deshalb
    // hier abschalten — betrifft nur APK/Bundle-Metadaten, nicht die App selbst.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            // Robolectric: Ressourcen/Layouts für lokale Tests verfügbar machen
            isIncludeAndroidResources = true
        }
    }

    lint {
        // lintVital liefert jetzt saubere Ergebnisse (SuspiciousIndentation gefixt)
        checkReleaseBuilds = true
        // MissingTranslation ist in app/lint.xml auf "informational" gesetzt:
        // values-de/ ist bewusst eine Teil-Übersetzung (siehe Kommentar dort).
        lintConfig = file("lint.xml")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // Edge-to-Edge (Pflicht ab targetSdk 35): enableEdgeToEdge() braucht activity ≥ 1.9.0;
    // aufgelöst lag bisher nur 1.8.1 (über fragment-ktx).
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    // Phase 8: lifecycle-aware coroutine infrastructure for IME panels.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.6.4")

    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // (Doppelte fragment-ktx-Deklaration entfernt — sie stand zusätzlich zu der
    //  identischen Zeile weiter oben; identische Version, kein Versionsdrift-Risiko.)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.12.2")
    // aarch64-Hosts: Conscrypt 2.5.2 (Robolectric-Transitiv) hat keine linux-aarch_64
    // Native-Bibliothek; 2.6.3 bringt libconscrypt_openjdk_jni-linux-aarch_64.so mit
    // (in /usr/lib/jni installiert) und hebt die Klassen auf die gleiche Version.
    testImplementation("org.conscrypt:conscrypt-openjdk-uber:2.6.3")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
