import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.music.spectrum"
    compileSdk = 36

    // 日志上报密钥只从本机环境变量或不进源码包的 local.properties 读取：
    // MUSIC_LOG_COS_ID / MUSIC_LOG_COS_KEY / MUSIC_LOG_COS_BUCKET / MUSIC_LOG_COS_REGION
    val localProperties = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    fun logCosValue(envName: String, localKey: String): String =
        System.getenv(envName)?.takeIf { it.isNotBlank() }
            ?: localProperties.getProperty(localKey).orEmpty()
    fun buildConfigString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    val logCosId = logCosValue("MUSIC_LOG_COS_ID", "music.log.cos.secretId")
    val logCosKey = logCosValue("MUSIC_LOG_COS_KEY", "music.log.cos.secretKey")
    val logCosBucket = logCosValue("MUSIC_LOG_COS_BUCKET", "music.log.cos.bucket")
    val logCosRegion = logCosValue("MUSIC_LOG_COS_REGION", "music.log.cos.region")

    defaultConfig {
        applicationId = "com.music.spectrum"
        minSdk = 29 // Android 10+ (AudioPlaybackCapture)；纯 Kotlin/Compose 无旧 native .so，兼容 16KB 页大小
        targetSdk = 36
        // 外部最后一版自报 code=2/1.0.1；这里接续助手维护线的最高号（昨晚 2.0.0=code5），
        // 用 code6 保证任何历史包都能覆盖安装；版本名沿用已确认的 2.0.0。
        versionCode = 61
        versionName = "2.9.12"

        buildConfigField("String", "LOG_COS_SECRET_ID", buildConfigString(logCosId))
        buildConfigField("String", "LOG_COS_SECRET_KEY", buildConfigString(logCosKey))
        buildConfigField("String", "LOG_COS_BUCKET", buildConfigString(logCosBucket))
        buildConfigField("String", "LOG_COS_REGION", buildConfigString(logCosRegion))

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // 统一 debug 签名：若项目根目录存在 shared debug.keystore 则优先使用，
    // 确保多台电脑 / CI 构建的 debug 包签名一致，可直接覆盖安装并保留数据；
    // 若文件不存在则回退到 Android SDK 默认的 ~/.android/debug.keystore。
    val sharedDebugKeystore = rootProject.file("debug.keystore")
    signingConfigs {
        getByName("debug") {
            if (sharedDebugKeystore.exists()) {
                storeFile = sharedDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

// 自动化覆盖安装并启动任务：./gradlew installAndLaunchDebug
// 多设备时可指定：./gradlew installAndLaunchDebug -Pdevice=<序列号>
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        val variantCapitalized = variant.name.replaceFirstChar { it.uppercase() }
        val apkDirProvider = variant.artifacts.get(SingleArtifact.APK)
        val artifactsLoader = variant.artifacts.getBuiltArtifactsLoader()
        val appIdProvider = variant.applicationId
        val adbExecutableProvider = sdkComponents.adb
        val targetDeviceProp = providers.gradleProperty("device")
        val androidSerialEnv = providers.environmentVariable("ANDROID_SERIAL")

        tasks.register("installAndLaunch$variantCapitalized") {
            group = "install"
            description = "构建 ${variant.name} APK，使用 adb install -r 覆盖安装（保留数据），force-stop 旧进程并自动启动"
            dependsOn("assemble$variantCapitalized")

            doLast {
                val apkDir = apkDirProvider.get()
                val builtArtifacts = artifactsLoader.load(apkDir)
                    ?: throw GradleException("未找到 ${variant.name} APK 构建产物，目录：${apkDir.asFile.absolutePath}")
                val apkPath = builtArtifacts.elements.firstOrNull()?.outputFile
                    ?: throw GradleException("${variant.name} APK 输出列表为空")
                val apkFile = file(apkPath)
                if (!apkFile.exists()) {
                    throw GradleException("APK 文件不存在：${apkFile.absolutePath}")
                }

                val adb = adbExecutableProvider.orNull?.asFile?.absolutePath ?: "adb"
                val appId = appIdProvider.get()
                val mainActivity = "$appId.MainActivity"

                fun runCmd(vararg args: String): Pair<Int, String> {
                    val process = ProcessBuilder(*args)
                        .redirectErrorStream(true)
                        .start()
                    val output = process.inputStream.bufferedReader().readText()
                    val exitCode = process.waitFor()
                    return exitCode to output.trim()
                }

                val (devicesCode, devicesOutput) = runCmd(adb, "devices")
                if (devicesCode != 0) {
                    throw GradleException("执行 adb devices 失败：\n$devicesOutput")
                }

                val deviceLines = devicesOutput.lineSequence()
                    .drop(1)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toList()

                val onlineDevices = deviceLines
                    .filter { it.endsWith("\tdevice") }
                    .map { it.substringBefore("\t") }

                val requestedSerial = targetDeviceProp.orNull?.takeIf { it.isNotBlank() }
                    ?: androidSerialEnv.orNull?.takeIf { it.isNotBlank() }

                val serial = when {
                    requestedSerial != null -> {
                        if (requestedSerial !in onlineDevices) {
                            throw GradleException(
                                "指定的设备 [$requestedSerial] 不在线或未授权。当前在线设备：$onlineDevices"
                            )
                        }
                        requestedSerial
                    }
                    onlineDevices.size == 1 -> onlineDevices.first()
                    onlineDevices.isEmpty() -> throw GradleException(
                        "未检测到可用设备/模拟器（请检查 USB 调试授权）。adb devices 输出：\n$devicesOutput"
                    )
                    else -> throw GradleException(
                        "检测到多台在线设备：${onlineDevices.joinToString(", ")}\n" +
                            "请使用 -Pdevice=<序列号> 或环境变量 ANDROID_SERIAL 指定目标设备，" +
                            "例如：./gradlew installAndLaunch$variantCapitalized -Pdevice=${onlineDevices.first()}"
                    )
                }

                logger.lifecycle("目标设备: $serial")
                logger.lifecycle("覆盖安装 APK（保留数据）: ${apkFile.absolutePath}")

                val (installCode, installOut) = runCmd(adb, "-s", serial, "install", "-r", apkFile.absolutePath)
                logger.lifecycle(installOut)
                if (installCode != 0 || !installOut.contains("Success")) {
                    throw GradleException("覆盖安装失败（exit=$installCode）：\n$installOut")
                }

                val (stopCode, stopOut) = runCmd(adb, "-s", serial, "shell", "am", "force-stop", appId)
                if (stopCode != 0) {
                    logger.warn("force-stop 返回非零（exit=$stopCode）：$stopOut")
                }

                val component = "$appId/$mainActivity"
                logger.lifecycle("启动组件: $component")
                val (startCode, startOut) = runCmd(adb, "-s", serial, "shell", "am", "start", "-n", component)
                logger.lifecycle(startOut)
                if (startCode != 0 || startOut.contains("Error", ignoreCase = true)) {
                    throw GradleException("启动 App 失败（exit=$startCode）：\n$startOut")
                }
            }
        }
    }
}
