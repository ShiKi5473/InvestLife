plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins {
        register("affectedTests") {
            id = "investlife.affected-tests"
            implementationClass = "investlife.build.AffectedTestsPlugin"
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(gradleTestKit())
}

tasks.test {
    // 測試用的小專案直接使用這裡的 JUnit，不必連網下載
    val junit = configurations.testRuntimeClasspath.map { files -> files.filter { "junit" in it.name || "hamcrest" in it.name } }
    jvmArgumentProviders.add { listOf("-DtestClasspath=${junit.get().asPath}") }
}
