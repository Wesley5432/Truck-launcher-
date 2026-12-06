plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.trucklauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trucklauncher"
        minSdk = 26
        // targetSdk 28 de propósito: a partir do 29 o Android proíbe executar
        // binários (box64, wine) gravados na pasta do app. O Winlator faz o mesmo.
        // Consequência: o app não pode ir para a Play Store, só instalação manual.
        targetSdk = 28
        // Cada compilação no GitHub ganha um número novo (mostrado na tela inicial).
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.2.$build"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Extrair o pacote .tar.xz do ambiente Windows
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}
