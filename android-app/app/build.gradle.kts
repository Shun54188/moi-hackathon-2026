import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "tw.hackathon.wuai"
    compileSdk = 37

    defaultConfig {
        applicationId = "tw.hackathon.wuai"
        minSdk = 26          // Android 8.0
        targetSdk = 36
        versionCode = 2
        versionName = "2.0.0"

        // 只打包手機用的 ARM 版本，APK 從約 110 MB 降到一半左右。
        // 要在電腦的 Android 模擬器（x86_64）上跑，請在清單加上 "x86_64"。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // 模型檔不要壓縮，LiteRT 才能直接記憶體對映讀取
    androidResources {
        noCompress += listOf("tflite", "onnx")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    val camerax = "1.6.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // MediaPipe Tasks：Google 官方在 LiteRT（TensorFlow Lite）上的物件偵測介面
    implementation("com.google.mediapipe:tasks-vision:1.2.2")

    // ONNX Runtime：在手機上跑 SegFormer 人行道分割（與 AI_race 網頁版同一個模型）
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.1")

    testImplementation("junit:junit:4.13.2")
}

// ── 模型檔：第一次編譯時自動下載到 src/main/assets/ ──────────────────
// EfficientDet-Lite0（COCO 80 類，int8 量化，約 4.4 MB）
val modelUrl =
    "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/latest/efficientdet_lite0.tflite"
val modelFile = file("src/main/assets/efficientdet_lite0.tflite")

val downloadModel = tasks.register("downloadModel") {
    description = "下載 EfficientDet-Lite0 模型到 assets（已存在就略過）"
    outputs.file(modelFile)
    onlyIf { !modelFile.exists() }
    doLast {
        modelFile.parentFile.mkdirs()
        val tmp = File(modelFile.parentFile, modelFile.name + ".part")
        URI(modelUrl).toURL().openStream().use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        tmp.renameTo(modelFile)
        println("已下載模型：${modelFile.absolutePath}（${modelFile.length() / 1024} KB）")
    }
}

// SegFormer-B0（Cityscapes 19 類，int8 量化，約 4.4 MB）：與 AI_race 網頁版相同的模型與版本
val segModelUrl =
    "https://huggingface.co/Xenova/segformer-b0-finetuned-cityscapes-512-1024/resolve/18b12204d4c787afb8df24e49efc36a20d9f16d0/onnx/model_quantized.onnx"
val segModelFile = file("src/main/assets/segformer_b0_cityscapes_q8.onnx")

val downloadSegModel = tasks.register("downloadSegModel") {
    description = "下載 SegFormer 人行道分割模型到 assets（已存在就略過）"
    outputs.file(segModelFile)
    onlyIf { !segModelFile.exists() }
    doLast {
        segModelFile.parentFile.mkdirs()
        val tmp = File(segModelFile.parentFile, segModelFile.name + ".part")
        URI(segModelUrl).toURL().openStream().use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        tmp.renameTo(segModelFile)
        println("已下載模型：${segModelFile.absolutePath}（${segModelFile.length() / 1024} KB）")
    }
}

// SegFormer-B0 ADE20K（150 類，int8，約 4.4 MB）：v2 預設路面模型。
// 有「地板」（騎樓）、「步道」、「樓梯／台階」類別，比 Cityscapes（歐洲街景）更適合台灣騎樓與人行道
val adeSegUrl =
    "https://huggingface.co/Xenova/segformer-b0-finetuned-ade-512-512/resolve/d3e5499fa8701ff0453ca940a8dfeae39b2f1504/onnx/model_quantized.onnx"
val adeSegFile = file("src/main/assets/segformer_b0_ade_q8.onnx")

val downloadAdeSeg = tasks.register("downloadAdeSeg") {
    description = "下載 SegFormer ADE20K 路面分割模型到 assets（已存在就略過）"
    outputs.file(adeSegFile)
    onlyIf { !adeSegFile.exists() }
    doLast {
        adeSegFile.parentFile.mkdirs()
        val tmp = File(adeSegFile.parentFile, adeSegFile.name + ".part")
        URI(adeSegUrl).toURL().openStream().use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        tmp.renameTo(adeSegFile)
        println("已下載模型：${adeSegFile.absolutePath}（${adeSegFile.length() / 1024} KB）")
    }
}

// EfficientDet-Lite2（COCO 80 類，int8，約 7.5 MB）：v2 導引用，比 Lite0 準、遠處物體較抓得到
val lite2Url =
    "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite2/int8/latest/efficientdet_lite2.tflite"
val lite2File = file("src/main/assets/efficientdet_lite2.tflite")

val downloadLite2 = tasks.register("downloadLite2") {
    description = "下載 EfficientDet-Lite2 模型到 assets（已存在就略過）"
    outputs.file(lite2File)
    onlyIf { !lite2File.exists() }
    doLast {
        lite2File.parentFile.mkdirs()
        val tmp = File(lite2File.parentFile, lite2File.name + ".part")
        URI(lite2Url).toURL().openStream().use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        tmp.renameTo(lite2File)
        println("已下載模型：${lite2File.absolutePath}（${lite2File.length() / 1024} KB）")
    }
}

// 自訓障礙物模型（RTX 5090 訓練，見 training/TRAINING_REPORT.md）：從 training/export 複製進 assets
val copyYoloModel = tasks.register<Copy>("copyYoloModel") {
    description = "把 training/export 的自訓 YOLO 模型、類別、每類門檻複製到 assets"
    from(rootProject.file("../training/export")) {
        include("wuai_yolo11n.onnx", "wuai_yolo_labels.json", "wuai_yolo11n_thresholds.json")
    }
    into(file("src/main/assets"))
}

tasks.named("preBuild") { dependsOn(downloadModel, downloadSegModel, downloadAdeSeg, downloadLite2, copyYoloModel) }
