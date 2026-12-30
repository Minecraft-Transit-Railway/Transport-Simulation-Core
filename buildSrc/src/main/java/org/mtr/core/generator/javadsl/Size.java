package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Collection bounds for documentation. Legacy readers do not truncate arrays. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface Size {
	int min() default 0;
	int max() default Integer.MAX_VALUE;
}
