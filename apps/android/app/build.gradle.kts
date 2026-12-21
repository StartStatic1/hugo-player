import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Senhas da chave de assinatura fora do repositório. Ordem: -P / gradle.properties do usuário,
// variável de ambiente (GitHub Actions: secrets HUGO_STORE_PASSWORD / HUGO_KEY_PASSWORD), local.properties.
val hugoLocalProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.canRead() }?.inputStream()?.use { load(it) }
}
fun signingSecret(prop: String, env: String): String? =
    (project.findProperty(prop) as String?) ?: System.getenv(env) ?: hugoLocalProps.getProperty(prop)

android {
    namespace = "com.hugo.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hugo.player"
        minSdk = 24
        targetSdk = 35
        versionCode = 89
        versionName = "0.5.84"
        // Servidor da API; para testar contra outro: ./gradlew assembleDebug -PhugoApiUrl=http://10.0.2.2:8080
        val apiUrl = (project.findProperty("hugoApiUrl") as String?) ?: "https://api-hugo.streamflixvip.online"
        buildConfigField("String", "API_BASE_URL", "\"$apiUrl\"")
        // VPN WireGuard automática (só quando o provedor bloqueia por país). Build da Play: desligar (false)
        // e remover o GoBackend\$VpnService do manifesto, a menos que a declaração de VpnService seja aprovada no Console.
        buildConfigField("boolean", "VPN_ENABLED", "true")
    }

    signingConfigs {
        create("release") {
            storeFile = file("../hugo-release.keystore")
            storePassword = signingSecret("hugoStorePassword", "HUGO_STORE_PASSWORD")
            keyAlias = "hugo"
            keyPassword = signingSecret("hugoKeyPassword", "HUGO_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".teste"
            versionNameSuffix = "-teste"
        }
        release {
            signingConfig = signingConfigs.getByName("release")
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.kotlinx.coroutines.android)
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    // DNS seguro (DoH Cloudflare/Google quando a operadora bloqueia o endereço)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("androidx.navigation:navigation-compose:2.8.3")
    // túnel WireGuard oficial (GoBackend = wireguard-go embutido, não precisa de root)
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // org.json real nos testes (o do android.jar é stub)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}
