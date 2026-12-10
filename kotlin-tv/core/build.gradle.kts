plugins { kotlin("jvm") }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":playback-api"))
    implementation(project(":playback-media"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    implementation("org.json:json:20240303")
    implementation("org.jsoup:jsoup:1.23.2")
    testImplementation("junit:junit:4.13.2")
    // playback-media 的 RequestScope 实现了 coroutines 的 ThreadContextElement，
    // 但它走 implementation 不进测试类路径，core 的测试编译因此看不到该类型。
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
}
