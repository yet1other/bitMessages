plugins {
    alias(libs.plugins.local.feature)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.feature.avatar)
            api(projects.feature.verify)
        }
    }
}
