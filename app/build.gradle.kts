import org.gradle.api.GradleException
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val freeVersionCode = providers.gradleProperty("freeVersionCode").get().toInt()
val freeVersionName = providers.gradleProperty("freeVersionName").get()

android {
    namespace = "io.github.hoerire.free"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.hoerire.free"
        minSdk = 35
        targetSdk = 37
        versionCode = freeVersionCode
        versionName = freeVersionName

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            // APK 里的 VCS 修订元数据（META-INF/version-control-info.textproto）运行时不读取，不随包分发。
            vcsInfo {
                include = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // 只保留会显示的语言：其余 84 个 locale 全是 AndroidX 带进来的翻译，界面从不显示，
    // 却让 resources.arsc 的 string 类型按 locale 各存一份条目偏移表（每条文案 × 86 份）。
    androidResources {
        localeFilters += listOf("zh", "en")
    }

    packaging {
        // dex 压缩存放，APK 更小。
        // **.so 必须保持未压缩**：4.1.7 曾把它压起来并改成运行时加载，结果桌面/侧边栏
        // 进程（注入时机早于 Application）拿不到 Context，DexKit 直接 UnsatisfiedLinkError，
        // 角区抢流与图标/模糊解析全部失效——用户实测「扇形呼出不灵敏」。
        // 未压缩时 System.loadLibrary 能从 APK 条目加载，这是唯一稳定的路径。
        dex {
            useLegacyPackaging = true
        }
        resources {
            merges += "META-INF/xposed/*"
            // 依赖自带的许可文本与 v1 签名残留：许可文本我们已经在 assets/licenses 里
            // 各留一份（多份重复纯属浪费），签名文件由 apksigner 重新生成，旧的必须丢掉。
            excludes += listOf(
                "META-INF/androidx/**",
                "META-INF/MANIFEST.MF",
                "META-INF/*.SF",
                "META-INF/*.RSA",
                "META-INF/*.DSA",
                // 依赖元数据与 Kotlin 内建声明：运行时不读取，打包时剔除。
                "META-INF/*.version",
                "kotlin/*.kotlin_builtins",
                "kotlin/**/*.kotlin_builtins",
                // 协程调试探针的类名索引：只有外部协程调试器会读，R8 已把 DebugKt.getDEBUG() 定死为 false。
                "DebugProbesKt.bin",
            )
        }
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        val suffix = if (variant.buildType == "debug") "-Debug" else ""
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                output.versionName.map { version -> "Free-v$version$suffix.apk" },
            )
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    // 界面只依赖 Compose Foundation：文字、图标、弹层全部自研，不引入 Material 组件库。
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.lifecycle.runtime.compose)
    compileOnly(libs.libxposed.api)
    // framework @hide 类的编译期源码桩（android.view.InputChannel / InputEventReceiver）。
    // 只参与编译，绝不进 dex，否则运行时会和 bootclasspath 的真实类撞名。
    compileOnly(project(":hidden-stubs"))
    implementation(libs.dexkit)
    implementation(libs.libxposed.service)
    testImplementation(libs.junit)
}

// 清单里的相对类名（.MainActivity、.ui.navigation.SettingsTileService 等）不会被
// 编译器检查；包迁移后遗漏同步时，Release 构建仍会成功，但对应组件运行时会找不到类。
// 在 preBuild 前核对应用自有组件都能在主源码中找到同包声明。
val verifyManifestComponents = tasks.register("verifyManifestComponents") {
    group = "verification"
    description = "Verifies that app-owned AndroidManifest components resolve to main sources."
    val manifestFile = layout.projectDirectory.file("src/main/AndroidManifest.xml").asFile
    val mainKotlinRoot = layout.projectDirectory.dir("src/main/kotlin").asFile
    inputs.file(manifestFile)
    inputs.dir(mainKotlinRoot)

    doLast {
        val document =
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(manifestFile)
        val androidNamespace = "http://schemas.android.com/apk/res/android"
        val application = document.getElementsByTagName("application").item(0) as? Element
            ?: throw GradleException("AndroidManifest.xml 缺少 <application>")
        val failures = mutableListOf<String>()

        fun verifyComponent(fqcn: String) {
            val expectedPackage = fqcn.substringBeforeLast('.')
            val simpleName = fqcn.substringAfterLast('.')
            val packageDir = File(mainKotlinRoot, expectedPackage.replace('.', '/'))
            val declaration =
                Regex("""(?m)^\s*(?:@?\w+\s+)*(?:class|object|interface)\s+${Regex.escape(simpleName)}\b""")
            val valid =
                packageDir.listFiles()?.any { file ->
                    file.isFile &&
                        file.extension in setOf("kt", "java") &&
                        file.readLines().any { it.trim() == "package $expectedPackage" } &&
                        declaration.containsMatchIn(file.readText())
                } == true
            if (!valid) failures += fqcn
        }

        val applicationName = application.getAttributeNS(androidNamespace, "name")
        if (applicationName.startsWith(".")) {
            verifyComponent("io.github.hoerire.free$applicationName")
        }
        val children = application.childNodes
        for (index in 0 until children.length) {
            val element = children.item(index) as? Element ?: continue
            if (element.tagName !in setOf("activity", "service", "receiver", "provider")) continue
            val name = element.getAttributeNS(androidNamespace, "name")
            if (name.startsWith(".")) verifyComponent("io.github.hoerire.free$name")
        }
        if (failures.isNotEmpty()) {
            throw GradleException(
                "AndroidManifest.xml 中以下组件在主源码里找不到同包声明：" +
                    failures.joinToString("、") +
                    "（请同步包名，或检查组件类名）",
            )
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(verifyManifestComponents)
}
