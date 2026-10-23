plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

// SQLab's engine (engine/, plsql/ and the course samples) compiled to JavaScript for the VS Code
// extension. The sources are the app's own: nothing is copied. SQLite comes from sql.js instead of
// the bundled driver.
val shared = "../../composeApp/src/commonMain/kotlin/dz/kay/sqlab"

kotlin {
    js(IR) {
        outputModuleName = "sqlab-engine"
        nodejs()
        useCommonJs()
        binaries.library()
        generateTypeScriptDefinitions()
    }
    sourceSets {
        // the shared code stays "common" code here too (it uses @Volatile, which only common code may)
        commonMain {
            kotlin.srcDir("$shared/engine")
            kotlin.srcDir("$shared/plsql")
            kotlin.srcDir("$shared/app")
            kotlin.exclude("**/BundledConnection.kt", "**/AppState.kt", "**/Models.kt")
            dependencies {
                implementation(libs.kotlinx.serialization.json)
            }
        }
        jsMain {}
    }
}
