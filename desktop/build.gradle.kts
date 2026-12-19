// XMB Launcher for Windows: the same menu as the Android app, for PC games and emulators.
// Plain JVM and Swing, no extra libraries. The PSP disc readers are shared with the Android app:
// they are compiled straight from app/src/main/java/com/rudra/xmb/psp, so a fix there serves both.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

val sharedSrc = layout.buildDirectory.dir("shared-src")
val shareCode by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include("com/rudra/xmb/psp/**")
        // The menu itself, its boot animations and the console drawings: the very same code as on
        // the phone, drawn through desktop versions of the Android classes they use (src/main/java/android).
        include("com/rudra/xmb/XmbView.kt", "com/rudra/xmb/IntroView.kt", "com/rudra/xmb/ConsoleArt.kt", "com/rudra/xmb/WaveShader.kt", "com/rudra/xmb/ClassicWaves.kt", "com/rudra/xmb/BootWaves.kt", "com/rudra/xmb/OriginalWaves.kt", "com/rudra/xmb/BubbleView.kt",
            "com/rudra/xmb/MusicClipView.kt", "com/rudra/xmb/Sgdb.kt", "com/rudra/xmb/Updates.kt", "com/rudra/xmb/Fonts.kt", "com/rudra/xmb/media/Psmf.kt", "com/rudra/xmb/TourView.kt")
    }
    into(sharedSrc)
}

// The Android app's icons, font and sounds, for the same look and feel.
val shareRes by tasks.registering(Sync::class) {
    from("../app/src/main/res/drawable") { include("xmb_*.xml"); into("icons") }
    from("../app/src/main/res/drawable-nodpi") { include("xmb_*.png"); into("icons") }
    from("../app/src/main/res/font") { into("font") }
    from("../app/src/main/res/raw") { include("*.wav"); into("sounds") }
    into(layout.buildDirectory.dir("shared-res"))
}

// The app's version, as on the phone: from the release tag in CI (XMB_VERSION_NAME, "v1.0.8" -> "1.0.8"),
// "1.0-dev" for builds made here. Settings › System Update compares it with the newest release.
val appVersion = (System.getenv("XMB_VERSION_NAME") ?: "1.0-dev").removePrefix("v")
val versionRes by tasks.registering {
    val out = layout.buildDirectory.dir("version-res")
    inputs.property("version", appVersion)
    outputs.dir(out)
    doLast { out.get().file("xmb-version.txt").asFile.apply { parentFile.mkdirs(); writeText(appVersion) } }
}

sourceSets.main {
    kotlin.srcDir(shareCode)
    resources.srcDir(shareRes)
    resources.srcDir(versionRes)
}

kotlin { jvmToolchain(21) }

// The battery and controller are read from Windows through Java's foreign function API, a preview in Java 21.
tasks.withType<JavaCompile>().configureEach { options.compilerArgs.add("--enable-preview") }

application {
    mainClass.set("com.rudra.xmb.desktop.MainKt")
    applicationName = "XMB Launcher"
    applicationDefaultJvmArgs = listOf("--enable-preview", "--enable-native-access=ALL-UNNAMED", "-Xmx1g")
}

tasks.jar {
    manifest { attributes("Main-Class" to "com.rudra.xmb.desktop.MainKt") }
}
