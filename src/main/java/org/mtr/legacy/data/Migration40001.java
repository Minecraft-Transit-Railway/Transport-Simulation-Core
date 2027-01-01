package org.mtr.legacy.data;

import org.mtr.core.data.Rail;
import org.mtr.core.generated.data.NameColorDataBaseSchema;
import org.mtr.core.simulation.FileLoader;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** One-time upgrade of unversioned MTR3 and TSC files, before any simulator starts. */
public final class Migration40001 {

	private static final Pattern DECIMAL_ID = Pattern.compile("-?[0-9]{1,19}");

	private Migration40001() {
	}

	public static void migrate(Path dimension) throws IOException {
		migrateTable(dimension.resolve("stations"), MTR3DataFixer::station);
		migrateTable(dimension.resolve("platforms"), MTR3DataFixer::platform);
		migrateTable(dimension.resolve("sidings"), MTR3DataFixer::siding);
		migrateTable(dimension.resolve("routes"), MTR3DataFixer::route);
		migrateTable(dimension.resolve("depots"), MTR3DataFixer::depot);
		migrateTable(dimension.resolve("lifts"), MTR3DataFixer::lift);
		migrateRails(dimension);
	}

	private static void migrateTable(Path table, Converter converter) throws IOException {
		for (final Path source : FileLoader.listFiles(table)) {
			if (!DECIMAL_ID.matcher(source.getFileName().toString()).matches()) {
				continue;
			}
			try {
				final LegacyRow row = LegacyRow.read(source);
				final long id = row.number("id").orElseThrow(() -> new IOException("Missing or invalid id"));
				final Path target = table.resolve(FileLoader.fileName(Utilities.numberToPaddedHexString(id)));
				// Some 16-digit names are valid both as decimal and as hex. The stored id decides.
				if (target.equals(source)) {
					continue;
				}
				requireNewFile(target);
				final NameColorDataBaseSchema.Fields fields = converter.convert(row);
				FileLoader.replaceFile(target, fields, NameColorDataBaseSchema.Fields::encodeAllSaved);
				Files.delete(source);
			} catch (IOException | RuntimeException e) {
				throw new IOException("Cannot convert " + source, e);
			}
		}
	}

	private static void migrateRails(Path dimension) throws IOException {
		final Path table = dimension.resolve("rails");
		final List<Path> sources = new ArrayList<>();
		final List<LegacyRailNode> nodes = new ArrayList<>();
		for (final Path file : FileLoader.listFiles(table)) {
			try {
				final LegacyRow row = LegacyRow.read(file);
				if (row.has("node_pos") || row.has("rail_connections")) {
					if (row.number("node_pos").isEmpty() || !row.get("rail_connections").isArrayValue() || row.has("position1") && row.has("position2")) {
						throw new IOException("Incomplete or ambiguous rail node");
					}
					nodes.add(row.decode(LegacyRailNode::decodeAllSaved));
					sources.add(file);
				} else {
					migrateStyles(file, row);
				}
			} catch (IOException | RuntimeException e) {
				throw new IOException("Cannot convert " + file, e);
			}
		}
		if (nodes.isEmpty()) {
			return;
		}

		final List<LegacySignalBlock> signals = new ArrayList<>();
		for (final Path file : FileLoader.listFiles(dimension.resolve("signal-blocks"))) {
			signals.add(LegacyRow.read(file).decode(LegacySignalBlock::decodeAllSaved));
		}
		for (final Rail rail : LegacyRailLoader.convert(nodes, signals)) {
			final Path target = table.resolve(FileLoader.fileName(rail.getHexId()));
			if (!rail.isValid()) {
				throw new IOException("Generated rail would be skipped on load: " + target);
			}
			requireNewFile(target);
			FileLoader.replaceFile(target, rail, Rail::encodeAllSaved);
		}
		// Each old node may contribute to multiple rails. Keep all nodes until all writes succeed.
		// signal-blocks is a read-only input, as in the original importer.
		for (final Path source : sources) {
			Files.delete(source);
		}
	}

	private static void migrateStyles(Path file, LegacyRow row) throws IOException {
		final var migrated = row.get("stylesMigratedLegacy");
		if ((migrated.isBooleanValue() && migrated.asBooleanValue().getBoolean()) || !row.array("styles").isEmpty()) {
			return;
		}
		final Rail.Fields fields = row.decode(Rail.Fields::decodeAllSaved);
		if (new Rail(fields).isValid()) {
			fields.styles.add("default");
			fields.stylesMigratedLegacy = true;
			FileLoader.replaceFile(file, fields, Rail.Fields::encodeAllSaved);
		}
	}

	private static void requireNewFile(Path target) throws IOException {
		if (!Files.notExists(target)) {
			throw new IOException("Refusing to overwrite an existing entity at " + target);
		}
	}

	@FunctionalInterface
	private interface Converter {
		NameColorDataBaseSchema.Fields convert(LegacyRow row) throws IOException;
	}
}
