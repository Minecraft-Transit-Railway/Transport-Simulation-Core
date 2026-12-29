import com.github.jengelman.gradle.plugins.shadow.transformers.Log4j2PluginsCacheFileTransformer
import io.freefair.gradle.plugins.lombok.tasks.Delombok
import org.apache.tools.ant.filters.ReplaceTokens
import org.mtr.core.WebserverSetup
import org.mtr.core.generator.javadsl.Generate
import org.mtr.core.generator.javadsl.GenerateModelSymbols
import org.mtr.core.generator.javadsl.GenerateModels

plugins {
	java
	`maven-publish`
	id("io.freefair.lombok") version "+"
	id("com.gradleup.shadow") version "+"
}

group = "org.mtr"
version = project.version

repositories {
	mavenCentral()
	maven(url = "https://repo.mikeprimm.com/")
	flatDir { dirs("libs") }
}

dependencies {
	// Core
	implementation("com.google.code.gson:gson:+")
	implementation("it.unimi.dsi:fastutil:+")
	implementation("commons-io:commons-io:+")
	implementation("com.squareup.okhttp3:okhttp:+")
	implementation("org.eclipse.jetty:jetty-servlet:+")
	implementation("org.msgpack:msgpack-core:+")
	implementation("org.apache.logging.log4j:log4j-core:2.+")
	implementation("org.jspecify:jspecify:+")
	implementation("info.picocli:picocli:+")
	runtimeOnly("org.apache.logging.log4j:log4j-slf4j2-impl:2.+")

	// Compile-only
	compileOnly("xyz.jpenilla:squaremap-api:+")
	compileOnly("net.kyori:adventure-api:+")
	compileOnly("us.dynmap:DynmapCoreAPI:3.8")

	// Test
	testImplementation("org.junit.jupiter:junit-jupiter-api:+")
	testImplementation("org.junit.platform:junit-platform-launcher:+")
	testImplementation("org.apache.httpcomponents:httpclient:+")
	testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:+")
}

java {
	toolchain {
		languageVersion.set(JavaLanguageVersion.of(21))
	}
	withSourcesJar()
	withJavadocJar()
}

publishing {
	publications {
		create<MavenPublication>("maven") {
			artifact(tasks.shadowJar)
			artifact(tasks.named("sourcesJar"))
			artifact(tasks.named("javadocJar"))
		}
	}

	repositories {
		maven {
			name = "GitHubPackages"
			url = uri("https://maven.pkg.github.com/${System.getenv("GITHUB_REPOSITORY") ?: "owner/repo"}")
			credentials {
				username = System.getenv("GITHUB_ACTOR")
				password = System.getenv("GITHUB_TOKEN")
			}
		}
	}
}

// Let the IDE and the generator resolve the same declarations without compiling them into main.
val modelSymbols = tasks.register<GenerateModelSymbols>("generateModelSymbols") {
	declarations.from(fileTree("src/dataModel/java") { include("**/*.java") })
	rootPackages.set(listOf("org.mtr.core", "org.mtr.legacy"))
	businessSources.from(fileTree("src/main/java/org/mtr") {
		include("core/data/*.java", "core/oba/*.java", "core/operation/*.java", "core/map/*.java",
			"core/integration/*.java", "legacy/data/*.java", "core/tool/Angle.java",
			"core/serializer/SerializedDataBaseWithId.java")
	})
	outputDirectory.set(layout.buildDirectory.dir("generated/sources/dataModel/symbols/java"))
}
val dataModel = sourceSets.create("dataModel") {
	java.srcDir(modelSymbols)
}
dependencies {
	add(dataModel.compileOnlyConfigurationName, files(Generate::class.java.protectionDomain.codeSource.location.toURI()))
	add(dataModel.compileOnlyConfigurationName, "it.unimi.dsi:fastutil:+")
	add(dataModel.compileOnlyConfigurationName, "org.jspecify:jspecify:+")
}
tasks.named<JavaCompile>(dataModel.compileJavaTaskName) {
	enabled = false
}

fun GenerateModels.configureCoreModels() {
	modelSources.from(dataModel.java)
	modelClasspath.from(dataModel.compileClasspath)
	rootPackage.set("org.mtr.core")
	additionalRootPackages.add("org.mtr.legacy")
	c2sEntries.addAll(listOf(
		"DataRequest", "UpdateDataRequest", "DeleteDataRequest", "ListDataRequest",
		"DepotOperationByIds", "BlockRails", "PressLift", "UpdateVehicleRidingEntities",
		"NearbyAreasRequest", "RailsRequest", "ArrivalsRequest", "SetTime", "DepotOperationByName"
	).map { "org.mtr.core.operation.$it" })
	s2cEntries.addAll(listOf(
		"DataResponse", "UpdateDataResponse", "DeleteDataResponse", "ListDataResponse",
		"NearbyAreasResponse", "RailsResponse", "ArrivalsResponse", "DynamicDataResponse"
	).map { "org.mtr.core.operation.$it" })
}
tasks.register<GenerateModels>("planModels") {
	configureCoreModels()
	planOnly.set(true)
	outputDirectory.set(layout.buildDirectory.dir("reports/dataModel"))
}

val generateModels = tasks.register<GenerateModels>("generateModels") {
	configureCoreModels()
	outputDirectory.set(layout.buildDirectory.dir("generated/sources/dataModel/main/java"))
}
val generateMapDtos = tasks.register<GenerateModels>("generateMapDtos") {
	configureCoreModels()
	typeScriptPackage.set("org.mtr.core.map")
	outputDirectory.set(layout.buildDirectory.dir("generated/sources/dataModel/map/typescript"))
}

sourceSets.main {
	java.srcDir(generateModels)
	java.exclude("org/mtr/core/generated/*Schema.java")
}
sourceSets.test { java.exclude("org/mtr/core/generated/SchemaTests.java") }

tasks {
	jar {
		manifest { attributes("Main-Class" to "org.mtr.core.Main") }
	}

	shadowJar {
		archiveClassifier.set("")
		// The minimized runtime omits Log4j's processors. Do not advertise them to downstream javac.
		exclude("META-INF/services/javax.annotation.processing.Processor")
		mergeServiceFiles()
		transform(Log4j2PluginsCacheFileTransformer())
		minimize {
			exclude(dependency("com.google.code.gson:gson"))
			exclude(dependency("com.squareup.okhttp3:okhttp"))
			exclude(dependency("it.unimi.dsi:fastutil"))
			exclude(dependency("org.eclipse.jetty:jetty-servlet"))
			exclude(dependency("org.msgpack:msgpack-core"))
		}
		relocate("com", "org.mtr.libraries.com") { skipStringConstants = true }
		relocate("it", "org.mtr.libraries.it") { skipStringConstants = true }
		relocate("jakarta", "org.mtr.libraries.jakarta")
		relocate("kotlin", "org.mtr.libraries.kotlin") { skipStringConstants = true }
		relocate("okhttp3", "org.mtr.libraries.okhttp3") { skipStringConstants = true }
		relocate("okio", "org.mtr.libraries.okio") { skipStringConstants = true }
		relocate("org", "org.mtr.libraries.org") { skipStringConstants = true; exclude("org.mtr.**") }
		relocate("picocli", "org.mtr.libraries.picocli") { skipStringConstants = true }
	}

	withType<AbstractArchiveTask> {
		isPreserveFileTimestamps = false
		isReproducibleFileOrder = true
	}

	test {
		useJUnitPlatform()
		testLogging { showStandardStreams = true }
	}

	javadoc {
		exclude("org/mtr/core/generated/*Schema.java")
		// Suppress "missing" doclint only (generated classes don't need javadoc)
		(options as StandardJavadocDocletOptions).addStringOption("Xdoclint:all,-missing", "-quiet")
	}

	val generateVersionTask = register("generateVersion") {
		description = "Generate the version files for Java and TypeScript"
		outputs.file("website/src/version.ts")
		outputs.file("src/main/java/org/mtr/core/Version.java")

		doLast {
			val tokens = mapOf("version" to version)
			copy {
				from("website/version-template.txt")
				into("website/src")
				filter(mapOf("tokens" to tokens), ReplaceTokens::class.java)
				rename { "version.ts" }
			}
			copy {
				from("src/main/VersionTemplate.java")
				into("src/main/java/org/mtr/core")
				filter(mapOf("tokens" to tokens), ReplaceTokens::class.java)
				rename { "Version.java" }
			}
		}
	}

	val generateSchemaClassesTask = register<Sync>("generateSchemaClasses") {
		description = "Generate Java schemas and publish map DTOs from dataModel"
		dependsOn(generateModels)
		from(generateMapDtos)
		into("website/src/app/entity/generated")
		preserve { exclude("*.ts") }
	}

	val setupWebserverTask = register("setupWebserver") {
		description = "Setup webserver"
		inputs.files(fileTree("website/dist/website/browser"))
		outputs.file("src/main/java/org/mtr/core/generated/WebserverResources.java")

		doLast {
			WebserverSetup.setup(project.rootDir, "", "core")
		}
	}

	// Delombok scans whole directories and otherwise picks up excluded, obsolete schemas.
	val delombokSources = register<Sync>("prepareDelombokSources") {
		dependsOn(generateVersionTask, generateSchemaClassesTask, setupWebserverTask)
		from(sourceSets.main.get().java)
		into(layout.buildDirectory.dir("tmp/delombokSources"))
	}
	// The Lombok plugin assigns its input in afterEvaluate.
	project.afterEvaluate {
		tasks.named<Delombok>("delombok") {
			dependsOn(delombokSources)
			input.setFrom(delombokSources)
		}
	}

	withType<JavaCompile>().matching { it.name != dataModel.compileJavaTaskName }.configureEach {
		options.compilerArgs.addAll(
			listOf(
				"-Xlint:all",
				"-Xlint:-serial",     // No Java serialization
				"-Xlint:-processing", // Lombok annotation processor noise
				"-Xlint:-this-escape" // Safe: schema constructor pattern
			)
		)

		dependsOn(generateVersionTask, generateSchemaClassesTask, setupWebserverTask)
	}

	named<Jar>("sourcesJar") {
		dependsOn(generateVersionTask, generateSchemaClassesTask, setupWebserverTask)
	}
}
