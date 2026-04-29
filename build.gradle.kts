plugins {
  id("java")
  id("org.jetbrains.kotlin.jvm") version "1.9.25"
  id("org.jetbrains.intellij") version "1.17.4"
}

group = "com.codex.idea"
version = "1.0.0"

// repositories {
//   mavenCentral()
// }
repositories {
    maven { url = uri("https://maven.aliyun.com/repository/public/") }
    maven { url = uri("https://maven.aliyun.com/repository/google/") }
    maven { url = uri("https://maven.aliyun.com/repository/jcenter/") }
    mavenCentral()
}

kotlin {
  jvmToolchain(17)
}

intellij {
  version.set("2024.1")
  type.set("IC")
  downloadSources.set(false)
  updateSinceUntilBuild.set(false)
}

tasks {
  patchPluginXml {
    sinceBuild.set("241")
  }

  buildSearchableOptions {
    enabled = false
  }

  instrumentCode {
    enabled = false
  }

  verifyPluginConfiguration {
    enabled = false
  }

  runPluginVerifier {
    enabled = false
  }
}
