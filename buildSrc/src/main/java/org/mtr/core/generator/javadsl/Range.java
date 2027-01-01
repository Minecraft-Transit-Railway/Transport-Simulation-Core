package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Bounds on a scalar or each numeric list element. Legacy readers do not clamp values. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface Range {
	double min() default Double.NEGATIVE_INFINITY;
	double max() default Double.POSITIVE_INFINITY;
}
