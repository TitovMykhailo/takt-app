import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
}

compose.desktop {
    application {
        mainClass = "app.takt.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Pkg)
            packageName = "Takt"
            packageVersion = "1.0.0"
            // Installer metadata stays ASCII: WiX 3 inside jpackage uses code page 1252 and rejects Cyrillic.
            description = "Takt voice calendar"
            vendor = "Takt"
            windows {
                iconFile.set(project.file("icons/takt.ico"))
                menuGroup = "Takt"
                shortcut = true
                // Stable id: later MSI versions upgrade this installation instead of installing beside it.
                upgradeUuid = "6f1c2b7e-4b8a-4d55-9a7e-2f3c8e1d5a40"
            }
            macOS {
                iconFile.set(project.file("icons/takt.icns"))
                bundleID = "app.takt.desktop"
            }
            linux {
                iconFile.set(project.file("icons/takt.png"))
            }
        }
    }
}
