package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongSet;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SignalModificationSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SignalModification extends SignalModificationSchema {

	public SignalModification(Position position1, Position position2, boolean clearAll) {
		super(position1, position2, clearAll);
	}

	public SignalModification(Fields fields) {
		super(fields);
	}

	public SignalModification(MessageUnpacker in) throws IOException {
		super(in);
	}

	@Override
	public boolean isValid() {
		return !position1.equals(position2);
	}

	@Override
	protected Position getPosition1() {
		return position1;
	}

	@Override
	protected Position getPosition2() {
		return position2;
	}

	@Nullable
	public Rail applyModificationToRail(Data data) {
		final Rail rail = data.railIdMap.get(getHexId());
		if (rail == null) return null;
		if (data instanceof Simulator simulator) {
			if (tryApply(simulator, List.of(this)) == null) return null;
		} else rail.applyModification(this);
		return rail;
	}

	void applyTo(LongSet colors) {
		if (clearAll) colors.clear();
		else colors.removeAll(signalColorsRemove);
		colors.addAll(signalColorsAdd);
	}

	/** An empty change list is a successful no-op unless the edit was rejected. */
	public record EditResult(List<Rail> changedRails, @Nullable ParamMessage rejection) {
		private static EditResult rejected(String key) {
			return new EditResult(List.of(), new ParamMessage(key));
		}
	}

	/** Advisory only. Run on the simulator thread, just like tryApply. */
	public static boolean canApply(Simulator simulator, List<SignalModification> edits) {
		return evaluate(simulator, edits, false).rejection() == null;
	}

	/** Recheck on the simulation thread. Null rejects the entire batch, an empty list is a successful no-op. */
	public static @Nullable List<Rail> tryApply(Simulator simulator, List<SignalModification> edits) {
		final EditResult result = applyWithResult(simulator, edits);
		return result.rejection() == null ? result.changedRails() : null;
	}

	public static EditResult applyWithResult(Simulator simulator, List<SignalModification> edits) {
		return evaluate(simulator, edits, true);
	}

	private static EditResult evaluate(Simulator simulator, List<SignalModification> edits, boolean commit) {
		final Map<Rail, LongSet> finalColors = new LinkedHashMap<>();
		for (final SignalModification edit : edits) {
			final Rail rail = simulator.railIdMap.get(edit.getHexId());
			if (rail == null || !edit.matchesPositions(rail)) return EditResult.rejected("rail_not_found_action");
			edit.applyTo(finalColors.computeIfAbsent(rail, Rail::signalColorSet));
		}
		finalColors.entrySet().removeIf(entry -> entry.getKey().hasSameSignalColors(entry.getValue()));
		if (finalColors.isEmpty()) return new EditResult(List.of(), null);

		final Map<Long, Set<Rail>> affectedByColor = new HashMap<>();
		finalColors.forEach((rail, after) -> {
			// Only colors present on exactly one side of the edit can change connectivity.
			final LongSet changes = rail.signalColorSet();
			for (final long color : after) if (!changes.remove(color)) changes.add(color);
			for (final long color : changes) affectedByColor.computeIfAbsent(color, key -> new HashSet<>()).add(rail);
		});

		// All added and removed rails are seeds. Every other affected member is reachable
		// from a seed via old edges of this color, including both sides of a split.
		final Set<Rail> affected = new HashSet<>();
		affectedByColor.forEach((color, members) -> {
			Rail.expandColorGroup(color, members);
			affected.addAll(members);
		});
		if (!simulator.trainSignaling.canChangeColors(affected)) return EditResult.rejected("signal_group_busy");
		if (commit) {
			finalColors.forEach(Rail::setSignalColors);
			affectedByColor.forEach((color, members) -> members.forEach(rail -> rail.forgetColorGroup(color)));
			for (final Siding siding : simulator.sidings) {
				final SidingSignalingPlan plan = siding.getSignalingPlan();
				if (plan != null && plan.routes() != null) plan.routes().refreshColorGroups(simulator, affected);
			}
		}
		return new EditResult(List.copyOf(finalColors.keySet()), null);
	}

	public void putColorToAdd(int color) {
		signalColorsAdd.add(color);
	}

	public void putColorToRemove(int color) {
		signalColorsRemove.add(color);
	}
}
