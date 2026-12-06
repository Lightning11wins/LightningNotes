plugins {
	id("net.fabricmc.fabric-loom")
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

publishing {
	publications {
		create<MavenPublication>("mavenJava") {
			from(components["java"])
		}
	}

	repositories {
	}
}
