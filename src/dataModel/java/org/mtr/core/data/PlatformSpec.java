package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.SavedRailBase<org.mtr.core.data.Platform, org.mtr.core.data.Station>")
public class PlatformSpec extends SavedRailBaseSpec {

	long dwellTime = 10000;
}
