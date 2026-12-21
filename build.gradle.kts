plugins {
    id("org.openstreetmap.josm").version("0.8.2")
    id("java")
}

repositories {
    mavenCentral()
}

dependencies {
    // Only installed for runJosm/debugJosm. The released jar does not require it.
    "requiredPlugin"("org.openstreetmap.josm.plugins:reltoolbox:1.0-SNAPSHOT") { isChanging = true }
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.5")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
    testLogging {
        events("passed", "skipped", "failed")
    }
}

tasks.runJosm {
  jvmArgs(
    "--add-exports=java.base/sun.security.action=ALL-UNNAMED",
    "--add-exports=java.desktop/com.sun.imageio.plugins.jpeg=ALL-UNNAMED",
    "--add-exports=java.desktop/com.sun.imageio.spi=ALL-UNNAMED"
  )
}

tasks.debugJosm {
  jvmArgs(
    "--add-exports=java.base/sun.security.action=ALL-UNNAMED",
    "--add-exports=java.desktop/com.sun.imageio.plugins.jpeg=ALL-UNNAMED",
    "--add-exports=java.desktop/com.sun.imageio.spi=ALL-UNNAMED"
  )
}

tasks.compileJava_testedJosm{
  val compDirPath = layout.buildDirectory.dir("comp")
  destinationDirectory = compDirPath
}

josm {
  pluginName = "JOSM Missing Tools"
  debugPort = 3626
  // Another JOSM version can be tested with: ./gradlew test -PjosmVersion=19545
  josmCompileVersion = providers.gradleProperty("josmVersion").getOrElse("19700")
  manifest {
    author = "Maratkuls Kosojevs"
    description = "Some Missing Tools for Working with Polygons and Multipolygons Relations. 1. Cuts Multipolygons by creating parallel offset from way connecting 2 nodes outside Multipolygon.2. Unglue Polygons from ways."
    iconPath = "images/MTIcon.svg"
    mainClass = "org.openstreetmap.josm.plugins.missingtools.MissingTools"
    minJosmVersion = "19017"
    canLoadAtRuntime = true
    pluginDependencies.add("utilsplugin2")
    minJavaVersion = 21
  }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}