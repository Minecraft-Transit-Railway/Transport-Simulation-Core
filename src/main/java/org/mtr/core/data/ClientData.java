package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectAVLTreeSet;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;

public class ClientData extends Data {

	public final ObjectArraySet<SidingCommon> sidings = new ObjectArraySet<>();
	public final ObjectArraySet<DepotCommon> depots = new ObjectArraySet<>();
	public final ObjectArraySet<HomeCommon> homes = new ObjectArraySet<>();
	public final ObjectArraySet<LandmarkCommon> landmarks = new ObjectArraySet<>();

	public final Long2ObjectOpenHashMap<SidingCommon> sidingIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<DepotCommon> depotIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<HomeCommon> homeIdMap = new Long2ObjectOpenHashMap<>();
	public final Long2ObjectOpenHashMap<LandmarkCommon> landmarkIdMap = new Long2ObjectOpenHashMap<>();

	public final ObjectAVLTreeSet<SimplifiedRoute> simplifiedRoutes = new ObjectAVLTreeSet<>();
	public final LongArrayList simplifiedRouteIds = new LongArrayList();

	@Override
	protected void syncLocalData() {
		mapIds(sidingIdMap, sidings);
		mapIds(depotIdMap, depots);
		mapIds(homeIdMap, homes);
		mapIds(landmarkIdMap, landmarks);
		sidings.forEach(siding -> bindSiding(siding, depots));
		simplifiedRouteIds.clear();
		simplifiedRoutes.forEach(simplifiedRoute -> simplifiedRouteIds.add(simplifiedRoute.getId()));
	}
}
