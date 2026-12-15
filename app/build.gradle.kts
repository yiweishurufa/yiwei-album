import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}
android {
    namespace = "com.hark.shiguang"
    compileSdk = 34
    buildToolsVersion = "34.0.0"
    defaultConfig {
        applicationId = "com.hark.shiguang"
        minSdk = 26
        targetSdk = 34
        versionCode = 186
        versionName = "1.7.103"
        // GitHub Actions passes -PciRun=<run number>; the in-app updater compares it when versionCode is equal
        buildConfigField("int", "CI_RUN", ((project.findProperty("ciRun") as String?)?.toIntOrNull() ?: 0).toString())
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Signing secrets live in keystore.properties (git-ignored): storeFile/storePassword/keyAlias/keyPassword
    val ksFile = rootProject.file("keystore.properties")
    val ks = Properties().also { p -> if (ksFile.exists()) ksFile.inputStream().use { p.load(it) } }
    signingConfigs {
        if (ks.getProperty("storeFile") != null) create("rel") {
            storeFile = rootProject.file(ks.getProperty("storeFile"))
            storePassword = ks.getProperty("storePassword")
            keyAlias = ks.getProperty("keyAlias")
            keyPassword = ks.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            // 1.1.0: R8 代码压缩 + 资源压缩（规则见 proguard-rules.pro；CI 每次 assembleRelease 都会验证）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("rel")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // required by the Jellyfin FFmpeg decoder AAR
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { noCompress += "tflite" }
    // 纯逻辑单元测试（app/src/test）：android.jar 里的桩方法返回默认值，不抛 "Stub!"
    testOptions {
        unitTests.isReturnDefaultValues = true
        // 1.7.78 截图测试（app/src/test/.../screenshot，Robolectric + Roborazzi）要用 App 的资源和清单（字体、主题、App 类）
        unitTests.isIncludeAndroidResources = true
        unitTests.all { t ->
            // 截图测试默认不跑（普通 testDebugUnitTest 不变）；加 -Pscreenshots 才跑，PNG 写到 app/build/outputs/roborazzi/
            if (!project.hasProperty("screenshots")) t.exclude("**/screenshot/**")
            else {
                // Robolectric 原生图形（真实 Skia 渲染）只有 Linux x86_64 / macOS / Windows 的本机库；Linux arm64 上退回 LEGACY：
                // 照常组合、布局（能抓崩溃），只是不出 PNG
                val arch = System.getProperty("os.arch").lowercase()
                val linuxArm = System.getProperty("os.name").lowercase().contains("linux") && (arch == "aarch64" || arch == "arm64")
                t.systemProperty("robolectric.graphicsMode", if (linuxArm) "LEGACY" else "NATIVE")
                if (linuxArm) t.systemProperty("robolectric.conscryptMode", "OFF")   // Conscrypt 也没有 Linux arm64 本机库
                t.systemProperty("robolectric.pixelCopyRenderMode", "hardware")   // 走 HardwareRenderer：RenderEffect（模糊 / 折射）也画出来
                t.systemProperty("roborazzi.test.record", "true")
                t.systemProperty("shots.dir", layout.buildDirectory.dir("outputs/roborazzi").get().asFile.absolutePath)
                // Robolectric 的系统镜像（android-all-instrumented，每个 100+ MB）交给 Gradle 下载、进 Gradle 缓存（CI 的 setup-gradle 会缓存），
                // 不让 Robolectric 每次自己去 Maven Central 拉（会被限流 429）
                t.dependsOn("fetchRobolectricSdks")
                t.systemProperty("robolectric.offline", "true")
                t.systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdks").get().asFile.absolutePath)
                t.maxHeapSize = "2g"
            }
        }
    }
    // 1.7.47：存量 Error 已清零（1.7.46 本机 lintDebug：0 error / 64 warning），新增 Error 阻断 CI；Warning 仍只出报告
    lint { abortOnError = true; warningsAsErrors = false; checkReleaseBuilds = false }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs {
            pickFirsts += "**/libc++_shared.so" // several native deps (FFmpeg decoder, TFLite) may ship it
            useLegacyPackaging = true // compress .so in the APK (smaller download; was needed for libvlc.so)
        }
    }
}
// 1.7.17：构建时把仓库根目录的 CHANGELOG.md 打进 assets（设置 → 关于 → 更新内容），仓库里只维护一份
abstract class ChangelogAsset : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty
    @TaskAction fun copy() {
        val d = outDir.get().asFile; d.mkdirs()
        source.get().asFile.copyTo(d.resolve("CHANGELOG.md"), overwrite = true)
    }
}
val changelogAsset = tasks.register<ChangelogAsset>("changelogAsset") {
    source.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
}
androidComponents { onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(changelogAsset, ChangelogAsset::outDir) } }
// Room 表结构导出到 app/schemas（进 git，便于以后写迁移）
ksp { arg("room.schemaLocation", "$projectDir/schemas"); arg("room.incremental", "true") }
// 1.7.78 截图测试用的 Robolectric 系统镜像（只在 -Pscreenshots 时下载）：API 33（玻璃折射路径）、API 30（降级外观）、API 34（读资源）。版本对应 Robolectric 4.13
// （同一模块两个版本放一个配置里会被 Gradle 只留高版本，所以一个版本一个配置）
val robolectricSdk33: Configuration by configurations.creating
val robolectricSdk30: Configuration by configurations.creating
val robolectricSdk34: Configuration by configurations.creating
tasks.register<Copy>("fetchRobolectricSdks") { from(robolectricSdk33, robolectricSdk30, robolectricSdk34); into(layout.buildDirectory.dir("robolectric-sdks")) }
dependencies {
    robolectricSdk33("org.robolectric:android-all-instrumented:13-robolectric-9030017-i6")
    robolectricSdk30("org.robolectric:android-all-instrumented:11-robolectric-6757853-i6")
    // Robolectric 还要用 compileSdk（34）的镜像读 App 的资源
    robolectricSdk34("org.robolectric:android-all-instrumented:14-robolectric-10818077-i6")
    val bom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("io.coil-kt:coil-compose:2.6.0")
    // 1.7.49（审计 P2-15）：系统的 android.media.ExifInterface 在 Android 9 及以下读不了 HEIC、部分 JPEG 方向 / GPS 读错；
    // 换 androidx 版（Coil 本来就依赖这个版本）
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("io.coil-kt:coil-video:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")
    // 用户 2026-10-23 反馈（清晰度）：飞牛影视服务器转码输出 HLS（play_link …/preset.m3u8），版本必须与其它 media3 一致
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    // 1.0.3 #4: 音乐播放器（后台播放、通知栏/锁屏/蓝牙控制），版本必须与其它 media3 一致
    implementation("androidx.media3:media3-session:1.3.1")
    // 1.0.9: FFmpeg audio decoders (DTS / TrueHD / AC3 / EAC3 …) for media3 1.3.1, built by Jellyfin
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.3.1+2")
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    // 1.1.0: libVLC removed (≈45 MB of libvlc.so per ABI). Formats media3 can't open → 「用其他播放器打开」 (ExternalPlayer).
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.tensorflow:tensorflow-lite:2.14.0")
    implementation("com.google.mlkit:face-detection:16.1.7")
    // 1.0.1 #8: on-device photo labels, BUNDLED model (works offline, no Google Play services). Not play-services-mlkit-image-labeling.
    implementation("com.google.mlkit:image-labeling:17.0.9")
    // 1.1.0 图中文字搜索：ML Kit 文字识别 v2 中文版，BUNDLED（模型打包进 APK，离线可用，不依赖 Google Play 服务）。
    // 不要换成 play-services-mlkit-text-recognition-chinese（那个要通过 Play 下载模型，国内手机用不了）。
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    // 1.1.0 阶段三：照片索引改 Room（增量写入、可续扫）+ Paging 3（大列表按页读）
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.room:room-paging:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.paging:paging-runtime-ktx:3.3.0")
    implementation("androidx.paging:paging-compose:3.3.0")
    testImplementation("junit:junit:4.13.2")
    // JVM 单元测试里 android.jar 的 XmlPullParser 只是桩，用 kxml2 提供真实实现（WebDAV PROPFIND 解析测试）
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    // JVM 单元测试里 android.jar 的 org.json 只是桩，用真实实现（飞牛影视转码档位解析测试）
    testImplementation("org.json:json:20231013")
    // 1.7.78 截图测试（只进单元测试类路径，不进 APK）：Robolectric 在 JVM 上跑 Compose 页面，Roborazzi 存 PNG。
    // 版本选和 Kotlin 1.9 / Compose BOM 2024.06 同期的（Roborazzi 1.26 用 Kotlin 1.9.22 编译）
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation(bom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
