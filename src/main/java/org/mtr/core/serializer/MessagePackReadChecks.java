package org.mtr.core.serializer;

import org.msgpack.core.MessagePack;
import org.msgpack.core.MessageUnpacker;

import java.io.IOException;

/** Stateless checks for generated MessagePack readers. The caller owns the unpacker. */
public final class MessagePackReadChecks {

	public static final MessagePack.UnpackerConfig UNPACKER_CONFIG = MessagePack.DEFAULT_UNPACKER_CONFIG.withStringSizeLimit(1 << 20);
	private static final int MAX_ITEMS = 1 << 20;

	private MessagePackReadChecks() {
	}

	/** A network object's array includes all inherited fields, with one header for the whole object. */
	public static void expectArray(MessageUnpacker in, int expected) throws IOException {
		final int count = in.unpackArrayHeader();
		if (count != expected) {
			throw new IOException("Expected " + expected + " fields, got " + count);
		}
	}

	public static int readArraySize(MessageUnpacker in) throws IOException {
		return checkSize(in.unpackArrayHeader(), "array");
	}

	public static int readMapSize(MessageUnpacker in) throws IOException {
		return checkSize(in.unpackMapHeader(), "map");
	}

	private static int checkSize(int count, String kind) throws IOException {
		if (count < 0 || count > MAX_ITEMS) {
			throw new IOException("Invalid " + kind + " size: " + count);
		}
		return count;
	}

	/** Only the owner of a complete frame or column may check its end. */
	public static void requireEnd(MessageUnpacker in) throws IOException {
		if (in.hasNext()) {
			throw new IOException("Trailing MessagePack data");
		}
	}
}
