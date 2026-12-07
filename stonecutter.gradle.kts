import me.modmuss50.mpp.ReleaseType

plugins {
	id("dev.kikugie.stonecutter")
	id("me.modmuss50.mod-publish-plugin")
}

stonecutter active "26.3"

stonecutter tasks {
	order("build")
	order("buildAndCollect")
	order("test")
	order("publishMods")
	order("publishModrinth")
	order("publishCurseforge")
	order("publishGithub")
}

val modVersion = property("mod_version").toString()
val githubRepository = property("github_repository").toString()
val releaseType = when (providers.gradleProperty("release_type").getOrElse("beta").lowercase()) {
	"stable", "release" -> ReleaseType.STABLE
	"alpha" -> ReleaseType.ALPHA
	else -> ReleaseType.BETA
}
val isDryRun = providers.gradleProperty("publish.dryRun").map { it.toBoolean() }.orElse(false)
val changelogProvider = providers.gradleProperty("changelog")
	.orElse(providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText)

publishMods {
	version.set(modVersion)
	type.set(releaseType)
	changelog.set(changelogProvider)
	dryRun.set(isDryRun)

	github {
		repository.set(githubRepository)
		accessToken.set(
			providers.environmentVariable("GITHUB_TOKEN")
				.orElse(providers.gradleProperty("github.token"))
		)
		commitish.set(providers.gradleProperty("github.commitish").orElse("main"))
		tagName.set("v$modVersion")
		displayName.set("LightningNotes $modVersion")
		allowEmptyFiles.set(true)
	}
}

val testAll = tasks.register("testAll") {
	group = "verification"
	description = "Runs tests across all Minecraft versions."
	dependsOn(subprojects.map { ":${it.name}:test" })
}

val buildAll = tasks.register("buildAll") {
	group = "build"
	description = "Builds and collects JARs across all Minecraft versions."
	dependsOn(subprojects.map { ":${it.name}:buildAndCollect" })
}

tasks.named("publishGithub") {
	dependsOn(testAll, buildAll)
}

tasks.register("releaseMod") {
	group = "publishing"
	description = "Runs all tests and builds across every Minecraft version, then creates a GitHub release and publishes to Modrinth and CurseForge."
	dependsOn(testAll, buildAll, "publishGithub")
	dependsOn(subprojects.map { ":${it.name}:publishMods" })
}
