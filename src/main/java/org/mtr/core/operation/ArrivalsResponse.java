package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.operation.ArrivalsResponseSchema;

import java.io.IOException;

public final class ArrivalsResponse extends ArrivalsResponseSchema {

	public ArrivalsResponse(long currentTime) {
		super(currentTime);
	}

	public ArrivalsResponse(Fields fields) {
		super(fields);
	}

	public ArrivalsResponse(MessageUnpacker in) throws IOException {
		super(in);
	}

	public long getCurrentTime() {
		return currentTime;
	}

	public ObjectImmutableList<ArrivalResponse> getArrivals() {
		return new ObjectImmutableList<>(arrivals);
	}

	public void add(ArrivalResponse arrivalResponse) {
		arrivals.add(arrivalResponse);
	}

	@FunctionalInterface
	public interface ArrivalConsumer {
		void apply(int arrivalIndex, ArrivalResponse arrivalResponse);
	}
}
