package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;

import java.io.IOException;

/** Shared base for stations and depots. Only simulation depots maintain a siding index. */
public abstract class AreaBase extends SimpleAreaBase {

	protected AreaBase(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	protected AreaBase(Fields fields, Data data) {
		super(fields, data);
	}

	protected AreaBase(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}
}
