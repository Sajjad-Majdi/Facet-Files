dependencies {
    "api"(project(":core"))
    "api"(platform("androidx.compose:compose-bom:2026.09.00"))
    "api"("androidx.compose.ui:ui")
    "api"("androidx.compose.foundation:foundation")
    "api"("androidx.compose.animation:animation")
    "api"("androidx.activity:activity-compose:1.13.0")
    "api"("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    "testImplementation"("junit:junit:4.13.2")
}
