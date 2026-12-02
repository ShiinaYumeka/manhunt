dependencies {
    "testImplementation"("org.jetbrains.kotlin:kotlin-test:2.4.20")
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
