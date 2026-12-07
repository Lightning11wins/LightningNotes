pluginManagement {
	repositories {
		maven("https://maven.fabricmc.net/") { name = "Fabric" }
		maven("https://maven.kikugie.dev/releases") { name = "Kikugie Releases" }
		mavenCentral()
		gradlePluginPortal()
	}
	plugins {
		id("net.fabricmc.fabric-loom") version "1.19.7"
		id("me.modmuss50.mod-publish-plugin") version "2.2.1"
	}
}

plugins {
	id("dev.kikugie.stonecutter") version "0.10.1"
}

stonecutter {
	create(rootProject) {
		versions("26.1.2", "26.2", "26.3")
		vcsVersion = "26.3"
	}
}

rootProject.name = "lightningnotes"
