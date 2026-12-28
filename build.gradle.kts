import com.github.jengelman.gradle.plugins.shadow.transformers.Log4j2PluginsCacheFileTransformer
import io.freefair.gradle.plugins.lombok.tasks.Delombok
import org.apache.tools.ant.filters.ReplaceTokens
import org.mtr.core.Generator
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
	businessSources.from(fileTree("src/main/java/org/mtr") {
		include("core/data/*.java", "core/oba/*.java", "core/operation/*.java", "core/map/*.java",
			"core/integration/*.java", "legacy/data/*.java", "core/tool/Angle.java", "core/serializer/ReaderBase.java")
	})
	outputDirectory.set(layout.buildDirectory.dir("generated/sources/dataModel/symbols/java"))
}
val dataModel = sourceSets.create("dataModel") {
	java.srcDir(modelSymbols)
}
dependencies {
	add(dataModel.compileOnlyConfigurationName, files(Generate::class.java.protectionDomain.codeSource.location.toURI()))
	add(dataModel.compileOnlyConfigurationName, "it.unimi.dsi:fastutil:+")
}
tasks.named<JavaCompile>(dataModel.compileJavaTaskName) {
	enabled = false
}

fun GenerateModels.configureCoreModels() {
	modelSources.from(dataModel.java)
	modelClasspath.from(dataModel.compileClasspath)
	rootPackage.set("org.mtr.core")
	additionalRootPackages.add("org.mtr.legacy")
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

// Old names are scoped by schema folder. In particular, data.Position and oba.Position differ.
// Generated classes keep the legacy XxxSchema suffix; handwritten classes are not renamed.
val migratedSchemas = mapOf(
	"data" to setOf(
		"AreaBaseSchema", "ClientSchema", "DepotSchema", "HomeSchema", "InterchangeColorsForStationNameSchema",
		"InterchangeRouteNamesForColorSchema", "LandmarkSchema", "LiftSchema", "LiftFloorSchema", "LiftInstructionSchema",
		"NameColorDataBaseSchema", "PassengerSchema", "PassengerDirectionSchema", "PathDataSchema", "PlatformSchema",
		"PositionSchema", "RailSchema", "RouteSchema", "RoutePlatformDataSchema", "SavedRailBaseSchema",
		"SettingsSchema", "SidingSchema", "SignalModificationSchema", "SimplifiedRouteSchema", "SimplifiedRoutePlatformSchema",
		"StationSchema", "StationExitSchema", "VehicleSchema", "VehicleCarSchema", "VehicleExtraDataSchema",
		"VehicleRidingEntitySchema"
	),
	"operation" to setOf(
		"ArrivalResponseSchema", "ArrivalsRequestSchema", "ArrivalsResponseSchema", "BlockRailsSchema", "CarDetailsSchema",
		"DataRequestSchema", "DataResponseSchema", "DeleteDataRequestSchema", "DeleteDataResponseSchema", "DepotOperationByIdsSchema",
		"DepotOperationByNameSchema", "DynamicDataResponseSchema", "ListDataResponseSchema", "NearbyAreasRequestSchema", "NearbyAreasResponseSchema",
		"PlayerPresentResponseSchema", "PressLiftSchema", "PressLiftInstructionSchema", "RailsRequestSchema", "RailsResponseSchema",
		"SetTimeSchema", "SignalBlockUpdateSchema", "UpdateDataRequestSchema", "UpdateDataResponseSchema", "UpdateVehicleRidingEntitiesSchema",
		"VehicleUpdateSchema"
	),
	"integration" to setOf("ResponseSchema"),
	"map" to setOf(
		"ClientSchema", "ClientsSchema", "DeparturesSchema", "DeparturesByDeviationSchema", "DeparturesByRouteSchema",
		"DirectionsConnectionSchema", "DirectionsRequestSchema", "DirectionsResponseSchema", "RouteSchema", "RouteStationSchema",
		"StationSchema", "StationsAndRoutesSchema"
	),
	"oba" to setOf(
		"AgencySchema", "AgencyWithCoverageSchema", "ArrivalAndDepartureSchema", "BlockSchema", "BlockConfigurationSchema",
		"BlockStopTimeSchema", "BlockTripSchema", "CurrentTimeSchema", "FrequencySchema", "ListElementSchema", "NameSchema",
		"PositionSchema", "ReferencesBaseSchema", "ReferencesSchema", "RegisterAlarmForArrivalAndDepartureAtStopSchema", "RouteSchema", "ScheduleSchema",
		"ScheduleForRouteSchema", "ScheduleForStopSchema", "ScheduleStopTimeSchema", "ScheduledStopTimeSchema", "ShapeSchema",
		"StopSchema", "StopCalendarDaySchema", "StopGroupSchema", "StopGroupingSchema", "StopRouteDirectionScheduleSchema",
		"StopRouteScheduleSchema", "StopTimeSchema", "StopTripGroupingSchema", "StopWithArrivalsAndDeparturesSchema",
		"StopWithDistanceSchema", "StopsForRouteSchema", "StopsWithArrivalsAndDeparturesSchema", "TimeSchema", "TripSchema",
		"TripDetailsSchema", "TripStatusSchema", "TripWithStopTimesSchema", "VehicleStatusSchema"
	),
	"legacy" to setOf("RailNodeSchema", "RailNodeConnectionSchema", "SignalBlockSchema")
)
// The new generator emits the same XxxSchema names as the legacy output, so stale legacy files in
// src/main/java (ignored by git and not removed by clean) must be deleted before compilation.
val obsoleteSchemaSources = migratedSchemas.flatMap { (module, names) ->
	val path = if (module == "legacy") "legacy/generated/data" else "core/generated/$module"
	names.map { "src/main/java/org/mtr/$path/$it.java" }
}
val cleanObsoleteSchemaSources = tasks.register("cleanObsoleteSchemaSources") {
	doLast {
		obsoleteSchemaSources.forEach { file(it).delete() }
	}
}
tasks.named("generateModels") { finalizedBy(cleanObsoleteSchemaSources) }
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

	val generateSchemaClassesTask = register("generateSchemaClasses") {
		dependsOn(cleanObsoleteSchemaSources)
		inputs.property("migratedSchemas", migratedSchemas)
		inputs.files(generateMapDtos)
		description = "Generate the schema classes"
		inputs.dir("buildSrc/src/main/resources/schema")
		outputs.dir("src/main/java/org/mtr/core/generated")
		outputs.dir("src/main/java/org/mtr/legacy/generated")
		outputs.dir("website/src/app/entity/generated")

		doLast {
			fun legacy(module: String, vararg imports: String) {
				val path = if (module == "legacy") "legacy/generated/data" else "core/generated/$module"
				Generator.generateJavaExcept(project, "schema/$module", path, migratedSchemas[module].orEmpty(), *imports)
			}
			legacy("data", "core.data", "core.simulation")
			legacy("legacy", "core.data", "legacy.data")
			legacy("integration", "core.data", "core.integration")
			legacy("map", "core.map")
			legacy("oba", "core.oba")
			legacy("operation", "core.data", "core.operation")
			Generator.mergeTypeScript(project, "schema/map", "website/src/app/entity/generated", generateMapDtos.get().outputDirectory.get().asFile)
		}
	}

	val setupWebserverTask = register("setupWebserver") {
		description = "Setup webserver"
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
