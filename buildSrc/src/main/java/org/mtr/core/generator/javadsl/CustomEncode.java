package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A logical field read into Fields but written by a business hook. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface CustomEncode {
}
