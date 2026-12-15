plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.orgagenda"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.orgagenda"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging.resources.excludes += setOf("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "OSGI-INF/**")
}
dependencies {
    implementation(project(":core"))
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r")
    implementation("org.eclipse.jgit:org.eclipse.jgit.ssh.jsch:6.10.0.202406032230-r") {
        exclude(group = "com.jcraft", module = "jsch")
    }
    implementation("com.github.mwiede:jsch:0.2.24")
}

// Package the renderer and fonts once at build time for fully offline reading.
val katexVersion = "0.18.11"
val katexAssets by configurations.creating { isTransitive = false }
dependencies.add(katexAssets.name, "org.webjars.npm:katex:$katexVersion")
val prepareKatex by tasks.registering(Sync::class) {
    from(katexAssets.elements.map { zipTree(it.single().asFile) }) {
        val root = "META-INF/resources/webjars/katex/$katexVersion/"
        include(root + "dist/katex.min.js", root + "dist/katex.min.css", root + "dist/fonts/*.woff2", root + "LICENSE*")
        eachFile { path = path.removePrefix(root).removePrefix("dist/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/mathAssets/katex"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/mathAssets"))
tasks.named("preBuild") { dependsOn(prepareKatex) }

val mermaidVersion = "12.3.0"
val mermaidAssets by configurations.creating { isTransitive = false }
dependencies.add(mermaidAssets.name, "org.webjars.npm:mermaid:$mermaidVersion")
val prepareMermaid by tasks.registering(Sync::class) {
    from(mermaidAssets.elements.map { zipTree(it.single().asFile) }) {
        val root = "META-INF/resources/webjars/mermaid/$mermaidVersion/"
        include(root + "dist/mermaid.min.js", root + "dist/mermaid.min.js.LICENSE.txt", root + "LICENSE*")
        eachFile { path = path.removePrefix(root).removePrefix("dist/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/diagramAssets/mermaid"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/diagramAssets"))
tasks.named("preBuild") { dependsOn(prepareMermaid) }
