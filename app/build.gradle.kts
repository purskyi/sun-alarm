import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.sunalarm"
    // Android 17, minor release 2. The current Compose version needs at least 37.1.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.purskyi.sunalarm"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signing is deliberately not configured here. See README.md for how to sign a release.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkReleaseBuilds = true
        // Version suggestions change over time and would make a pinned build fail at random.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin")
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.test.core)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(libs.uiautomator)
}

/** Fails the build if a library adds a permission, exports a component or weakens a security flag. */
abstract class VerifyMergedManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val allowedPermissions: SetProperty<String>

    @get:Input
    abstract val allowedExported: SetProperty<String>

    @get:Input
    abstract val release: Property<Boolean>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(manifest.get().asFile)
        val ns = "http://schemas.android.com/apk/res/android"
        val problems = mutableListOf<String>()

        fun elements(tag: String) = doc.getElementsByTagName(tag).let { list ->
            (0 until list.length).map { list.item(it) as org.w3c.dom.Element }
        }

        val permissions = (elements("uses-permission") + elements("uses-permission-sdk-23"))
            .map { it.getAttributeNS(ns, "name") }.toSortedSet()
        (permissions - allowedPermissions.get()).forEach { problems += "Unexpected permission: $it" }

        val components = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap(::elements)
        components.filter { it.getAttributeNS(ns, "exported") != "false" }
            .map { it.getAttributeNS(ns, "name") }
            .filterNot { it in allowedExported.get() }
            .forEach { problems += "Unexpected exported component: $it" }

        val application = elements("application").single()
        if (application.getAttributeNS(ns, "allowBackup") != "false") problems += "allowBackup must be false"
        if (release.get() && application.getAttributeNS(ns, "debuggable") == "true") problems += "Release is debuggable"

        report.get().asFile.writeText(
            "Permissions:\n" + permissions.joinToString("\n") +
                "\n\nComponents (exported):\n" + components.joinToString("\n") {
                    "${it.getAttributeNS(ns, "name")} (${it.getAttributeNS(ns, "exported")})"
                } + "\n\nProblems: " + problems.ifEmpty { listOf("none") }.joinToString("; ") + "\n",
        )
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

/** A release must not go out while a part of the privacy policy is still open, marked with square brackets. */
abstract class VerifyPrivacyPolicy : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val policy: RegularFileProperty

    @TaskAction
    fun verify() {
        val open = Regex("\\[.*?]").findAll(policy.get().asFile.readText()).map { it.value }.toList()
        if (open.isNotEmpty()) throw GradleException("The privacy policy still has open parts: " + open.joinToString())
    }
}

val verifyPrivacyPolicy = tasks.register<VerifyPrivacyPolicy>("verifyPrivacyPolicy") {
    policy.set(layout.projectDirectory.file("src/main/res/raw/privacy_policy.txt"))
}
tasks.matching { it.name in setOf("assembleRelease", "bundleRelease") }.configureEach { dependsOn(verifyPrivacyPolicy) }

androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val task = tasks.register<VerifyMergedManifest>("verify${name}Manifest") {
        manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        allowedPermissions.set(
            setOf(
                "android.permission.USE_EXACT_ALARM",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.USE_FULL_SCREEN_INTENT",
                "android.permission.VIBRATE",
                "android.permission.WAKE_LOCK",
                "android.permission.ACCESS_COARSE_LOCATION",
                // Added by androidx.core. Signature-level and private to this app.
                "io.github.purskyi.sunalarm.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
        )
        allowedExported.set(setOf("app.sunalarm.MainActivity"))
        release.set(variant.buildType == "release")
        report.set(layout.buildDirectory.file("reports/manifest/${variant.name}.txt"))
    }
    // Also for a build from Android Studio, which never runs "check".
    tasks.matching { it.name in setOf("check", "assemble$name", "bundle$name") }.configureEach { dependsOn(task) }
}
