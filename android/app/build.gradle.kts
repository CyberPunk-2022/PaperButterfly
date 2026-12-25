import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp") version "2.1.20-2.0.1"
}

val jscDist = rootProject.file("../node_modules/jsc-android/dist")
val jscArchive = fileTree(jscDist) { include("org/webkit/android-jsc-intl/*/*.aar") }
val jscDirectory = layout.buildDirectory.dir("jsc")
val prepareJsc = tasks.register<Sync>("prepareJsc") {
    from(jscDist.resolve("include")) { into("include/JavaScriptCore") }
    from({ zipTree(jscArchive.singleFile) }) { include("jni/*/libjsc.so") }
    into(jscDirectory)
}

val openUIAssets = layout.buildDirectory.dir("generated/openui")
val bundledSkills = rootProject.file("../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Skills")
val prepareOpenUI = tasks.register<Exec>("prepareOpenUI") {
    val repo = rootProject.projectDir.parentFile
    workingDir(repo)
    inputs.files(fileTree(repo.resolve("GenerativeUI/native")), fileTree(repo.resolve("contracts/openui/upstream")), fileTree(repo.resolve("contracts/openui/extensions")),
        repo.resolve("package-lock.json"))
    outputs.dir(openUIAssets)
    commandLine("node", "GenerativeUI/native/build.mjs", openUIAssets.get().asFile.absolutePath)
}

android {
    namespace = "com.xhyyxl.paperbutterfly"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "com.xhyyxl.paperbutterfly"
        minSdk = 26
        targetSdk = 36
        externalNativeBuild.cmake.arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
            "-DJSC_DIR=${jscDirectory.get().asFile}")
        versionCode = 7
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
    }
    sourceSets.getByName("main").assets.srcDir(openUIAssets)
    sourceSets.getByName("main").assets.srcDir(bundledSkills)
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Resources"))

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.getByName("androidTest").assets.apply {
        srcDir(rootProject.file("../contracts/v1/examples"))
        srcDir(rootProject.file("../contracts/openui/examples"))
    }
    sourceSets.getByName("test").resources.srcDir(rootProject.file("../contracts/v1/examples"))
    sourceSets.getByName("test").resources.srcDir(bundledSkills)

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

tasks.named("preBuild") { dependsOn(prepareJsc, prepareOpenUI) }
tasks.matching { it.name.startsWith("configureCMake") }.configureEach { dependsOn(prepareJsc) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.0.3")
    implementation("org.jsoup:jsoup:1.24.1")

    // Compose BOM
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // 图片加载（本地附件渲染）
    implementation("io.coil-kt:coil-compose:2.6.0")

    // Core Android
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room Database
    val roomVersion = "2.7.2"
    implementation("androidx.room:room-runtime:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Ktor Client for HTTP
    implementation("io.ktor:ktor-client-core:2.3.11")
    implementation("io.ktor:ktor-client-android:2.3.11")
    implementation("io.ktor:ktor-client-content-negotiation:2.3.11")
    implementation("io.ktor:ktor-serialization-kotlinx-json:2.3.11")
    testImplementation("io.ktor:ktor-client-mock:2.3.11")

    // Kotlinx Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // Security (Keystore)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Debug
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Test
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("io.ktor:ktor-client-mock:2.3.11")
}
