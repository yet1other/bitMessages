plugins {
    alias(libs.plugins.local.feature)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.feature.avatar)
            api(projects.feature.block)
            api(projects.feature.verify)
        }
    }
}
