package org.mtr.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.data.ClientData;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Position;
import org.mtr.core.data.Station;
import org.mtr.core.data.TransportMode;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.core.operation.UpdateDataResponse;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.servlet.QueueObject;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

public final class RuntimeTests {

	@Test
	public void createAndUpdateData(@TempDir Path root) throws IOException {
		final Main main = new Main(root, 0, false, false, null, "overworld");
		try {
			final ClientData client = new ClientData();
			final Station station = new Station(client);
			station.setName("Old");
			station.setCorners(new Position(10, -100, 10), new Position(20, 100, 20));
			final Platform platform = new Platform(new Position(15, 0, 14), new Position(15, 0, 16), TransportMode.TRAIN, client);
			final UpdateDataRequest request = new UpdateDataRequest().addStation(station).addPlatform(platform);
			final byte[] packet = encode(request);
			station.setName("New");
			apply(main, client, packet);
			assertEquals("Old", client.stationIdMap.get(station.getId()).getName());
			assertTrue(client.platforms.isEmpty(), "A platform needs an existing rail");
			apply(main, client, encode(new UpdateDataRequest().addStation(station)));
			assertEquals(1, client.stations.size());
			assertEquals("New", client.stationIdMap.get(station.getId()).getName());
		} finally {
			main.stop();
		}
	}

	private static byte[] encode(UpdateDataRequest request) throws IOException {
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			request.encodeNetwork(out);
			return out.toByteArray();
		}
	}

	private static void apply(Main main, ClientData client, byte[] packet) throws IOException {
		final AtomicReference<UpdateDataResponse> result = new AtomicReference<>();
		final UpdateDataRequest request;
		try (final var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(packet)) {
			request = UpdateDataRequest.decodeNetwork(in);
			MessagePackReadChecks.requireEnd(in);
		}
		main.sendMessageC2S(0, new QueueObject<>(OperationProcessor.UPDATE_DATA, request, result::set, UpdateDataResponse.class));
		main.manualTick();
		assertNotNull(result.get());
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			result.get().encodeNetwork(out);
			try (final var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(out.toByteArray())) {
				final UpdateDataResponse response = UpdateDataResponse.decodeNetwork(in, client);
				MessagePackReadChecks.requireEnd(in);
				response.write();
			}
		}
	}
}
