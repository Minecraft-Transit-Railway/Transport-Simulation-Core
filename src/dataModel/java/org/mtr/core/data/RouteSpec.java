package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class RouteSpec extends NameColorDataBaseSpec {

	RouteType routeType;

	String routeNumber;

	boolean hidden;

	Route.CircularState circularState;

	ObjectArrayList<RoutePlatformData> routePlatformData;
}
