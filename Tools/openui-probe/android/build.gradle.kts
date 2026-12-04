plugins {
    id("com.android.application") version "8.11.0"
    id("org.jetbrains.kotlin.android") version "2.1.20"
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

val jscDist = rootProject.file("../node_modules/jsc-android/dist")
val jscArchive = fileTree(jscDist) { include("org/webkit/android-jsc-intl/*/*.aar") }
val jscDirectory = layout.buildDirectory.dir("jsc")
val prepareJsc = tasks.register<Sync>("prepareJsc") {
    from(jscDist.resolve("include")) { into("include/JavaScriptCore") }
    from({ zipTree(jscArchive.singleFile) }) { include("jni/*/libjsc.so") }
    into(jscDirectory)
}

val probeAssets = tasks.register<Sync>("prepareProbeAssets") {
    from(rootProject.file("../.build")) { include("budget-legacy.js", "budget-candidate.js", "probe.js", "catalog-probe.js", "native-bigint.js", "suite.json") }
    into(layout.buildDirectory.dir("probeAssets"))
}

android {
    namespace = "com.xhyyxl.openui.probe"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    ndkVersion = "27.1.12297006"
    defaultConfig {
        applicationId = "com.xhyyxl.openui.probe"
        versionCode = 1
        versionName = "1.0"
        minSdk = 26
        targetSdk = 36
        externalNativeBuild.cmake.arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
            "-DJSC_DIR=${jscDirectory.get().asFile}")
    }
    // The standalone verification APK can be installed using the local development key.
    buildTypes.getByName("release").signingConfig = signingConfigs.getByName("debug")
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    sourceSets.getByName("main").java.srcDir(rootProject.file("../.build/native"))
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("probeAssets"))
}

tasks.named("preBuild") {
    dependsOn(prepareJsc, probeAssets)
}
