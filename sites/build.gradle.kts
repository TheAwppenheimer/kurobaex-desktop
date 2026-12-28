plugins {
    kotlin("jvm")
}

kotlin { jvmToolchain(21) }

dependencies {
    api("com.google.code.gson:gson:2.13.2")
    implementation(project(":core"))
    implementation(project(":parser"))
    testImplementation("junit:junit:4.13.2")
}
