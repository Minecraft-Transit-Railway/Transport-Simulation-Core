package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class AgencyWithCoverageSpec {

	@Final String agencyId;

	@Final double lat;

	@Final double lon;

	@Final double latSpan;

	@Final double lonSpan;
}
