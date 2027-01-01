package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class RouteSpec {

	@Final String id;

	@Final String agencyId;

	@Final String shortName;

	@Final String longName;

	@Final String description;

	@Final @Range(min = 0) long type;

	@Final String url;

	@Final String color;

	@Final String textColor;
}
