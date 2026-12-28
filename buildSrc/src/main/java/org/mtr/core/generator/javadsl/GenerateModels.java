package org.mtr.core.generator.javadsl;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** Generate only after all declarations validate, then remove obsolete outputs. */
public abstract class GenerateModels extends DefaultTask {

	@InputFiles
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getModelSources();

	@Classpath
	public abstract ConfigurableFileCollection getModelClasspath();

	@Input
	public abstract Property<String> getRootPackage();

	@Input
	public abstract ListProperty<String> getAdditionalRootPackages();

	@Input
	@Optional
	public abstract Property<String> getTypeScriptPackage();

	@OutputDirectory
	public abstract DirectoryProperty getOutputDirectory();

	@Inject
	protected abstract FileSystemOperations getFiles();

	@TaskAction
	public void generate() throws IOException {
		final var roots = new java.util.ArrayList<>(getAdditionalRootPackages().getOrElse(java.util.List.of()));
		roots.add(getRootPackage().get());
		final var sources = SpecGenerator.generate(
				getModelSources().getFiles().stream().map(File::toPath).sorted().toList(),
				getModelClasspath().getFiles().stream().map(File::toPath).toList(),
				roots, getTypeScriptPackage().getOrNull()
		);
		final var staging = getTemporaryDir().toPath().resolve("sources");
		getFiles().delete(spec -> spec.delete(staging));
		Files.createDirectories(staging);
		for (var source : sources.entrySet()) {
			final var file = staging.resolve(source.getKey());
			Files.createDirectories(file.getParent());
			Files.writeString(file, source.getValue());
		}
		getFiles().sync(spec -> {
			spec.from(staging);
			spec.into(getOutputDirectory());
		});
	}
}
