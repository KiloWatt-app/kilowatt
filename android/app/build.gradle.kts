import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Clé de signature : hors dépôt. Chemin du fichier signature.properties donné par
// la variable d'environnement KILOWATT_SIGNATURE (voir android/README.md).
val signature = System.getenv("KILOWATT_SIGNATURE")?.let { file(it) }?.takeIf { it.isFile }

android {
    namespace = "app.kilowatt.suivi"
    compileSdk = 36

    defaultConfig {
        // Ne jamais changer applicationId : Android y verrait une autre appli, avec des données vides.
        applicationId = "app.kilowatt.suivi"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("String", "ADRESSE", "\"https://kilowatt-app.github.io/kilowatt/\"")
    }

    signingConfigs {
        if (signature != null) create("release") {
            val p = Properties().apply { signature.inputStream().use { load(it) } }
            storeFile = signature.parentFile.resolve(p.getProperty("fichier"))
            storePassword = p.getProperty("motDePasse")
            keyAlias = p.getProperty("alias")
            keyPassword = p.getProperty("motDePasse")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // Essais : sert le dossier racine du dépôt depuis le PC (voir android/README.md).
            applicationIdSuffix = ".essai"
            buildConfigField("String", "ADRESSE", "\"http://10.0.2.2:8080/\"")
        }
    }

    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
}
