package org.mtr.core.generator.javadsl;

/** Keeps indentation and braces independent of the selected codec branches. */
final class JavaSource {
	private final StringBuilder source = new StringBuilder();
	private int indent;

	void line(String statement) {
		source.append("\t".repeat(indent)).append(statement).append('\n');
	}

	void open(String header) {
		line(header + " {");
		indent++;
	}

	void javadoc(String... lines) {
		source.append('\n');
		line("/**");
		for (final String text : lines) line(" * " + text);
		line(" */");
	}

	void member(String header) {
		source.append('\n');
		open(header);
	}

	void close() {
		indent--;
		line("}");
	}

	@Override
	public String toString() {
		if (indent != 0) throw new IllegalStateException("Unclosed Java block");
		return source.toString();
	}
}
