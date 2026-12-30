package org.mtr.core.simulation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class SimulatorStepTest {
	@Test void fixedStepsRotateOnceAndPropagateFaults(@TempDir Path directory) {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, directory, false);
		final long start = simulator.getCurrentMillis();
		final var frames = simulator.trainPositionFrames();
		for (long dt : new long[]{0, 50, 1000}) {
			final var previous = frames.getLast();
			SimulatorTestSupport.step(simulator, dt);
			assertEquals(2, frames.size());
			assertSame(previous, frames.getFirst());
			assertNotSame(previous, frames.getLast());
		}
		assertEquals(start + 1050, simulator.getCurrentMillis());
		assertThrows(IllegalArgumentException.class, () -> SimulatorTestSupport.step(simulator, -1));
		final RuntimeException failure = new IllegalStateException("queued step failure");
		simulator.run(() -> { throw failure; });
		assertSame(failure, assertThrows(IllegalStateException.class, () -> SimulatorTestSupport.step(simulator, 50)));
	}
}
