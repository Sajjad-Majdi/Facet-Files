dependencies {
    "implementation"(project(":design"))
    // the one of the system drops the name of the lens
    "implementation"("androidx.exifinterface:exifinterface:1.4.2")
    // runs the face model for the album "People"
    "implementation"("com.google.ai.edge.litert:litert:1.4.2")
    "testImplementation"("junit:junit:4.13.2")
}
