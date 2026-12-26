plugins {
    kotlin("jvm")
}

kotlin { jvmToolchain(21) }

dependencies {
    api("org.jsoup:jsoup:1.22.1")
    testImplementation("junit:junit:4.13.2")
}
