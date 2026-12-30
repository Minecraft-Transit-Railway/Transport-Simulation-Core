package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class SimplifiedRouteSpec {

	@Final long id;

	@Final String name;

	@Final @Range(min = 0, max = 16777215) long color;

	@Final Route.CircularState circularState;

	ObjectArrayList<SimplifiedRoutePlatform> platforms;
}
