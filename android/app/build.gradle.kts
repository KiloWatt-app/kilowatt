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
        versionCode = 2
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // Essais : sert le dossier racine du dépôt depuis le PC (voir android/README.md).
            applicationIdSuffix = ".essai"
            buildConfigField("String", "ADRESSE", "\"http://10.0.2.2:8080/\"")
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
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
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("com.hierynomus:smbj:0.14.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
