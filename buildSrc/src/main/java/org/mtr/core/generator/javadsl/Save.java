package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Select the column when the declaring layer participates in a saved root. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface Save {
	SavePolicy value();
}
