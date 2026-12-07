import me.modmuss50.mpp.ReleaseType

plugins {
	id("net.fabricmc.fabric-loom")
	id("me.modmuss50.mod-publish-plugin")
	`maven-publish`
}

val modVersion = property("mod_version").toString()
val archivesBaseName = property("archives_base_name").toString()
val minecraftVersion = property("minecraft_version").toString()
val minecraftRange = property("minecraft_range").toString()
val minecraftVersionLabel = property("minecraft_version_label").toString()
val loaderVersion = property("loader_version").toString()
val minLoaderVersion = property("min_loader_version").toString()
val fabricApiVersion = property("fabric_api_version").toString()
val modmenuVersion = property("modmenu_version").toString()
val modrinthProjectId = property("modrinth_project_id").toString()
val curseforgeProjectId = property("curseforge_project_id").toString()
val publishMinecraftVersions = property("publish_minecraft_versions").toString()
	.split(",")
	.map { it.trim() }
	.filter { it.isNotEmpty() }

version = "$modVersion+$minecraftVersionLabel"
group = property("group").toString()

base {
	archivesName.set(archivesBaseName)
}

repositories {
	maven("https://maven.terraformersmc.com/releases/") {
		name = "TerraformersMC"
	}
}

loom {
	splitEnvironmentSourceSets()

	mods {
		register("lightningnotes") {
			sourceSet(sourceSets.main.get())
			sourceSet(sourceSets.getByName("client"))
		}
	}
}

dependencies {
	minecraft("com.mojang:minecraft:$minecraftVersion")
	implementation("net.fabricmc:fabric-loader:$loaderVersion")
	implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
	compileOnly("com.terraformersmc:modmenu:$modmenuVersion")

	testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.named<Test>("test") {
	useJUnitPlatform()
}

tasks.named<ProcessResources>("processResources") {
	val props = mapOf(
		"version" to project.version.toString(),
		"minecraft_range" to minecraftRange,
		"min_loader_version" to minLoaderVersion,
	)
	inputs.properties(props)

	filesMatching("fabric.mod.json") {
		expand(props)
	}
}

tasks.withType<JavaCompile>().configureEach {
	options.release.set(25)
}

java {
	withSourcesJar()

	sourceCompatibility = JavaVersion.VERSION_25
	targetCompatibility = JavaVersion.VERSION_25
}

tasks.named<Jar>("jar") {
	val baseName = archivesBaseName
	inputs.property("archivesBaseName", baseName)

	from(rootProject.file("LICENSE")) {
		rename { "${it}_$baseName" }
	}
}

tasks.register<Copy>("buildAndCollect") {
	group = "build"
	from(tasks.named<Jar>("jar").flatMap { it.archiveFile })
	into(rootProject.layout.buildDirectory.dir("libs/$modVersion"))
	dependsOn(tasks.named("build"))
}

val releaseType = when (providers.gradleProperty("release_type").getOrElse("beta").lowercase()) {
	"stable", "release" -> ReleaseType.STABLE
	"alpha" -> ReleaseType.ALPHA
	else -> ReleaseType.BETA
}
val isDryRun = providers.gradleProperty("publish.dryRun").map { it.toBoolean() }.orElse(false)
val changelogProvider = providers.gradleProperty("changelog")
	.orElse(providers.fileContents(rootProject.layout.projectDirectory.file("CHANGELOG.md")).asText)

publishMods {
	file.set(tasks.named<Jar>("jar").flatMap { it.archiveFile })
	version.set(project.version.toString())
	displayName.set("LightningNotes $modVersion ($minecraftVersionLabel)")
	type.set(releaseType)
	changelog.set(changelogProvider)
	modLoaders.add("fabric")
	dryRun.set(isDryRun)

	modrinth {
		projectId.set(modrinthProjectId)
		accessToken.set(
			providers.environmentVariable("MODRINTH_TOKEN")
				.orElse(providers.gradleProperty("modrinth.token"))
		)
		minecraftVersions.addAll(publishMinecraftVersions)
		requires("fabric-api")
		optional("modmenu")
	}

	curseforge {
		projectId.set(curseforgeProjectId)
		accessToken.set(
			providers.environmentVariable("CURSEFORGE_TOKEN")
				.orElse(providers.gradleProperty("curseforge.token"))
		)
		minecraftVersions.addAll(publishMinecraftVersions)
		javaVersions.add(JavaVersion.VERSION_25)
		client.set(true)
		server.set(false)
		requires("fabric-api")
		optional("modmenu")
	}

	github {
		parent(rootProject.tasks.named("publishGithub"))
	}
}

listOf("publishMods", "publishModrinth", "publishCurseforge", "publishGithub").forEach { taskName ->
	tasks.named(taskName) {
		dependsOn(rootProject.tasks.named("testAll"))
		dependsOn(rootProject.tasks.named("buildAll"))
	}
}

publishing {
	publications {
		create<MavenPublication>("mavenJava") {
			from(components["java"])
		}
	}

	repositories {
	}
}
