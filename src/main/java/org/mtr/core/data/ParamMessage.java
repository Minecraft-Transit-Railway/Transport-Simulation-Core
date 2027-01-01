package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.ParamMessageSchema;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * A client-localized message. Each key defines a fixed parameter order for translation
 * and stable names for callers. A name such as from$platform carries a hexadecimal entity ID.
 */
public final class ParamMessage extends ParamMessageSchema {

	public ParamMessage(String key) {
		super(Objects.requireNonNull(key));
	}

	public ParamMessage(Fields fields) {
		super(fields);
	}

	public ParamMessage(MessageUnpacker in) throws IOException {
		super(in);
	}

	/** Only used while building a report, before it is published. */
	ParamMessage with(String name, String value) {
		if (parameters.putIfAbsent(Objects.requireNonNull(name), Objects.requireNonNull(value)) != null) {
			throw new IllegalArgumentException("Duplicate message parameter " + name);
		}
		return this;
	}

	public String getKey() {
		return key;
	}

	public Map<String, String> getParameters() {
		return Collections.unmodifiableMap(parameters);
	}
}
