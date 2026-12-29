package org.mtr.core.data;

import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectAVLTreeSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SimplifiedRouteSchema;

import java.io.IOException;

/**
 * Compact, UI-oriented projection of a {@link Route} &mdash; the shape that ships to the
 * Angular dashboard and the legacy mod client. Drops the heavyweight back-references and
 * keeps just the ordered platform list with each platform's interchange-route colours
 * pre-computed for rendering.
 *
 * <p>Built from a {@link Route} via {@link #addToList(ObjectArrayList, Route)}; never
 * mutated after construction (callers reach for the schema setters only when reconstructing
 * from a serialised payload).</p>
 */
public final class SimplifiedRoute extends SimplifiedRouteSchema implements Comparable<SimplifiedRoute> {

	private SimplifiedRoute(Route route) {
		super(route.getId(), route.getName(), route.getColor(), route.getCircularState());
		for (int i = 0; i < route.getRoutePlatforms().size(); i++) {
			final Platform platform = route.getRoutePlatforms().get(i).platform;
			final Station station = platform == null ? null : platform.area;
			final Int2ObjectAVLTreeMap<InterchangeRouteNamesForColor> interchangeRoutes = new Int2ObjectAVLTreeMap<>();

			if (station == null) {
				if (platform != null) {
					addInterchangeRoutes(route.getColor(), interchangeRoutes, platform.routes);
				}
			} else {
				station.savedRails.forEach(stationPlatform -> addInterchangeRoutes(route.getColor(), interchangeRoutes, stationPlatform.routes));
			}

			final SimplifiedRoutePlatform simplifiedRoutePlatform = new SimplifiedRoutePlatform(platform == null ? 0 : platform.getId(), station == null ? 0 : station.getId(), route.getDestination(i), station == null ? "" : station.getName());
			interchangeRoutes.forEach((color, interchangeRouteNamesForColor) -> simplifiedRoutePlatform.addColor(interchangeRouteNamesForColor));
			platforms.add(simplifiedRoutePlatform);
		}
	}

	public SimplifiedRoute(Fields fields) {
		super(fields);
	}

	public SimplifiedRoute(MessageUnpacker in) throws IOException {
		super(in);
	}

	public long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public int getColor() {
		return (int) (color & 0xFFFFFF);
	}

	public Route.CircularState getCircularState() {
		return circularState;
	}

	public ObjectArrayList<SimplifiedRoutePlatform> getPlatforms() {
		return platforms;
	}

	public int getPlatformIndex(long platformId) {
		for (int i = 0; i < platforms.size(); i++) {
			if (platforms.get(i).getPlatformId() == platformId) {
				return i;
			}
		}
		return -1;
	}

	public static void addToList(ObjectArrayList<SimplifiedRoute> simplifiedRoutes, Route route) {
		if (!route.getHidden()) {
			simplifiedRoutes.add(new SimplifiedRoute(route));
		}
	}

	private static void addInterchangeRoutes(int thisColor, Int2ObjectAVLTreeMap<InterchangeRouteNamesForColor> interchangeRoutes, ObjectAVLTreeSet<Route> routes) {
		routes.forEach(interchangeRoute -> {
			if (!interchangeRoute.getHidden() && interchangeRoute.getColor() != thisColor) {
				interchangeRoutes.computeIfAbsent(interchangeRoute.getColor(), key -> new InterchangeRouteNamesForColor(interchangeRoute.getColor())).addRouteName(interchangeRoute.getName().split("\\|\\|")[0]);
			}
		});
	}

	@Override
	public int compareTo(SimplifiedRoute simplifiedRoute) {
		return color == simplifiedRoute.color ? Long.compare(id, simplifiedRoute.id) : Long.compare(color, simplifiedRoute.color);
	}
}
