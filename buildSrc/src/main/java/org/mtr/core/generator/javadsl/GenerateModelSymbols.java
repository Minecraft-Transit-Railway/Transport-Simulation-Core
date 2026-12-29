package org.mtr.core.generator.javadsl;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.*;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Project model and business types into declaration-only sources for dataModel. Parsing stops
 * before attribution so missing generated parents, Minecraft and Lombok are harmless.
 * Never add this directory to main.
 */
public abstract class GenerateModelSymbols extends DefaultTask {
	@InputFiles
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getBusinessSources();

	@InputFiles
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getDeclarations();

	@Input
	public abstract ListProperty<String> getRootPackages();

	@OutputDirectory
	public abstract DirectoryProperty getOutputDirectory();

	@Inject
	protected abstract FileSystemOperations getFiles();

	@TaskAction
	public void generate() throws IOException {
		final var staging = getTemporaryDir().toPath().resolve("symbols");
		getFiles().delete(spec -> spec.delete(staging));
		Files.createDirectories(staging);
		final var symbols = ModelSymbols.project(getBusinessSources().getFiles(), getDeclarations().getFiles(), getRootPackages().get());
		for (final var entry : symbols.entrySet()) {
			final var target = staging.resolve(entry.getKey().replace('.', '/') + ".java");
			Files.createDirectories(target.getParent());
			Files.writeString(target, entry.getValue());
		}
		getFiles().sync(spec -> {
			spec.from(staging);
			spec.into(getOutputDirectory());
		});
	}
}
