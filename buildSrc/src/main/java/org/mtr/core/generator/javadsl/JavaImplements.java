package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Additional interfaces for the generated class. Supply class literals or qualified type names. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface JavaImplements {
	Class<?>[] value() default {};

	String[] names() default {};
}
