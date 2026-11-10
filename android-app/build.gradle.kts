// 專案層級設定：只宣告外掛版本，實際設定在 app/build.gradle.kts
// AGP 9 內建 Kotlin 支援；這裡宣告 Kotlin 外掛（apply false）只是為了固定 Kotlin 版本，
// 讓 Compose 編譯器外掛和 Kotlin 版本一致。
plugins {
    id("com.android.application") version "9.5.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
