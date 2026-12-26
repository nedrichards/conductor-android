// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Conductor"
include(":app")

// AGP and its separate lint classpath still pull older libraries. Keep these
// constraints off the Android runtime and remove them as AGP catches up.
gradle.beforeProject {
    val toolVersions = listOf(
        "org.bouncycastle:bcprov-jdk18on:1.87",
        "org.bouncycastle:bcpkix-jdk18on:1.87",
        "org.bouncycastle:bcutil-jdk18on:1.87",
        "com.google.guava:guava:33.8.0-jre",
        "org.bitbucket.b_c:jose4j:0.9.6",
        "org.jdom:jdom2:2.0.6.1",
        "org.apache.commons:commons-lang3:3.18.0",
        "org.apache.httpcomponents:httpclient:4.5.14",
    )
    toolVersions.forEach { buildscript.dependencies.constraints.add("classpath", it) }
    configurations.configureEach {
        if (name == "androidLintTool") resolutionStrategy.force(*toolVersions.toTypedArray())
    }
}
