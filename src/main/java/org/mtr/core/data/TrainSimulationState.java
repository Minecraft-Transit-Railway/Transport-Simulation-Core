package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.RouteSequence.EndpointPair;
import org.mtr.core.data.TrainSignaling.ConflictResource;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.data.TrainSignaling.RouteLockUse;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.io.IOException;
import java.util.*;

import static org.mtr.core.serializer.MessagePackReadChecks.*;
import static org.mtr.core.tool.Utilities.MILLIS_PER_DAY;

/**
 * Stop-time supplements to the generated path and vehicle columns. No row owns another
 * depot's vehicles. Restore once, after all depots have built their timetables and before
 * the first vehicle position frame. Only survivors are published to the simulator.
 */
@Log4j2
public final class TrainSimulationState {
	private static final int VERSION = 1;

	private TrainSimulationState() {}

	public static byte[] plan(Siding siding) throws IOException {
		if (siding.getTransportMode() != TransportMode.TRAIN) return new byte[0];
		final Depot depot = siding.getArea();
		final SidingSignalingPlan plan = siding.getSignalingPlan();
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packArrayHeader(6).packInt(VERSION).packLong(siding.getId()).packLong(depot == null ? 0 : depot.getId());
			out.packInt(siding.timetablePosition).packInt(siding.timetableSize);
			if (plan == null || depot == null || depot.generatingPath() || !plan.canDispatch()) {
				// The path finder reuses the saved lists while searching. Never publish those lists.
				out.packNil();
			} else {
				final VehiclePathLayout path = plan.vehiclePath();
				out.packArrayHeader(6).packBoolean(plan.publishedSignals().usePathBasedSignaling());
				out.packInt(path.physicalRailCount()).packInt(path.repeatStartIndex()).packInt(path.repeatEndIndex()).packDouble(path.totalDistance());
				out.packArrayHeader(plan.publishedSignals().followingBySignal().size());
				for (final var entry : plan.publishedSignals().followingBySignal().entrySet()) {
					final Position position = entry.getKey().position();
					out.packArrayHeader(5).packLong(position.x()).packLong(position.y()).packLong(position.z());
					out.packString(entry.getKey().travelDirection().name()).packBoolean(entry.getValue());
				}
			}
			return out.toByteArray();
		}
	}

	public static byte[] vehicles(Siding siding) throws IOException {
		if (siding.getTransportMode() != TransportMode.TRAIN) return new byte[0];
		final Depot depot = siding.getArea();
		final List<Vehicle> vehicles = new ArrayList<>();
		siding.iterateVehicles(vehicles::add);
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packArrayHeader(6).packInt(VERSION).packLong(siding.getId()).packLong(depot == null ? 0 : depot.getId());
			out.packLong(siding.simulator().getCurrentMillis());
			final Siding.WaitingDeparture request = siding.waitingDeparture;
			if (request == null) out.packNil();
			else out.packArrayHeader(4).packLong(request.scheduledMillis()).packLong(request.timetableOffset()).packLong(request.repeatInterval()).packBoolean(request.realTime());
			out.packArrayHeader(vehicles.size());
			for (final Vehicle vehicle : vehicles) {
				out.packArrayHeader(4).packLong(vehicle.getId());
				vehicle.writeTrainState(out);
				if (vehicle.getIsOnRoute() && !siding.getIsManual() && depot != null) {
					final var slot = vehicle.assignedSlot == null ? siding.slot((int) vehicle.getDepartureIndex()) : vehicle.assignedSlot;
					out.packArrayHeader(3).packLong(slot.offset()).packLong(slot.interval()).packBoolean(slot.realTime());
				} else out.packNil();
				writeGrant(out, siding.simulator().trainSignaling, vehicle);
			}
			return out.toByteArray();
		}
	}

	private static void writeGrant(MessagePacker out, TrainSignaling signaling, Vehicle vehicle) throws IOException {
		final MovementAuthority authority = signaling.authorityFor(vehicle);
		if (authority == null) {
			out.packNil();
			return;
		}
		final Map<Long, Integer> positions = new LinkedHashMap<>();
		authority.forEachUse(use -> {
			final int position = signaling.sharedPosition(use);
			if (position >= 0) positions.put(use.exitBoundarySequenceNumber, position);
		});
		out.packArrayHeader(2).packLong(authority.grantedThrough()).packMapHeader(positions.size());
		for (final var entry : positions.entrySet()) out.packLong(entry.getKey()).packInt(entry.getValue());
	}

	/** Null columns denote absence (including legacy worlds), not a failed read. */
	public static void stage(Siding siding, byte @Nullable [] plan, byte @Nullable [] vehicles) {
		if (siding.getTransportMode() != TransportMode.TRAIN) return;
		final Pending pending = new Pending();
		siding.pendingRecovery = pending;
		pending.vehicles = vehicles;
		pending.legacy = plan == null && vehicles == null;
		if (plan == null) {
			pending.rejected = vehicles != null;
			return;
		}
		try (final var in = UNPACKER_CONFIG.newUnpacker(plan)) {
			readHeader(in, 6, siding);
			pending.depotId = in.unpackLong();
			siding.timetablePosition = in.unpackInt();
			siding.timetableSize = in.unpackInt();
			if (!in.tryUnpackNil()) {
				expectArray(in, 6);
				final boolean pathBased = in.unpackBoolean();
				pending.count = in.unpackInt();
				pending.start = in.unpackInt();
				pending.end = in.unpackInt();
				pending.distance = in.unpackDouble();
				final Map<SignalLocation, Boolean> signals = new LinkedHashMap<>();
				for (int i = readArraySize(in); i > 0; i--) {
					expectArray(in, 5);
					final var position = new Position(in.unpackLong(), in.unpackLong(), in.unpackLong());
					final var signal = new SignalLocation(position, Angle.valueOf(in.unpackString()));
					if (signals.put(signal, in.unpackBoolean()) != null) throw new IOException("Duplicate published signal");
				}
				pending.signals = new PathSignalConfiguration.Snapshot(pathBased, Collections.unmodifiableMap(signals));
			}
			requireEnd(in);
		} catch (IOException | RuntimeException e) {
			pending.rejected = true;
			pending.signals = null;
			log.warn("Invalid published train path on siding {}: {}", siding.getId(), e.toString());
		}
	}

	/** A storage failure invalidates the entire depot fleet, even if the damaged row decoded as empty. */
	public static void reject(Siding siding) {
		if (siding.getTransportMode() != TransportMode.TRAIN) {
			siding.clearVehicles();
			return;
		}
		if (siding.pendingRecovery == null) stage(siding, null, null);
		siding.pendingRecovery.rejected = true;
	}

	private static void readHeader(MessageUnpacker in, int size, Siding siding) throws IOException {
		expectArray(in, size);
		if (in.unpackInt() != VERSION || in.unpackLong() != siding.getId()) throw new IOException("Wrong version or siding");
	}

	static final class Pending {
		private boolean legacy;
		private boolean rejected;
		private byte @Nullable [] vehicles;
		private long depotId;
		private int count, start, end;
		private double distance;
		private PathSignalConfiguration.@Nullable Snapshot signals;

		boolean legacy() { return legacy; }
		PathSignalConfiguration.Snapshot signals() { return Objects.requireNonNull(signals); }
		boolean canCompile(Siding siding) {
			return signals != null && siding.getArea() != null && siding.getArea().getId() == depotId;
		}

		boolean valid(Siding siding) {
			final SidingSignalingPlan plan = siding.getSignalingPlan();
			if (legacy) return plan == null || plan.canDispatch();
			if (siding.getArea() == null || siding.getArea().getId() != depotId) return false;
			if (signals == null) return plan == null;
			if (plan == null || !plan.canDispatch() || !signals.equals(plan.publishedSignals())) return false;
			final VehiclePathLayout path = plan.vehiclePath();
			return count == path.physicalRailCount() && start == path.repeatStartIndex() &&
					end == path.repeatEndIndex() && distance == path.totalDistance();
		}
	}

	private record Candidate(Siding siding, Vehicle vehicle, @Nullable MovementAuthority authority, Map<Long, Integer> order) {
		Depot depot() { return Objects.requireNonNull(siding.getArea()); }
	}

	public static void restore(Simulator simulator) {
		final List<Candidate> candidates = new ArrayList<>();
		final Set<Depot> rejected = new HashSet<>();
		final Map<Depot, List<ParamMessage>> invalidPaths = new LinkedHashMap<>();
		for (final Siding siding : simulator.sidings) {
			final Pending pending = siding.pendingRecovery;
			if (pending == null) continue;
			siding.pendingRecovery = null;
			final Depot depot = siding.getArea();
			if (depot == null) {
				siding.clearVehicles();
				siding.discardPublishedPath();
				continue;
			}
			try {
				if (!pending.valid(siding)) {
					siding.discardPublishedPath();
					invalidPaths.computeIfAbsent(depot, ignored -> new ArrayList<>()).add(
							new ParamMessage("invalid_saved_path").with("for$siding", siding.getHexId()));
					throw new IOException("Published path is no longer valid, refresh required");
				}
				if (pending.rejected) throw new IOException("Unreadable deferred train state");
				readFleet(siding, pending, candidates);
			} catch (IOException | RuntimeException e) {
				siding.clearVehicles();
				rejected.add(depot);
				log.warn("Discarding saved fleet of depot {} at siding {}: {}", depot.getId(), siding.getId(), e.toString());
			}
		}
		invalidPaths.forEach((depot, errors) -> depot.setGenerationResult(simulator.getCurrentMillis(),
				depot.savedRails.stream().anyMatch(s -> s.getSignalingPlan() != null && s.getSignalingPlan().canDispatch()) ?
						DepotCommon.GenerationResult.PARTIAL_SUCCESS : DepotCommon.GenerationResult.FAILED, errors));
		candidates.removeIf(c -> rejected.contains(c.depot()));
		final Map<Long, Candidate> byId = new HashMap<>();
		for (final Candidate candidate : candidates) {
			final Candidate duplicate = byId.put(candidate.vehicle.getId(), candidate);
			if (duplicate != null) conflict(rejected, candidate, duplicate, "duplicate vehicle ID");
		}
		candidates.removeIf(c -> rejected.contains(c.depot()));
		final Restoration state = new Restoration(candidates);
		state.checkQueues(rejected);
		state.checkBodies(byId, rejected);
		state.checkResources(candidates, rejected);
		for (final Siding siding : simulator.sidings) if (rejected.contains(siding.getArea())) siding.clearVehicles();
		candidates.removeIf(c -> rejected.contains(c.depot()));
		state.publish(simulator.trainSignaling, candidates, rejected);
	}

	private static void readFleet(Siding siding, Pending pending, List<Candidate> candidates) throws IOException {
		final List<Vehicle> vehicles = siding.takeSavedVehicles();
		final SidingSignalingPlan plan = siding.getSignalingPlan();
		if (pending.vehicles == null) {
			for (final Vehicle vehicle : vehicles) {
				if (vehicle.getIsOnRoute() && (!pending.legacy || plan == null || plan.routes() != null)) {
					throw new IOException("Missing train authority or saved path on vehicle " + vehicle.getId());
				}
				if (vehicle.getIsOnRoute()) vehicle.initializeLegacySimpleTrainControls();
				candidates.add(new Candidate(siding, vehicle, null, Map.of()));
			}
			return;
		}
		final Depot depot = Objects.requireNonNull(siding.getArea());
		try (final var in = UNPACKER_CONFIG.newUnpacker(pending.vehicles)) {
			readHeader(in, 6, siding);
			if (in.unpackLong() != depot.getId()) throw new IOException("Siding has changed depot");
			// Settings rebases the last simulation tick in whole days. Shift absolute timestamps
			// by the same amount. Table offsets and remaining cooldowns are already relative.
			final long sampledAt = in.unpackLong();
			final long shift = Math.subtractExact(siding.simulator().getCurrentMillis(), sampledAt);
			// A zero clock explicitly starts at wall time, e.g. a cold world export.
			if (sampledAt != 0 && shift % MILLIS_PER_DAY != 0) throw new IOException("Missing matching simulation time");
			if (!in.tryUnpackNil()) {
				expectArray(in, 4);
				final long scheduled = Math.addExact(in.unpackLong(), shift), offset = in.unpackLong(), period = in.unpackLong();
				final boolean real = in.unpackBoolean();
				final int index = siding.matchSavedDeparture(offset);
				if (real == depot.getUseRealTime() && siding.getRepeatInterval(MILLIS_PER_DAY) == period && index >= 0 && plan != null && plan.routes() != null) {
					// The first dispatch pass tests the original deadline, even across midnight.
					siding.waitingDeparture = new Siding.WaitingDeparture(index, scheduled, offset, period, real);
				}
			}
			expectArray(in, vehicles.size());
			final Set<Integer> assigned = new HashSet<>();
			for (final Vehicle vehicle : vehicles) {
				expectArray(in, 4);
				if (in.unpackLong() != vehicle.getId()) throw new IOException("Saved fleet and controls disagree");
				vehicle.readTrainState(in, shift, plan != null && plan.routes() != null);
				if (vehicle.getIsOnRoute() && (plan == null || !plan.canDispatch())) throw new IOException("Missing path for running train");
				if (!in.tryUnpackNil()) {
					expectArray(in, 3);
					final var slot = new Siding.TimetableSlot(in.unpackLong(), in.unpackLong(), in.unpackBoolean());
					final int index = siding.matchSavedDeparture(slot.offset());
					if (index < 0 || !slot.equals(siding.slot(index)) || !assigned.add(index) || !vehicle.getIsOnRoute()) throw new IOException("Unmatched or duplicate departure");
					vehicle.rebindDeparture(index);
					vehicle.assignedSlot = slot;
				} else if (vehicle.getIsOnRoute() && !siding.getIsManual()) throw new IOException("Missing train departure");
				final boolean needsGrant = vehicle.getIsOnRoute() && plan != null && plan.routes() != null;
				if (in.tryUnpackNil()) {
					if (needsGrant) throw new IOException("Missing authority for vehicle " + vehicle.getId());
					candidates.add(new Candidate(siding, vehicle, null, Map.of()));
				} else {
					if (!needsGrant) throw new IOException("Unexpected authority for vehicle " + vehicle.getId());
					expectArray(in, 2);
					final MovementAuthority authority = siding.simulator().trainSignaling.restoreAuthority(plan, vehicle, in.unpackLong());
					final Map<Long, Integer> order = new HashMap<>();
					for (int i = readMapSize(in); i > 0; i--) {
						final long exit = in.unpackLong();
						final int position = in.unpackInt();
						if (exit <= authority.grantedThrough() - authority.activeUseCount() || exit > authority.grantedThrough() ||
								authority.blockAt(exit).ordinaryPair() == null || position < 0 || order.put(exit, position) != null) {
							throw new IOException("Invalid queue position for vehicle " + vehicle.getId());
						}
					}
					candidates.add(new Candidate(siding, vehicle, authority, order));
				}
			}
			requireEnd(in);
		}
	}

	private static void conflict(Set<Depot> rejected, Candidate first, Candidate second, String reason) {
		rejected.add(first.depot());
		rejected.add(second.depot());
		log.warn("Discarding fleets of depots {} and {} due to {} between vehicles {} and {}",
				first.depot().getId(), second.depot().getId(), reason, first.vehicle.getId(), second.vehicle.getId());
	}

	private static final class Restoration {
		private final Map<MovementAuthority, Candidate> owners = new HashMap<>();
		private final Map<EndpointPair, List<RouteLockUse>> queues = new HashMap<>();
		private final Map<ConflictResource, List<RouteLockUse>> claims = new HashMap<>();

		Restoration(List<Candidate> candidates) {
			for (final Candidate candidate : candidates) {
				if (candidate.authority == null) continue;
				owners.put(candidate.authority, candidate);
				candidate.authority.forEachUse(use -> {
					final EndpointPair pair = use.block.ordinaryPair();
					if (pair != null) queues.computeIfAbsent(pair, key -> new ArrayList<>()).add(use);
					use.block.lastSectionByResource().forEach((resource, last) -> {
						if (last >= use.firstUnreleasedSection()) claims.computeIfAbsent(resource, key -> new ArrayList<>()).add(use);
					});
				});
			}
		}

		private Candidate owner(RouteLockUse use) { return owners.get(use.owner); }
		private int position(RouteLockUse use) { return owner(use).order.getOrDefault(use.exitBoundarySequenceNumber, -1); }

		void checkQueues(Set<Depot> rejected) {
			for (final List<RouteLockUse> queue : queues.values()) {
				queue.sort(Comparator.comparingInt(this::position));
				for (int i = 1; i < queue.size(); i++) {
					final RouteLockUse ahead = queue.get(i - 1), behind = queue.get(i);
					if (position(ahead) < 0 || position(ahead) == position(behind) || ahead.owner == behind.owner ||
							!ahead.block.allowsFollowing() || !behind.block.allowsFollowing() || !ahead.block.hasSameRailsAndResources(behind.block) ||
							ahead.headFromEntrance() + 1E-7 < behind.headFromEntrance() || ahead.firstUnreleasedSection() < behind.firstUnreleasedSection()) {
						conflict(rejected, owner(ahead), owner(behind), "incompatible shared train order");
					}
				}
			}
			// If both trains still use AB, their BC uses must be adjacent in the same order.
			for (final List<RouteLockUse> queue : queues.values()) {
				for (int i = 1; i < queue.size(); i++) {
					final RouteLockUse ahead = queue.get(i - 1), behind = queue.get(i);
					final long next = behind.exitBoundarySequenceNumber + 1;
					if (next > behind.owner.grantedThrough()) continue;
					final List<RouteLockUse> onward = queues.get(behind.owner.blockAt(next).ordinaryPair());
					if (onward == null) continue;
					for (int j = 0; j < onward.size(); j++) {
						if (onward.get(j).directlyFollows(behind) && (j == 0 || !onward.get(j - 1).directlyFollows(ahead))) {
							conflict(rejected, owner(ahead), owner(behind), "inconsistent consecutive train queues");
						}
					}
				}
			}
		}

		void checkBodies(Map<Long, Candidate> byId, Set<Depot> rejected) {
			final var positions = new Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>();
			for (final Candidate candidate : byId.values()) {
				if (candidate.vehicle.getIsOnRoute() && !rejected.contains(candidate.depot())) candidate.vehicle.previewPositions(positions);
			}
			positions.values().forEach(destinations -> destinations.values().forEach(rail -> {
				final List<VehiclePosition.BlockedSegment> bodies = new ArrayList<>();
				rail.forEachSegment(body -> {
					for (final var other : bodies) {
						if (body.id() != other.id() && body.startDistance() < other.endDistance() && other.startDistance() < body.endDistance()) {
							conflict(rejected, byId.get(body.id()), byId.get(other.id()), "overlapping train bodies");
						}
					}
					bodies.add(body);
				});
			}));
		}

		void checkResources(List<Candidate> candidates, Set<Depot> rejected) {
			final Set<Depot> excluded = Set.copyOf(rejected);
			for (final var entry : claims.entrySet()) {
				final ConflictResource resource = entry.getKey();
				final List<RouteLockUse> uses = entry.getValue();
				uses.removeIf(use -> excluded.contains(owner(use).depot()));
				for (int i = 0; i < uses.size(); i++) {
					final RouteLockUse a = uses.get(i);
					for (int j = 0; j < i; j++) {
						final RouteLockUse b = uses.get(j);
						if (a.owner == b.owner) continue;
						if (a.block.ordinaryPair() == null || !a.block.ordinaryPair().equals(b.block.ordinaryPair()) ||
								a.colorCrossesBoundary(resource) || b.colorCrossesBoundary(resource)) {
							conflict(rejected, owner(a), owner(b), "conflicting route locks");
						}
					}
				}
			}
			for (final Candidate candidate : candidates) {
				if (candidate.authority != null || !candidate.vehicle.getIsOnRoute() || excluded.contains(candidate.depot())) continue;
				final Set<ConflictResource> protectedRails = new HashSet<>();
				candidate.vehicle.forEachSimpleTrainRail(candidate.vehicle.headPosition(), candidate.vehicle.simpleTrainBrakingLimit(),
						rail -> rail.addSimpleTrainProtection(protectedRails));
				for (final ConflictResource resource : protectedRails) {
					for (final RouteLockUse use : claims.getOrDefault(resource, List.of())) {
						conflict(rejected, candidate, owner(use), "simple train braking protection");
					}
				}
			}
		}

		void publish(TrainSignaling signaling, List<Candidate> candidates, Set<Depot> rejected) {
			for (final var queue : queues.values()) queue.removeIf(use -> rejected.contains(owner(use).depot()));
			queues.values().removeIf(List::isEmpty);
			final Map<ConflictResource, RouteLockUse> holders = new HashMap<>();
			claims.forEach((resource, uses) -> {
				for (final RouteLockUse use : uses) {
					if (rejected.contains(owner(use).depot())) continue;
					final RouteLockUse old = holders.get(resource);
					if (old == null || (old.owner == use.owner ? use.exitBoundarySequenceNumber > old.exitBoundarySequenceNumber :
							position(use) > position(old))) holders.put(resource, use);
				}
			});
			final List<MovementAuthority> authorities = new ArrayList<>();
			for (final Candidate candidate : candidates) {
				if (candidate.authority != null) authorities.add(candidate.authority);
				candidate.siding.restoreVehicle(candidate.vehicle);
			}
			signaling.restoreRuns(authorities, queues, holders);
		}
	}
}
