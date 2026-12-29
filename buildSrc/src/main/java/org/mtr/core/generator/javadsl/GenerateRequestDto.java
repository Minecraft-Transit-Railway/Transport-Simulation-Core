package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a nested Request record and a protected boolean applyRequestFields(Request) method.
 * The source constructor borrows references until synchronous encoding. Only models supporting
 * in-place edits should expose the method via a public override. Validate before calling super,
 * reject without side effects, and perform follow-up work only after a successful call.
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface GenerateRequestDto {
}
